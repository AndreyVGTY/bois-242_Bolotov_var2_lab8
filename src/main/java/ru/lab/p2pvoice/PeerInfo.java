package ru.lab.p2pvoice;

import java.net.InetAddress;
import java.util.Objects;

public final class PeerInfo {
    private final String nickname;
    private final InetAddress address;
    private final int tcpPort;
    private final long lastSeenMillis;
    private final boolean online;

    public PeerInfo(String nickname, InetAddress address, int tcpPort, long lastSeenMillis, boolean online) {
        this.nickname = nickname;
        this.address = address;
        this.tcpPort = tcpPort;
        this.lastSeenMillis = lastSeenMillis;
        this.online = online;
    }

    public String nickname() {
        return nickname;
    }

    public InetAddress address() {
        return address;
    }

    public int tcpPort() {
        return tcpPort;
    }

    public int udpPort() {
        return tcpPort + 1;
    }

    public long lastSeenMillis() {
        return lastSeenMillis;
    }

    public boolean online() {
        return online;
    }

    public String key() {
        return address.getHostAddress() + ":" + tcpPort;
    }

    public PeerInfo withOnline(boolean online) {
        return new PeerInfo(nickname, address, tcpPort, lastSeenMillis, online);
    }

    public PeerInfo seenNow(String nickname, long now) {
        return new PeerInfo(nickname, address, tcpPort, now, true);
    }

    @Override
    public String toString() {
        String status = online ? "online" : "offline";
        return nickname + " (" + address.getHostAddress() + ":" + tcpPort + ", " + status + ")";
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof PeerInfo peerInfo)) {
            return false;
        }
        return tcpPort == peerInfo.tcpPort && Objects.equals(address, peerInfo.address);
    }

    @Override
    public int hashCode() {
        return Objects.hash(address, tcpPort);
    }
}
