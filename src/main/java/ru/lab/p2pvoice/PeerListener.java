package ru.lab.p2pvoice;

import java.util.List;

public interface PeerListener {
    void onPeersChanged(List<PeerInfo> peers);

    void onStatus(String message);
}
