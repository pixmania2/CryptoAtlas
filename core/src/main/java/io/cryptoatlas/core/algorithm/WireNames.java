package io.cryptoatlas.core.algorithm;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the names that TLS and SSH software use in settings and on the network. */
public final class WireNames {

    private static final Pattern OPENSSL = Pattern.compile(
            "(?:(ECDHE|DHE|EDH|ECDH|DH)-)?(?:(RSA|ECDSA|DSS)-)?(AES|CAMELLIA|ARIA)-?(128|192|256)(?:-(GCM|CCM8?|CBC))?(?:-(?:SHA\\d*|MD5))?");
    private static final Pattern SSH_KEX_GROUP = Pattern.compile("diffie-hellman-group(\\d+)-.*");
    private static final Map<String, Integer> GROUP_BITS = Map.of("1", 1024, "14", 2048, "15", 3072, "16", 4096, "17", 6144, "18", 8192);

    private WireNames() {
    }

    /** A TLS key exchange group. A hybrid group is named after its post-quantum half, which is what protects it. */
    public static Algorithm tlsGroup(String raw) {
        String name = raw.trim();
        String upper = name.toUpperCase(Locale.ROOT).replace("-", "").replace("_", "");
        if (upper.contains("MLKEM") || upper.contains("KYBER")) {
            return Algorithm.of("ML-KEM", Primitive.KEM).withKeyBits(upper.contains("1024") ? 1024 : upper.contains("512") ? 512 : 768);
        }
        Matcher ff = Pattern.compile("FFDHE(\\d+)").matcher(upper);
        if (ff.matches()) {
            return Algorithm.of("FFDH", Primitive.KEY_AGREEMENT).withKeyBits(Integer.valueOf(ff.group(1)));
        }
        String curve = AlgorithmNames.curve(name);
        return AlgorithmNames.keyAgreement("ECDH").withCurve(curve).withKeyBits(null);
    }

    /** True for groups that combine a classical exchange with a post-quantum one. */
    public static boolean isHybrid(String group) {
        String n = group.toLowerCase(Locale.ROOT);
        return (n.contains("mlkem") || n.contains("kyber") || n.contains("sntrup")) && (n.contains("25519") || n.contains("p256")
                || n.contains("p384") || n.contains("448") || n.contains("secp") || n.contains("nistp"));
    }

    /**
     * An OpenSSL cipher list entry such as {@code ECDHE-RSA-AES128-GCM-SHA256}, or a standard suite name. Empty for
     * keywords such as {@code HIGH}, whose meaning depends on the OpenSSL version.
     */
    public static List<Algorithm> suite(String raw) {
        String name = raw.trim().toUpperCase(Locale.ROOT);
        if (name.startsWith("TLS_") || name.startsWith("SSL_")) {
            return List.copyOf(AlgorithmNames.cipherSuite(name).values());
        }
        Matcher m = OPENSSL.matcher(name);
        String exchange = null;
        String signer = null;
        String cipher = null;
        if (m.matches()) {
            exchange = m.group(1);
            signer = m.group(2);
            String mode = m.group(5) == null ? "CBC" : m.group(5).replace("CCM8", "CCM_8");
            cipher = m.group(3) + "_" + m.group(4) + "_" + mode + "_SHA";
        } else {
            Matcher other = Pattern.compile("(?:(ECDHE|DHE|EDH|ECDH|DH)-)?(?:(RSA|ECDSA|DSS)-)?(CHACHA20-POLY1305|DES-CBC3|3DES|RC4|DES-CBC)(?:-(?:SHA\\d*|MD5))?").matcher(name);
            if (!other.matches()) {
                return List.of();
            }
            exchange = other.group(1);
            signer = other.group(2);
            cipher = switch (other.group(3)) {
                case "CHACHA20-POLY1305" -> "CHACHA20_POLY1305_SHA256";
                case "DES-CBC3", "3DES" -> "3DES_EDE_CBC_SHA";
                case "RC4" -> "RC4_128_SHA";
                default -> "DES_CBC_SHA";
            };
        }
        String start = exchange == null ? "RSA" : (exchange.equals("EDH") ? "DHE" : exchange) + "_" + (signer == null ? "RSA" : signer);
        return List.copyOf(AlgorithmNames.cipherSuite("TLS_" + start + "_WITH_" + cipher).values());
    }

