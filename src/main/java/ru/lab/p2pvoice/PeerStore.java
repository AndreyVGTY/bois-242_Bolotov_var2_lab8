package ru.lab.p2pvoice;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class PeerStore {
    private final Path file;

    public PeerStore() {
        this.file = Path.of(System.getProperty("user.home"), ".p2p-voice-peers.tsv");
    }

    public List<PeerInfo> load() {
        List<PeerInfo> peers = new ArrayList<>();
        if (!Files.exists(file)) {
            return peers;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] parts = line.split("\t");
                if (parts.length < 3) {
                    continue;
                }
                peers.add(new PeerInfo(parts[0], InetAddress.getByName(parts[1]),
                        Integer.parseInt(parts[2]), 0L, false));
            }
        } catch (IOException | NumberFormatException ex) {
            System.err.println("Cannot load peer store: " + ex.getMessage());
        }
        return peers;
    }

    public void save(List<PeerInfo> peers) {
        List<String> lines = new ArrayList<>();
        for (PeerInfo peer : peers) {
            lines.add(peer.nickname() + "\t" + peer.address().getHostAddress() + "\t" + peer.tcpPort());
        }
        try {
            Files.write(file, lines, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            System.err.println("Cannot save peer store: " + ex.getMessage());
        }
    }
}
