package io.cryptoatlas.collector.network;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TLS is tested against a real server by the benchmark module. */
@Timeout(60)
class NetworkProbeTest {

    private interface Answer {
        void to(Socket client) throws IOException;
    }

    private static NetworkProbe.Result ask(String scheme, Answer answer) throws IOException {
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                while (!server.isClosed()) {
                    try (Socket client = server.accept()) {
                        answer.to(client);
                    } catch (IOException e) {
                        // the probe hung up, or the test is over
                    }
                }
            });
            return NetworkProbe.probe(scheme + "://localhost:" + server.getLocalPort());
        }
    }

    @Test
    void readsWhatAnSshServerOffers() throws Exception {
        NetworkProbe.Result result = ask("ssh", client -> {
            client.getOutputStream().write("SSH-2.0-Example_1.0\r\n".getBytes(StandardCharsets.US_ASCII));
            client.getOutputStream().write(offer("mlkem768x25519-sha256,diffie-hellman-group14-sha1", "ssh-ed25519",
                    "aes256-gcm@openssh.com,3des-cbc", "hmac-md5"));
            client.getOutputStream().flush();
            client.getInputStream().readAllBytes();
        });

        assertEquals(List.of(), result.notes());
        assertEquals(List.of("ML-KEM-768", "FFDH-2048", "EdDSA-Ed25519", "AES-256-GCM", "3DES-CBC", "HMAC-MD5"),
                result.findings().stream().map(f -> f.algorithm().displayName()).toList());
    }

    private static byte[] offer(String kex, String hostKeys, String ciphers, String macs) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(payload);
        out.writeByte(20); // SSH_MSG_KEXINIT
        out.write(new byte[16]);
        for (String list : List.of(kex, hostKeys, ciphers, ciphers, macs, macs, "none", "none", "", "")) {
            out.writeInt(list.length());
            out.writeBytes(list);
        }
        out.write(new byte[5]);
        int padding = 8 - (payload.size() + 5) % 8 + 8;
        ByteArrayOutputStream packet = new ByteArrayOutputStream();
        DataOutputStream frame = new DataOutputStream(packet);
        frame.writeInt(payload.size() + padding + 1);
        frame.writeByte(padding);
        frame.write(payload.toByteArray());
        frame.write(new byte[padding]);
        return packet.toByteArray();
    }

    @Test
    void aServerThatSpeaksNonsenseGivesANoteAndNoFinding() throws Exception {
        byte[] noise = new byte[4000];
        new Random(3).nextBytes(noise);
        for (String scheme : List.of("tls", "ssh")) {
            NetworkProbe.Result result = ask(scheme, client -> client.getOutputStream().write(noise));

            assertEquals(List.of(), result.findings(), scheme);
            assertTrue(!result.notes().isEmpty(), scheme);
        }
    }

    @Test
    void aClosedPortGivesANote() throws Exception {
        int port;
        try (ServerSocket server = new ServerSocket(0)) {
            port = server.getLocalPort();
        }
        assertEquals(1, NetworkProbe.probe("tls://localhost:" + port).notes().size());
    }
}
