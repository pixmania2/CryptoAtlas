package io.cryptoatlas.collector.network;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sends one TLS opening message and reads the server's reply. It never finishes a handshake, so it needs no
 * cryptography of its own and can ask about algorithms this Java version does not have.
 */
final class TlsWire {

    static final int SSL_3_0 = 0x0300;
    static final int TLS_1_0 = 0x0301;
    static final int TLS_1_1 = 0x0302;
    static final int TLS_1_2 = 0x0303;
    static final int TLS_1_3 = 0x0304;

    /** Key exchange groups, in the order they are offered. */
    static final Map<Integer, String> GROUPS = new LinkedHashMap<>();
    static final Map<Integer, String> SUITES_13 = new LinkedHashMap<>();
    static final Map<Integer, String> SUITES_12 = new LinkedHashMap<>();

    static {
        GROUPS.put(0x11EC, "X25519MLKEM768");
        GROUPS.put(0x11EB, "SecP256r1MLKEM768");
        GROUPS.put(0x11ED, "SecP384r1MLKEM1024");
        GROUPS.put(0x0201, "MLKEM768");
        GROUPS.put(0x0202, "MLKEM1024");
        GROUPS.put(0x001D, "x25519");
        GROUPS.put(0x0017, "secp256r1");
        GROUPS.put(0x001E, "x448");
        GROUPS.put(0x0018, "secp384r1");
        GROUPS.put(0x0019, "secp521r1");
        GROUPS.put(0x0100, "ffdhe2048");
        GROUPS.put(0x0101, "ffdhe3072");
        GROUPS.put(0x0102, "ffdhe4096");

        SUITES_13.put(0x1301, "TLS_AES_128_GCM_SHA256");
        SUITES_13.put(0x1302, "TLS_AES_256_GCM_SHA384");
        SUITES_13.put(0x1303, "TLS_CHACHA20_POLY1305_SHA256");

        String[] older = {
                "C02B TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256", "C02C TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384",
                "C02F TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256", "C030 TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384",
                "CCA9 TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256", "CCA8 TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256",
                "CCAA TLS_DHE_RSA_WITH_CHACHA20_POLY1305_SHA256",
                "009E TLS_DHE_RSA_WITH_AES_128_GCM_SHA256", "009F TLS_DHE_RSA_WITH_AES_256_GCM_SHA384",
                "C023 TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA256", "C024 TLS_ECDHE_ECDSA_WITH_AES_256_CBC_SHA384",
                "C027 TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256", "C028 TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA384",
                "C009 TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA", "C00A TLS_ECDHE_ECDSA_WITH_AES_256_CBC_SHA",
                "C013 TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA", "C014 TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA",
                "0067 TLS_DHE_RSA_WITH_AES_128_CBC_SHA256", "006B TLS_DHE_RSA_WITH_AES_256_CBC_SHA256",
                "0033 TLS_DHE_RSA_WITH_AES_128_CBC_SHA", "0039 TLS_DHE_RSA_WITH_AES_256_CBC_SHA",
                "009C TLS_RSA_WITH_AES_128_GCM_SHA256", "009D TLS_RSA_WITH_AES_256_GCM_SHA384",
                "003C TLS_RSA_WITH_AES_128_CBC_SHA256", "003D TLS_RSA_WITH_AES_256_CBC_SHA256",
                "002F TLS_RSA_WITH_AES_128_CBC_SHA", "0035 TLS_RSA_WITH_AES_256_CBC_SHA",
                "C012 TLS_ECDHE_RSA_WITH_3DES_EDE_CBC_SHA", "0016 TLS_DHE_RSA_WITH_3DES_EDE_CBC_SHA",
                "000A TLS_RSA_WITH_3DES_EDE_CBC_SHA", "C011 TLS_ECDHE_RSA_WITH_RC4_128_SHA",
                "0005 TLS_RSA_WITH_RC4_128_SHA", "0004 TLS_RSA_WITH_RC4_128_MD5", "0009 TLS_RSA_WITH_DES_CBC_SHA"};
        for (String line : older) {
            SUITES_12.put(Integer.parseInt(line.substring(0, 4), 16), line.substring(5));
        }
    }

