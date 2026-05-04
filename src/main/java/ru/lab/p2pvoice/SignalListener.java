package ru.lab.p2pvoice;

import java.net.InetAddress;

public interface SignalListener {
    void onIncomingCall(String nickname, InetAddress address, int tcpPort, int udpPort);

    void onCallAccepted(String nickname, InetAddress address, int tcpPort, int udpPort);

    void onCallEnded(String nickname, InetAddress address, int tcpPort);

    void onMessage(String nickname, String text);

    void onStatus(String message);
}