    /** An SSH key exchange, host key, cipher or MAC name. Unknown names give an algorithm of unknown kind. */
    public static Algorithm ssh(String raw) {
        String n = raw.trim().toLowerCase(Locale.ROOT).replaceAll("@.*", "").replace("-cert-v01", "").replaceFirst("^(sk|webauthn-sk)-", "");
        if (n.startsWith("mlkem")) {
            return tlsGroup(n);
        }
        if (n.startsWith("sntrup")) {
            return Algorithm.of(n.replaceAll("^(sntrup\\d+).*", "$1"), Primitive.KEM);
        }
        if (n.startsWith("curve25519")) {
            return tlsGroup("x25519");
        }
        if (n.startsWith("curve448")) {
            return tlsGroup("x448");
        }
        if (n.startsWith("ecdh-sha2-")) {
            return tlsGroup(n.substring(10));
        }
        Matcher group = SSH_KEX_GROUP.matcher(n);
        if (group.matches()) {
            return Algorithm.of("FFDH", Primitive.KEY_AGREEMENT).withKeyBits(GROUP_BITS.get(group.group(1)));
        }
        if (n.startsWith("diffie-hellman")) {
            return Algorithm.of("FFDH", Primitive.KEY_AGREEMENT);
        }
        if (n.startsWith("ecdsa-sha2-")) {
            String curve = AlgorithmNames.curve(n.substring(11));
            return AlgorithmNames.signature((curve.equals("P-521") ? "SHA512" : curve.equals("P-384") ? "SHA384" : "SHA256") + "withECDSA")
                    .withCurve(curve);
        }
        switch (n) {
            case "ssh-rsa" -> {
                return AlgorithmNames.signature("SHA1withRSA");
            }
            case "rsa-sha2-256" -> {
                return AlgorithmNames.signature("SHA256withRSA");
            }
            case "rsa-sha2-512" -> {
                return AlgorithmNames.signature("SHA512withRSA");
            }
            case "ssh-dss" -> {
                return AlgorithmNames.signature("SHA1withDSA");
            }
            case "ssh-ed25519" -> {
                return AlgorithmNames.signature("Ed25519");
            }
            case "ssh-ed448" -> {
                return AlgorithmNames.signature("Ed448");
            }
            case "chacha20-poly1305" -> {
                return AlgorithmNames.cipher("ChaCha20-Poly1305");
            }
            default -> {
            }
        }
        if (n.startsWith("hmac-")) {
            String hash = n.substring(5).replace("-etm", "").replaceAll("-96$", "").replace("sha2-", "sha");
            return AlgorithmNames.mac("Hmac" + hash);
        }
        if (n.startsWith("umac-")) {
            return Algorithm.of("UMAC", Primitive.MAC);
        }
        Matcher aes = Pattern.compile("aes(128|192|256)-(ctr|cbc|gcm)").matcher(n);
        if (aes.matches()) {
            return AlgorithmNames.cipher("AES/" + aes.group(2).toUpperCase(Locale.ROOT) + "/NoPadding").withKeyBits(Integer.valueOf(aes.group(1)));
        }
        if (n.startsWith("3des")) {
            return AlgorithmNames.cipher("DESede/CBC/NoPadding");
        }
        if (n.startsWith("arcfour")) {
            return AlgorithmNames.cipher("RC4");
        }
        if (n.startsWith("blowfish")) {
            return AlgorithmNames.cipher("Blowfish/CBC/NoPadding");
        }
        return AlgorithmNames.unknown(raw);
    }

    /** Splits a list written with commas, colons or spaces. */
    public static List<String> list(String text) {
        List<String> parts = new ArrayList<>();
        for (String part : text.split("[,:\\s]+")) {
            if (!part.isBlank()) {
                parts.add(part.strip());
            }
        }
        return parts;
    }
}