    private static final int[] SIGNATURES = {0x0905, 0x0904, 0x0906, 0x0403, 0x0503, 0x0603, 0x0807, 0x0808, 0x0804, 0x0805, 0x0806,
            0x0809, 0x080A, 0x080B, 0x0401, 0x0501, 0x0601, 0x0203, 0x0201};
    /** The fixed random value that marks a request to try again with another group (RFC 8446, section 4.1.3). */
    private static final byte[] RETRY = java.util.HexFormat.of().parseHex("cf21ad74e59a6111be1d8c021e65b891c2a211167abb8c5e079e09e2c8a8339c");

    /**
     * What the server chose.
     *
     * @param group       chosen key exchange group, or null when the reply does not say
     * @param groupBits   size of a Diffie-Hellman prime the server made itself, or 0
     * @param certificate the server's own certificate, or null when the protocol hides it
     */
    record Reply(int version, int suite, Integer group, int groupBits, byte[] certificate) {
    }

    /** The server answered, but refused what was offered. */
    static final class Refused extends IOException {
        Refused(String message) {
            super(message);
        }
    }

    private final String host;
    private final int port;
    private final int timeout;

    TlsWire(String host, int port, int timeout) {
        this.host = host;
        this.port = port;
        this.timeout = timeout;
    }

