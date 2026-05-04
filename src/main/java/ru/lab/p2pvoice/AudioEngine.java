package ru.lab.p2pvoice;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class AudioEngine {
    private static final int BUFFER_SIZE = 1024;
    private final AudioFormat format = new AudioFormat(16000.0f, 16, 1, true, false);
    private final Map<String, UdpTarget> targets = new ConcurrentHashMap<>();
    private final StatusSink statusSink;
    private volatile boolean running;
    private DatagramSocket receiveSocket;
    private TargetDataLine microphone;
    private SourceDataLine speakers;
    private Thread senderThread;
    private Thread receiverThread;
    private int localUdpPort;

    public AudioEngine(StatusSink statusSink) {
        this.statusSink = statusSink;
    }

    public synchronized void start(int localUdpPort) throws Exception {
        if (running && this.localUdpPort == localUdpPort) {
            return;
        }
        stop();
        this.localUdpPort = localUdpPort;
        receiveSocket = new DatagramSocket(localUdpPort);
        microphone = openMicrophone();
        speakers = openSpeakers();
        microphone.start();
        speakers.start();
        running = true;
        senderThread = new Thread(this::sendLoop, "udp-audio-sender");
        receiverThread = new Thread(this::receiveLoop, "udp-audio-receiver");
        senderThread.start();
        receiverThread.start();
        statusSink.onStatus("UDP аудио запущено на порту " + localUdpPort);
    }

    public synchronized void stop() {
        running = false;
        if (receiveSocket != null) {
            receiveSocket.close();
            receiveSocket = null;
        }
        closeLine(microphone);
        microphone = null;
        closeLine(speakers);
        speakers = null;
        targets.clear();
    }

    public void addTarget(InetAddress address, int udpPort) {
        targets.put(address.getHostAddress() + ":" + udpPort, new UdpTarget(address, udpPort));
        statusSink.onStatus("Добавлен UDP получатель " + address.getHostAddress() + ":" + udpPort);
    }

    public void removeTarget(InetAddress address, int udpPort) {
        targets.remove(address.getHostAddress() + ":" + udpPort);
    }

    public boolean hasTargets() {
        return !targets.isEmpty();
    }

    private void sendLoop() {
        byte[] buffer = new byte[BUFFER_SIZE];
        try (DatagramSocket sendSocket = new DatagramSocket()) {
            while (running && microphone != null) {
                int read = microphone.read(buffer, 0, buffer.length);
                if (read <= 0) {
                    continue;
                }
                Collection<UdpTarget> snapshot = targets.values();
                for (UdpTarget target : snapshot) {
                    DatagramPacket packet = new DatagramPacket(buffer, read, target.address(), target.port());
                    sendSocket.send(packet);
                }
            }
        } catch (IOException ex) {
            if (running) {
                statusSink.onStatus("Ошибка UDP отправки: " + ex.getMessage());
            }
        }
    }

    private void receiveLoop() {
        byte[] buffer = new byte[BUFFER_SIZE];
        while (running && receiveSocket != null && !receiveSocket.isClosed()) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                receiveSocket.receive(packet);
                if (speakers != null) {
                    speakers.write(packet.getData(), packet.getOffset(), packet.getLength());
                }
            } catch (IOException ex) {
                if (running) {
                    statusSink.onStatus("Ошибка UDP приема: " + ex.getMessage());
                }
            }
        }
    }

    private TargetDataLine openMicrophone() throws Exception {
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, format);
        TargetDataLine line = (TargetDataLine) AudioSystem.getLine(info);
        line.open(format, BUFFER_SIZE * 4);
        return line;
    }

    private SourceDataLine openSpeakers() throws Exception {
        DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
        SourceDataLine line = (SourceDataLine) AudioSystem.getLine(info);
        line.open(format, BUFFER_SIZE * 4);
        return line;
    }

    private static void closeLine(javax.sound.sampled.DataLine line) {
        if (line != null) {
            line.stop();
            line.flush();
            line.close();
        }
    }

    public interface StatusSink {
        void onStatus(String message);
    }

    private record UdpTarget(InetAddress address, int port) {
    }
}
