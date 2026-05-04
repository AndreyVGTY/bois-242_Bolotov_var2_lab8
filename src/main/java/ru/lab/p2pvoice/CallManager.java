package ru.lab.p2pvoice;

import java.io.IOException;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class CallManager implements SignalListener {
    private final SignalingServer signalingServer;
    private final AudioEngine audioEngine;
    private final StatusSink statusSink;
    private final Map<String, PeerInfo> activeCalls = new ConcurrentHashMap<>();
    private String localNickname;
    private int localTcpPort;
    private int localUdpPort;

    public CallManager(StatusSink statusSink) {
        this.statusSink = statusSink;
        this.signalingServer = new SignalingServer(this);
        this.audioEngine = new AudioEngine(statusSink::onStatus);
    }

    public void start(String nickname, int tcpPort) throws IOException {
        localNickname = nickname;
        localTcpPort = tcpPort;
        localUdpPort = tcpPort + 1;
        signalingServer.start(nickname, tcpPort, localUdpPort);
    }

    public void stop() {
        endAllCalls();
        signalingServer.stop();
    }

    public void call(PeerInfo peer) {
        new Thread(() -> {
            try {
                ensureAudioStarted();
                signalingServer.sendCallStart(peer, localNickname, localTcpPort, localUdpPort);
            } catch (Exception ex) {
                statusSink.onStatus("Не удалось позвонить " + peer.nickname() + ": " + ex.getMessage());
            }
        }, "call-" + peer.key()).start();
    }

    public void endAllCalls() {
        for (PeerInfo peer : new ArrayList<>(activeCalls.values())) {
            signalingServer.sendCallEnd(peer, localNickname, localTcpPort);
            audioEngine.removeTarget(peer.address(), peer.udpPort());
        }
        activeCalls.clear();
        audioEngine.stop();
        statusSink.onStatus("Звонок завершен");
    }

    public int sendMessage(String text) {
        int sent = 0;
        for (PeerInfo peer : activeCalls.values()) {
            signalingServer.sendMessage(peer, localNickname, localTcpPort, text);
            sent++;
        }
        if (sent == 0) {
            statusSink.onStatus("Сообщение не отправлено: нет активного звонка");
        }
        return sent;
    }

    public List<PeerInfo> activeCalls() {
        return new ArrayList<>(activeCalls.values());
    }

    @Override
    public void onIncomingCall(String nickname, InetAddress address, int tcpPort, int udpPort) {
        try {
            ensureAudioStarted();
            PeerInfo peer = new PeerInfo(nickname, address, tcpPort, System.currentTimeMillis(), true);
            activeCalls.put(peer.key(), peer);
            audioEngine.addTarget(address, udpPort);
            statusSink.onStatus("Входящий вызов от " + nickname + ". Разговор идет.");
        } catch (Exception ex) {
            statusSink.onStatus("Не удалось принять вызов от " + nickname + ": " + ex.getMessage());
        }
    }

    @Override
    public void onCallAccepted(String nickname, InetAddress address, int tcpPort, int udpPort) {
        PeerInfo peer = new PeerInfo(nickname, address, tcpPort, System.currentTimeMillis(), true);
        activeCalls.put(peer.key(), peer);
        audioEngine.addTarget(address, udpPort);
        statusSink.onStatus("Вызов принят " + nickname + ". Разговор идет.");
    }

    @Override
    public void onCallEnded(String nickname, InetAddress address, int tcpPort) {
        PeerInfo peer = new PeerInfo(nickname, address, tcpPort, System.currentTimeMillis(), false);
        activeCalls.remove(peer.key());
        audioEngine.removeTarget(address, tcpPort + 1);
        if (!audioEngine.hasTargets()) {
            audioEngine.stop();
        }
        statusSink.onStatus(nickname + " завершил звонок");
    }

    @Override
    public void onMessage(String nickname, String text) {
        statusSink.onStatus(nickname + ": " + text);
    }

    @Override
    public void onStatus(String message) {
        statusSink.onStatus(message);
    }

    private void ensureAudioStarted() throws Exception {
        audioEngine.start(localUdpPort);
    }

    public interface StatusSink {
        void onStatus(String message);
    }
}
