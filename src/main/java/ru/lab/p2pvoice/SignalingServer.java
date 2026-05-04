package ru.lab.p2pvoice;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SignalingServer {
    private final SignalListener listener;
    private ExecutorService executor;
    private ServerSocket serverSocket;
    private String localNickname;
    private int localTcpPort;
    private int localUdpPort;

    public SignalingServer(SignalListener listener) {
        this.listener = listener;
    }

    public void start(String localNickname, int localTcpPort, int localUdpPort) throws IOException {
        stop();
        this.localNickname = localNickname;
        this.localTcpPort = localTcpPort;
        this.localUdpPort = localUdpPort;
        serverSocket = new ServerSocket(localTcpPort);
        executor = Executors.newCachedThreadPool();
        executor.execute(this::acceptLoop);
        listener.onStatus("TCP сервер сигнализации слушает порт " + localTcpPort);
    }

    public void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
    }

    private void acceptLoop() {
        while (!Thread.currentThread().isInterrupted() && serverSocket != null && !serverSocket.isClosed()) {
            try {
                Socket socket = serverSocket.accept();
                executor.execute(() -> handle(socket));
            } catch (IOException ex) {
                if (serverSocket != null && !serverSocket.isClosed()) {
                    listener.onStatus("Ошибка TCP сервера: " + ex.getMessage());
                }
            }
        }
    }

    private void handle(Socket socket) {
        try (socket;
             BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
             PrintWriter writer = new PrintWriter(socket.getOutputStream(), true, StandardCharsets.UTF_8)) {
            String line = reader.readLine();
            if (line == null) {
                return;
            }
            SignalCommand command = SignalCommand.parse(line, socket.getInetAddress());
            switch (command.name()) {
                case "CALL_START" -> {
                    writer.println("CALL_ACCEPTED\t" + localNickname + "\t" + localTcpPort + "\t" + localUdpPort);
                    listener.onIncomingCall(command.nickname(), command.address(), command.tcpPort(), command.udpPort());
                }
                case "CALL_END" -> {
                    listener.onCallEnded(command.nickname(), command.address(), command.tcpPort());
                    writer.println("CALL_END_OK\t" + localNickname + "\t" + localTcpPort + "\t" + localUdpPort);
                }
                case "MESSAGE" -> {
                    listener.onMessage(command.nickname(), command.payload());
                    writer.println("MESSAGE_OK\t" + localNickname + "\t" + localTcpPort + "\t" + localUdpPort);
                }
                default -> listener.onStatus("Неизвестная TCP команда: " + line);
            }
        } catch (IOException | IllegalArgumentException ex) {
            listener.onStatus("Ошибка TCP обработки: " + ex.getMessage());
        }
    }

    public void sendCallStart(PeerInfo peer, String localNickname, int localTcpPort, int localUdpPort) throws IOException {
        String response = request(peer.address(), peer.tcpPort(),
                "CALL_START\t" + localNickname + "\t" + localTcpPort + "\t" + localUdpPort);
        SignalCommand command = SignalCommand.parse(response, peer.address());
        if (!"CALL_ACCEPTED".equals(command.name())) {
            throw new IOException("Ожидался CALL_ACCEPTED, получено: " + response);
        }
        listener.onCallAccepted(command.nickname(), peer.address(), command.tcpPort(), command.udpPort());
    }

    public void sendCallEnd(PeerInfo peer, String localNickname, int localTcpPort) {
        try {
            request(peer.address(), peer.tcpPort(), "CALL_END\t" + localNickname + "\t" + localTcpPort + "\t0");
        } catch (IOException ex) {
            listener.onStatus("Не удалось отправить CALL_END для " + peer.nickname() + ": " + ex.getMessage());
        }
    }

    public void sendMessage(PeerInfo peer, String localNickname, int localTcpPort, String text) {
        try {
            request(peer.address(), peer.tcpPort(), "MESSAGE\t" + localNickname + "\t" + localTcpPort + "\t0\t" + text);
        } catch (IOException ex) {
            listener.onStatus("Не удалось отправить сообщение: " + ex.getMessage());
        }
    }

    private static String request(InetAddress address, int port, String line) throws IOException {
        try (Socket socket = new Socket(address, port);
             BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
             PrintWriter writer = new PrintWriter(socket.getOutputStream(), true, StandardCharsets.UTF_8)) {
            socket.setSoTimeout(5000);
            writer.println(line);
            String response = reader.readLine();
            return response == null ? "" : response;
        }
    }

    private record SignalCommand(String name, String nickname, InetAddress address, int tcpPort, int udpPort,
                                 String payload) {
        static SignalCommand parse(String line, InetAddress fallbackAddress) throws IOException {
            String[] parts = line.split("\t", 5);
            if (parts.length < 4) {
                throw new IllegalArgumentException("Некорректная команда: " + line);
            }
            String name = parts[0];
            String nickname = parts[1];
            int tcpPort = Integer.parseInt(parts[2]);
            int udpPort = Integer.parseInt(parts[3]);
            String payload = parts.length == 5 ? parts[4] : "";
            return new SignalCommand(name, nickname, fallbackAddress, tcpPort, udpPort, payload);
        }
    }
}
