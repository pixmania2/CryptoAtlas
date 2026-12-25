package io.cryptoatlas.core.algorithm;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the names that OpenSSL and web browsers use, which JavaScript and Python programs pass on. */
public final class ScriptNames {

    private static final Pattern SIZED = Pattern.compile("(?:ID-)?(AES|CAMELLIA|ARIA|SM4|SEED)-?(128|192|256)?(?:-(.+))?");

    private ScriptNames() {
    }

    /** An OpenSSL cipher such as {@code aes-256-cbc}. A name without a mode means CBC there. */
    public static Algorithm openSslCipher(String raw) {
        String n = raw.trim().toUpperCase(Locale.ROOT).replace('_', '-');
        if (n.startsWith("CHACHA20") || n.startsWith("RC4")) {
            return AlgorithmNames.cipher(n.startsWith("RC4") ? "RC4" : n);
        }
        Matcher m = SIZED.matcher(n);
        String family;
        String mode;
        Integer bits = null;
        if (m.matches()) {
            family = m.group(1);
            bits = m.group(2) == null ? null : Integer.valueOf(m.group(2));
            mode = m.group(3);
        } else if (n.startsWith("DES-EDE") || n.startsWith("DES3") || n.startsWith("3DES")) {
            family = "DESEDE";
            // Two or three keys in ECB mode have no mode in their name.
            mode = n.matches("DES-EDE3?") ? "ECB" : n.replaceFirst("^(DES-EDE3?|DES3|3DES)-?", "");
        } else {
            Matcher other = Pattern.compile("(DES|RC2|RC5|BF|BLOWFISH|CAST5?|IDEA)(?:-?(?:40|64))?(?:-(.+))?").matcher(n);
            if (!other.matches()) {
                return AlgorithmNames.unknown(raw);
            }
            family = switch (other.group(1)) {
                case "BF" -> "BLOWFISH";
                case "CAST" -> "CAST5";
                default -> other.group(1);
            };
            mode = other.group(2);
        }
        if (mode == null || mode.isEmpty()) {
            mode = "CBC";
        }
        mode = mode.startsWith("WRAP") || mode.endsWith("WRAP") ? "KW" : mode.replaceFirst("-?(HMAC|SHA).*$", "").replaceFirst("^(CFB|OFB|CTR)\\d*$", "$1");
        Algorithm a = AlgorithmNames.cipher(family + "/" + mode + (mode.matches("CBC|ECB") ? "/PKCS5Padding" : "/NoPadding"));
        if (a.primitive() == Primitive.UNKNOWN) {
            return a;
        }
        if (mode.matches("OCB|SIV|GCM-SIV")) {
            a = Algorithm.of(a.family(), Primitive.AUTHENTICATED_ENCRYPTION).withMode(mode.toLowerCase(Locale.ROOT), null);
        }
        return bits == null ? a : a.withKeyBits(bits);
    }

    /** A hash in OpenSSL's spelling. {@code RSA-SHA256} names a signature there but gives only the hash. */
    public static Algorithm openSslDigest(String raw) {
        return AlgorithmNames.digest(raw.trim().replaceFirst("(?i)^(rsa|dsa|ecdsa|id-rsassa-pkcs1-v1_5-with)-", "").replaceFirst("(?i)^md5-sha1$", "md5"));
    }

    /** A signature that names only its hash. The key decides between RSA and elliptic curves, and both fall to Shor. */
    public static Algorithm openSslSignature(String raw) {
        String n = raw.trim().toUpperCase(Locale.ROOT);
        Algorithm digest = openSslDigest(raw);
        if (digest.primitive() == Primitive.UNKNOWN) {
            return AlgorithmNames.signature(raw);
        }
        if (n.startsWith("DSA-")) {
            return Algorithm.of("DSA", Primitive.SIGNATURE).withDigest(digest.displayName());
        }
        return signedWith(digest.displayName());
    }

    /** A signature whose key type is not known. */
    public static Algorithm signedWith(String digest) {
        return Algorithm.of("RSA/ECDSA", Primitive.SIGNATURE).withDigest(digest);
    }

    /** The kinds of key that Node's {@code generateKeyPair} makes. */
    public static Algorithm nodeKey(String raw) {
        String n = raw.trim().toLowerCase(Locale.ROOT);
        return switch (n) {
            case "rsa-pss" -> AlgorithmNames.keyPair("RSASSA-PSS");
            case "dh" -> AlgorithmNames.keyPair("DH");
            case "hmac" -> Algorithm.of("HMAC", Primitive.MAC);
            case "aes" -> AlgorithmNames.secretKey("AES");
            default -> AlgorithmNames.keyPair(raw);
        };
    }

    /** The names of the Web Crypto API. */
    public static Algorithm webCrypto(String raw) {
        String n = raw.trim().toUpperCase(Locale.ROOT);
        if (n.startsWith("AES-")) {
            String mode = n.substring(4);
            Algorithm a = AlgorithmNames.cipher("AES/" + (mode.equals("KW") ? "KW" : mode) + "/NoPadding");
            return mode.equals("OCB") ? Algorithm.of("AES", Primitive.AUTHENTICATED_ENCRYPTION).withMode("ocb", null) : a;
        }
        return switch (n) {
            case "RSASSA-PKCS1-V1_5" -> Algorithm.of("RSASSA-PKCS1", Primitive.SIGNATURE);
            case "RSA-PSS" -> Algorithm.of("RSASSA-PSS", Primitive.SIGNATURE);
            case "RSA-OAEP" -> Algorithm.of("RSAES-OAEP", Primitive.PUBLIC_KEY_ENCRYPTION).withMode(null, "oaep");
            case "RSAES-PKCS1-V1_5" -> AlgorithmNames.cipher("RSA");
            case "ECDSA" -> Algorithm.of("ECDSA", Primitive.SIGNATURE);
            case "HMAC" -> Algorithm.of("HMAC", Primitive.MAC);
            case "PBKDF2" -> Algorithm.of("PBKDF2", Primitive.KDF);
            case "HKDF" -> Algorithm.of("HKDF", Primitive.KDF);
            default -> {
                Algorithm key = AlgorithmNames.keyPair(raw);
                yield key.primitive() != Primitive.UNKNOWN ? key : AlgorithmNames.digest(raw);
            }
        };
    }

    /** An OpenSSL cipher list. Entries that only exclude something, and keywords such as {@code HIGH}, name nothing. */
    public static List<Algorithm> cipherList(String raw) {
        return WireNames.list(raw).stream().filter(e -> !e.startsWith("!") && !e.startsWith("-") && !e.startsWith("@"))
                .flatMap(e -> WireNames.suite(e.startsWith("+") ? e.substring(1) : e).stream()).distinct().toList();
    }

    /** TLS versions as Node and Python name them: {@code TLSv1_2_method}, {@code PROTOCOL_TLSv1}, {@code SSLv23}. */
    public static Algorithm protocol(String raw) {
        String n = raw.trim().toUpperCase(Locale.ROOT).replaceFirst("^PROTOCOL_", "").replaceFirst("_(CLIENT_|SERVER_)?METHOD$", "")
                .replaceFirst("_(CLIENT|SERVER)$", "").replace('_', '.');
        return AlgorithmNames.protocol(n.equals("SSLV23") || n.equals("TLS.CLIENT") ? "TLS" : n); // SSLv23 has long meant "any version"
    }
}
