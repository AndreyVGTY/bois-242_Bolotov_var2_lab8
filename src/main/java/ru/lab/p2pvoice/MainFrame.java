package ru.lab.p2pvoice;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.net.InetAddress;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

public final class MainFrame extends JFrame implements PeerListener {
    private final JTextField nicknameField = new JTextField("Alice", 12);
    private final JTextField localPortField = new JTextField("5000", 8);
    private final JTextField manualIpField = new JTextField("127.0.0.1", 12);
    private final JTextField manualPortField = new JTextField("5002", 8);
    private final JTextField messageField = new JTextField();
    private final JTextArea statusArea = new JTextArea(12, 42);
    private final DefaultListModel<PeerInfo> peerListModel = new DefaultListModel<>();
    private final JList<PeerInfo> peerList = new JList<>(peerListModel);
    private final PeerStore peerStore = new PeerStore();
    private final DiscoveryService discoveryService = new DiscoveryService(peerStore, this);
    private final CallManager callManager = new CallManager(this::appendStatus);
    private boolean started;

    public MainFrame() {
        super("P2P-голосовой чат");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setLayout(new BorderLayout(10, 10));
        add(buildSettingsPanel(), BorderLayout.NORTH);
        add(buildCenterPanel(), BorderLayout.CENTER);
        add(buildBottomPanel(), BorderLayout.SOUTH);
        statusArea.setEditable(false);
        peerList.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        peerList.addListSelectionListener(event -> fillManualFieldsFromSelection());
        onPeersChanged(discoveryService.peers());
        pack();
        setLocationRelativeTo(null);
    }