    Reply ask(int version, Iterable<Integer> suites, Iterable<Integer> groups) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeout);
            socket.setSoTimeout(timeout);
            socket.getOutputStream().write(hello(version, suites, groups));
            socket.getOutputStream().flush();
            return read(new DataInputStream(socket.getInputStream()), version);
        }
    }

    // ---------------------------------------------------------------- writing

    private static final class Out extends ByteArrayOutputStream {
        Out u8(int v) {
            write(v);
            return this;
        }

        Out u16(int v) {
            write(v >> 8);
            write(v);
            return this;
        }

        Out bytes(byte[] b) {
            writeBytes(b);
            return this;
        }

        /** The content with its length in front. */
        byte[] sized(int lengthBytes) {
            byte[] content = toByteArray();
            Out out = new Out();
            for (int shift = 8 * (lengthBytes - 1); shift >= 0; shift -= 8) {
                out.write(content.length >> shift);
            }
            return out.bytes(content).toByteArray();
        }
    }

    private byte[] hello(int version, Iterable<Integer> suites, Iterable<Integer> groups) {
        byte[] random = new byte[32];
        byte[] session = new byte[32];
        SecureRandom source = new SecureRandom();
        source.nextBytes(random);
        source.nextBytes(session);

        Out suiteList = new Out();
        suites.forEach(suiteList::u16);
        Out groupList = new Out();
        groups.forEach(groupList::u16);
        Out signatures = new Out();
        for (int s : SIGNATURES) {
            signatures.u16(s);
        }
        Out extensions = new Out();
        if (!host.matches("[\\d.]+|.*:.*")) {
            byte[] name = new Out().bytes(host.getBytes(StandardCharsets.US_ASCII)).sized(2);
            extension(extensions, 0x0000, new Out().u8(0).bytes(name).sized(2));
        }
        if (version > SSL_3_0) {
            extension(extensions, 0x000A, groupList.sized(2));
            extension(extensions, 0x000B, new Out().u8(0).sized(1));
            extension(extensions, 0x000D, signatures.sized(2));
        }
        if (version == TLS_1_3) {
            extension(extensions, 0x002B, new Out().u16(TLS_1_3).sized(1));
            // No key is offered, so the server has to name the group it wants.
            extension(extensions, 0x0033, new Out().sized(2));
        }
        Out body = new Out().u16(Math.min(version, TLS_1_2)).bytes(random)
                .bytes(new Out().bytes(session).sized(1)).bytes(suiteList.sized(2)).u8(1).u8(0);
        if (version > SSL_3_0) {
            body.bytes(extensions.sized(2));
        }
        byte[] handshake = new Out().u8(1).bytes(body.sized(3)).toByteArray();
        return new Out().u8(22).u16(Math.min(version, TLS_1_0)).bytes(new Out().bytes(handshake).sized(2)).toByteArray();
    }

    private static void extension(Out out, int type, byte[] content) {
        out.u16(type).bytes(new Out().bytes(content).sized(2));
    }

    // ---------------------------------------------------------------- reading

    private static Reply read(DataInputStream in, int asked) throws IOException {
        ByteArrayOutputStream pending = new ByteArrayOutputStream();
        int total = 0;
        Reply hello = null;
        while (true) {
            int type = in.read();
            if (type < 0) {
                if (hello != null) {
                    return hello;
                }
                throw new Refused("the server closed the connection");
            }
            in.readUnsignedShort();
            int length = in.readUnsignedShort();
            total += length;
            if (type != 21 && type != 22 || total > 1_000_000) {
                if (hello != null) {
                    return hello; // encrypted from here on
                }
                throw new IOException("This is not a TLS server");
            }
            byte[] record = new byte[length];
            in.readFully(record);
            if (type == 21) {
                if (hello != null) {
                    return hello;
                }
                throw new Refused("the server sent alert " + (record.length > 1 ? record[1] : 0));
            }
            pending.write(record);
            ByteBuffer messages = ByteBuffer.wrap(pending.toByteArray());
            while (messages.remaining() >= 4) {
                int start = messages.position();
                int kind = messages.get() & 0xFF;
                int size = (messages.get() & 0xFF) << 16 | messages.getShort() & 0xFFFF;
                if (size > messages.remaining()) {
                    messages.position(start);
                    break;
                }
                ByteBuffer message = messages.slice(messages.position(), size);
                messages.position(messages.position() + size);
                switch (kind) {
                    case 2 -> {
                        hello = serverHello(message);
                        if (hello.version != asked) {
                            throw new Refused("the server answered with another version");
                        }
                        if (hello.version == TLS_1_3) {
                            return hello;
                        }
                    }
                    case 11 -> hello = new Reply(hello.version, hello.suite, hello.group, 0, firstCertificate(message));
                    case 12 -> hello = keyExchange(hello, message);
                    case 14 -> {
                        return hello;
                    }
                    default -> {
                    }
                }
            }
            byte[] rest = new byte[messages.remaining()];
            messages.get(rest);
            pending.reset();
            pending.writeBytes(rest);
        }
    }

    private static Reply serverHello(ByteBuffer m) {
        int version = m.getShort() & 0xFFFF;
        byte[] random = new byte[32];
        m.get(random);
        m.position(m.position() + 1 + (m.get(m.position()) & 0xFF));
        int suite = m.getShort() & 0xFFFF;
        m.get();
        Integer group = null;
        if (m.remaining() >= 2) {
            m.getShort();
            while (m.remaining() >= 4) {
                int type = m.getShort() & 0xFFFF;
                int length = m.getShort() & 0xFFFF;
                ByteBuffer value = m.slice(m.position(), length);
                m.position(m.position() + length);
                if (type == 0x002B) {
                    version = value.getShort() & 0xFFFF;
                } else if (type == 0x0033 && (Arrays.equals(random, RETRY) || length >= 2)) {
                    group = value.getShort() & 0xFFFF;
                }
            }
        }
        return new Reply(version, suite, group, 0, null);
    }

    private static byte[] firstCertificate(ByteBuffer m) {
        m.position(3);
        if (m.remaining() < 3) {
            return null;
        }
        byte[] certificate = new byte[(m.get() & 0xFF) << 16 | m.getShort() & 0xFFFF];
        m.get(certificate);
        return certificate;
    }

    private static Reply keyExchange(Reply hello, ByteBuffer m) {
        String suite = SUITES_12.getOrDefault(hello.suite, "");
        if (suite.contains("_ECDHE_") && m.get() == 3) {
            return new Reply(hello.version, hello.suite, m.getShort() & 0xFFFF, 0, hello.certificate);
        }
        if (suite.contains("_DHE_")) {
            byte[] prime = new byte[m.getShort() & 0xFFFF];
            m.get(prime);
            return new Reply(hello.version, hello.suite, null, new java.math.BigInteger(1, prime).bitLength(), hello.certificate);
        }
        return hello;
    }

    static List<Integer> without(Iterable<Integer> all, List<Integer> used) {
        List<Integer> left = new ArrayList<>();
        all.forEach(left::add);
        left.removeAll(used);
        return left;
    }
}
