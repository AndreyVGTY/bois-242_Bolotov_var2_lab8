package ru.lab.p2pvoice;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class DiscoveryService {
    private static final String GROUP_IP = "230.0.0.1";
    private static final int GROUP_PORT = 8888;
    private static final long OFFLINE_TIMEOUT_MS = 15_000L;

    private final PeerStore peerStore;
    private final PeerListener listener;
    private final Map<String, PeerInfo> peers = new ConcurrentHashMap<>();
    private ScheduledExecutorService executor;
    private MulticastSocket socket;
    private NetworkInterface networkInterface;
    private InetAddress announceAddress;
    private String nickname;
    private int tcpPort;

    public DiscoveryService(PeerStore peerStore, PeerListener listener) {
        this.peerStore = peerStore;
        this.listener = listener;
        for (PeerInfo peer : peerStore.load()) {
            peers.put(peer.key(), peer);
        }
    }

    public void start(String nickname, int tcpPort) throws IOException {
        stop();
        this.nickname = nickname;
        this.tcpPort = tcpPort;
        socket = openMulticastSocket();
        executor = Executors.newScheduledThreadPool(3);
        executor.execute(this::receiveLoop);
        executor.scheduleAtFixedRate(this::announce, 0, 4, TimeUnit.SECONDS);
        executor.scheduleAtFixedRate(this::expirePeers, 1, 2, TimeUnit.SECONDS);
        publish();
        String interfaceName = networkInterface == null ? "default" : networkInterface.getDisplayName();
        listener.onStatus("Multicast discovery запущен: " + GROUP_IP + ":" + GROUP_PORT
                + " (" + interfaceName + ")");
    }

    public void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        if (socket != null) {
            socket.close();
            socket = null;
        }
    }

    public List<PeerInfo> peers() {
        return sortedPeers();
    }

    private void announce() {
        try {
            String ip = announceAddress.getHostAddress();
            String message = "HELLO\t" + nickname + "\t" + ip + "\t" + tcpPort;
            byte[] data = message.getBytes(StandardCharsets.UTF_8);
            DatagramPacket packet = new DatagramPacket(data, data.length,
                    InetAddress.getByName(GROUP_IP), GROUP_PORT);
            socket.send(packet);
        } catch (IOException ex) {
            listener.onStatus("Ошибка multicast отправки: " + ex.getMessage());
        }
    }

    private void receiveLoop() {
        byte[] buffer = new byte[1024];
        while (!Thread.currentThread().isInterrupted() && socket != null && !socket.isClosed()) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socket.receive(packet);
                handlePacket(packet);
            } catch (IOException ex) {
                if (socket != null && !socket.isClosed()) {
                    listener.onStatus("Ошибка multicast приема: " + ex.getMessage());
                }
            }
        }
    }

    private void handlePacket(DatagramPacket packet) throws IOException {
        String text = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8);
        String[] parts = text.split("\t");
        if (parts.length != 4 || !"HELLO".equals(parts[0])) {
            return;
        }
        String peerNickname = parts[1];
        InetAddress address = InetAddress.getByName(parts[2]);
        int peerTcpPort = Integer.parseInt(parts[3]);
        if (peerTcpPort == tcpPort && isLocalAddress(address)) {
            return;
        }
        PeerInfo peer = new PeerInfo(peerNickname, address, peerTcpPort, System.currentTimeMillis(), true);
        peers.put(peer.key(), peer);
        peerStore.save(sortedPeers());
        publish();
    }

    private void expirePeers() {
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (Map.Entry<String, PeerInfo> entry : peers.entrySet()) {
            PeerInfo peer = entry.getValue();
            if (peer.online() && now - peer.lastSeenMillis() > OFFLINE_TIMEOUT_MS) {
                peers.put(entry.getKey(), peer.withOnline(false));
                changed = true;
            }
        }
        if (changed) {
            publish();
        }
    }

    private void publish() {
        listener.onPeersChanged(sortedPeers());
    }

    private List<PeerInfo> sortedPeers() {
        List<PeerInfo> sorted = new ArrayList<>(peers.values());
        sorted.sort(Comparator.comparing(PeerInfo::online).reversed()
                .thenComparing(PeerInfo::nickname, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(PeerInfo::key));
        return sorted;
    }

    private static boolean isLocalAddress(InetAddress address) throws SocketException {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()) {
            return true;
        }
        return NetworkInterface.getByInetAddress(address) != null;
    }

    private MulticastSocket openMulticastSocket() throws IOException {
        IOException lastError = null;
        InetAddress group = InetAddress.getByName(GROUP_IP);
        for (NetworkInterface candidate : multicastInterfaces()) {
            for (boolean bindToGroup : new boolean[]{true, false}) {
                try {
                    MulticastSocket candidateSocket = new MulticastSocket(null);
                    candidateSocket.setReuseAddress(true);
                    candidateSocket.setLoopbackMode(false);
                    InetSocketAddress bindAddress = bindToGroup
                            ? new InetSocketAddress(group, GROUP_PORT)
                            : new InetSocketAddress(GROUP_PORT);
                    candidateSocket.bind(bindAddress);
                    candidateSocket.setNetworkInterface(candidate);
                    candidateSocket.joinGroup(new InetSocketAddress(group, GROUP_PORT), candidate);
                    networkInterface = candidate;
                    announceAddress = addressFor(candidate);
                    return candidateSocket;
                } catch (IOException ex) {
                    lastError = ex;
                }
            }
        }

        for (boolean bindToGroup : new boolean[]{true, false}) {
            try {
                MulticastSocket fallbackSocket = new MulticastSocket(null);
                fallbackSocket.setReuseAddress(true);
                fallbackSocket.setLoopbackMode(false);
                InetSocketAddress bindAddress = bindToGroup
                        ? new InetSocketAddress(group, GROUP_PORT)
                        : new InetSocketAddress(GROUP_PORT);
                fallbackSocket.bind(bindAddress);
                fallbackSocket.joinGroup(group);
                networkInterface = null;
                announceAddress = InetAddress.getLocalHost();
                return fallbackSocket;
            } catch (IOException ex) {
                if (lastError != null) {
                    ex.addSuppressed(lastError);
                }
                lastError = ex;
            }
        }
        throw lastError == null ? new IOException("Не удалось открыть multicast socket") : lastError;
    }

    private static List<NetworkInterface> multicastInterfaces() throws SocketException {
        List<NetworkInterface> result = new ArrayList<>();
        Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
        while (interfaces.hasMoreElements()) {
            NetworkInterface networkInterface = interfaces.nextElement();
            if (networkInterface.isUp()
                    && !networkInterface.isLoopback()
                    && networkInterface.supportsMulticast()
                    && hasIpv4Address(networkInterface)) {
                result.add(networkInterface);
            }
        }
        return result;
    }

    private static boolean hasIpv4Address(NetworkInterface networkInterface) {
        Enumeration<InetAddress> addresses = networkInterface.getInetAddresses();
        while (addresses.hasMoreElements()) {
            InetAddress address = addresses.nextElement();
            if (!address.isLoopbackAddress() && address.getHostAddress().indexOf(':') < 0) {
                return true;
            }
        }
        return false;
    }

    private static InetAddress addressFor(NetworkInterface networkInterface) {
        Enumeration<InetAddress> addresses = networkInterface.getInetAddresses();
        InetAddress fallback = InetAddress.getLoopbackAddress();
        while (addresses.hasMoreElements()) {
            InetAddress address = addresses.nextElement();
            fallback = address;
            if (!address.isLoopbackAddress() && address.getHostAddress().indexOf(':') < 0) {
                return address;
            }
        }
        return fallback;
    }
}
