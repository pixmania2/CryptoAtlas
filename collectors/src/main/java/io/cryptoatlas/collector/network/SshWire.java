package io.cryptoatlas.collector.network;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Reads the algorithm lists an SSH server announces before any keys are exchanged. */
final class SshWire {

    record Offer(String software, List<String> keyExchange, List<String> hostKeys, List<String> ciphers, List<String> macs) {
    }

    private SshWire() {
    }

    static Offer ask(String host, int port, int timeout) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeout);
            socket.setSoTimeout(timeout);
            socket.getOutputStream().write("SSH-2.0-CryptoAtlas\r\n".getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            DataInputStream in = new DataInputStream(socket.getInputStream());
            String banner = "";
            for (int i = 0; i < 50 && !banner.startsWith("SSH-"); i++) { // a server may send other lines first
                banner = line(in);
            }
            if (!banner.startsWith("SSH-")) {
                throw new IOException("This is not an SSH server");
            }
            int length = in.readInt();
            if (length < 20 || length > 100_000) {
                throw new IOException("Unexpected reply from the SSH server");
            }
            byte[] packet = new byte[length];
            in.readFully(packet);
            if (packet[1] != 20) {
                throw new IOException("Unexpected reply from the SSH server");
            }
            DataInputStream lists = new DataInputStream(new java.io.ByteArrayInputStream(packet, 18, packet.length - 18));
            List<String> exchange = names(lists).stream().filter(n -> !n.startsWith("kex-strict") && !n.startsWith("ext-info")).toList();
            List<String> hostKeys = names(lists);
            names(lists);
            List<String> ciphers = names(lists);
            names(lists);
            return new Offer(banner.substring(Math.min(8, banner.length())), exchange, hostKeys, ciphers, names(lists));
        }
    }

    private static String line(DataInputStream in) throws IOException {
        StringBuilder text = new StringBuilder();
        for (int c = in.read(); c != '\n'; c = in.read()) {
            if (c < 0 || text.length() > 1000) {
                throw new IOException("This is not an SSH server");
            }
            if (c != '\r') {
                text.append((char) c);
            }
        }
        return text.toString();
    }

    private static List<String> names(DataInputStream in) throws IOException {
        byte[] text = new byte[in.readInt()];
        in.readFully(text);
        return text.length == 0 ? List.of() : List.of(new String(text, StandardCharsets.US_ASCII).split(","));
    }
}