    private JPanel buildSettingsPanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(BorderFactory.createTitledBorder("Настройки узла"));
        GridBagConstraints c = constraints();
        addLabeled(panel, c, 0, "Ник", nicknameField);
        addLabeled(panel, c, 2, "TCP порт", localPortField);
        JButton startButton = new JButton("Запустить ожидание");
        startButton.addActionListener(event -> startNode());
        c.gridx = 4;
        c.gridy = 0;
        panel.add(startButton, c);
        return panel;
    }

    private JPanel buildCenterPanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints c = constraints();

        JPanel manualPanel = new JPanel(new GridBagLayout());
        manualPanel.setBorder(BorderFactory.createTitledBorder("Ручной вызов"));
        addLabeled(manualPanel, constraints(), 0, "IP", manualIpField);
        addLabeled(manualPanel, constraints(), 2, "TCP порт", manualPortField);
        JButton callManualButton = new JButton("Позвонить по IP");
        callManualButton.addActionListener(event -> callManual());
        GridBagConstraints mc = constraints();
        mc.gridx = 4;
        manualPanel.add(callManualButton, mc);

        JPanel discoveryPanel = new JPanel(new BorderLayout(5, 5));
        discoveryPanel.setBorder(BorderFactory.createTitledBorder("Доступные для звонка"));
        discoveryPanel.add(new JScrollPane(peerList), BorderLayout.CENTER);
        JButton callSelectedButton = new JButton("Позвонить выбранным");
        callSelectedButton.addActionListener(event -> callSelected());
        discoveryPanel.add(callSelectedButton, BorderLayout.SOUTH);

        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        panel.add(manualPanel, c);
        c.gridy = 1;
        c.weighty = 1;
        c.fill = GridBagConstraints.BOTH;
        panel.add(discoveryPanel, c);
        return panel;
    }

    private JPanel buildBottomPanel() {
        JPanel panel = new JPanel(new BorderLayout(5, 5));
        JPanel actions = new JPanel(new BorderLayout(5, 5));
        JButton sendButton = new JButton("Отправить сообщение");
        sendButton.addActionListener(event -> sendMessage());
        JButton endButton = new JButton("Завершить звонок");
        endButton.addActionListener(event -> callManager.endAllCalls());
        actions.add(messageField, BorderLayout.CENTER);
        actions.add(sendButton, BorderLayout.EAST);
        actions.add(endButton, BorderLayout.WEST);
        panel.add(actions, BorderLayout.NORTH);
        panel.add(new JScrollPane(statusArea), BorderLayout.CENTER);
        return panel;
    }

    private void startNode() {
        try {
            String nickname = nicknameField.getText().trim();
            int port = parsePort(localPortField.getText().trim());
            if (nickname.isBlank()) {
                throw new IllegalArgumentException("Ник не должен быть пустым");
            }
            callManager.start(nickname, port);
            try {
                discoveryService.start(nickname, port);
            } catch (Exception ex) {
                appendStatus("Multicast discovery не запущен: " + ex.getMessage());
                appendStatus("Ручной вызов по IP все равно доступен");
            }
            started = true;
            appendStatus("Узел запущен. TCP " + port + ", UDP " + (port + 1));
        } catch (Exception ex) {
            showError(ex.getMessage());
        }
    }

    private void callManual() {
        try {
            requireStarted();
            PeerInfo peer = new PeerInfo("manual-" + manualIpField.getText().trim(),
                    InetAddress.getByName(manualIpField.getText().trim()),
                    parsePort(manualPortField.getText().trim()), System.currentTimeMillis(), true);
            callManager.call(peer);
        } catch (Exception ex) {
            showError(ex.getMessage());
        }
    }

    private void callSelected() {
        try {
            requireStarted();
            List<PeerInfo> selected = peerList.getSelectedValuesList();
            if (selected.isEmpty()) {
                throw new IllegalArgumentException("Выберите пользователя из списка");
            }
            for (PeerInfo peer : selected) {
                if (peer.online()) {
                    callManager.call(peer);
                } else {
                    appendStatus(peer.nickname() + " сейчас отсутствует");
                }
            }
        } catch (Exception ex) {
            showError(ex.getMessage());
        }
    }

    private void sendMessage() {
        String text = messageField.getText().trim();
        if (!text.isBlank()) {
            int sent = callManager.sendMessage(text);
            if (sent > 0) {
                appendStatus("Я: " + text);
                messageField.setText("");
            }
        }
    }

    private void fillManualFieldsFromSelection() {
        PeerInfo selected = peerList.getSelectedValue();
        if (selected != null) {
            manualIpField.setText(selected.address().getHostAddress());
            manualPortField.setText(String.valueOf(selected.tcpPort()));
        }
    }

    private void requireStarted() {
        if (!started) {
            throw new IllegalStateException("Сначала нажмите 'Запустить ожидание'");
        }
    }

    private static int parsePort(String text) {
        int port = Integer.parseInt(text);
        if (port < 1 || port > 65534) {
            throw new IllegalArgumentException("Порт должен быть от 1 до 65534");
        }
        return port;
    }

    private void showError(String message) {
        appendStatus("Ошибка: " + message);
        JOptionPane.showMessageDialog(this, message, "Ошибка", JOptionPane.ERROR_MESSAGE);
    }

    @Override
    public void onPeersChanged(List<PeerInfo> peers) {
        SwingUtilities.invokeLater(() -> {
            peerListModel.clear();
            for (PeerInfo peer : peers) {
                peerListModel.addElement(peer);
            }
        });
    }

    @Override
    public void onStatus(String message) {
        appendStatus(message);
    }

    private void appendStatus(String message) {
        SwingUtilities.invokeLater(() -> {
            String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
            statusArea.append("[" + time + "] " + message + System.lineSeparator());
            statusArea.setCaretPosition(statusArea.getDocument().getLength());
        });
    }

    @Override
    public void dispose() {
        discoveryService.stop();
        callManager.stop();
        super.dispose();
    }

    private static GridBagConstraints constraints() {
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        return c;
    }

    private static void addLabeled(JPanel panel, GridBagConstraints c, int x, String label, JTextField field) {
        c.gridx = x;
        c.gridy = 0;
        c.weightx = 0;
        panel.add(new JLabel(label), c);
        c.gridx = x + 1;
        c.weightx = 1;
        panel.add(field, c);
    }
}
