package io.cryptoatlas.core.algorithm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the many spellings of an algorithm name into one {@link Algorithm}. Each method covers one naming
 * scheme: the JCA service names, JWT identifiers, curves, TLS versions and TLS cipher suites.
 */
public final class AlgorithmNames {

    private static final Pattern SHA2 = Pattern.compile("SHA-?2?-?(224|256|384|512)(?:[/-](224|256))?");
    private static final Pattern SHA3 = Pattern.compile("SHA3-?(224|256|384|512)");
    private static final Pattern SHAKE = Pattern.compile("SHAKE-?(128|256).*");
    private static final Pattern KEY_SIZE_SUFFIX = Pattern.compile("(AES|ARIA|CAMELLIA|SM4|SEED)[_-]?(128|192|256)");
    private static final Pattern ML = Pattern.compile("(?:HASH)?ML-?(KEM|DSA)-?(\\d+)?.*");
    private static final Pattern SUITE = Pattern.compile("(?:TLS|SSL)_(?:(.+)_WITH_)?(.+)");

    private AlgorithmNames() {
    }

    // ---------------------------------------------------------------- hashes, MACs, KDFs

    public static Algorithm digest(String raw) {
        String name = digestName(raw);
        if (name == null) {
            return unknown(raw);
        }
        String family = digestFamily(name);
        Algorithm algorithm = Algorithm.of(family, Primitive.HASH);
        Matcher size = Pattern.compile("(?:SHA-|SHA3-)(224|256|384|512)(?:/(224|256))?").matcher(name);
        if (size.matches()) {
            return size.group(2) == null ? algorithm.withKeyBits(Integer.parseInt(size.group(1)))
                    : algorithm.withKeyBits(Integer.parseInt(size.group(2))).withDigest(name); // SHA-512 cut short is not SHA-256
        }
        return name.startsWith("SHAKE") ? algorithm.withDigest(name) : algorithm;
    }

    /** Normalizes a hash name to {@code SHA-256}, {@code SHA3-512}, {@code MD5} and so on, or returns null. */
    static String digestName(String raw) {
        String n = raw.trim().toUpperCase(Locale.ROOT).replace('_', '-');
        switch (n) {
            case "SHA", "SHA1", "SHA-1" -> {
                return "SHA-1";
            }
            case "MD2", "MD4", "MD5" -> {
                return n;
            }
            case "WHIRLPOOL" -> {
                return "Whirlpool";
            }
            case "SM3" -> {
                return "SM3";
            }
            default -> {
            }
        }
        Matcher m = SHA3.matcher(n);
        if (m.matches()) {
            return "SHA3-" + m.group(1);
        }
        m = SHA2.matcher(n);
        if (m.matches()) {
            return "SHA-" + m.group(1) + (m.group(2) != null ? "/" + m.group(2) : "");
        }
        m = SHAKE.matcher(n);
        if (m.matches()) {
            return "SHAKE" + m.group(1);
        }
        if (n.startsWith("RIPEMD")) {
            return "RIPEMD";
        }
        if (n.startsWith("BLAKE2")) {
            return "BLAKE2";
        }
        if (n.startsWith("BLAKE3")) {
            return "BLAKE3";
        }
        return null;
    }

    private static String digestFamily(String name) {
        if (name.equals("SHA-1")) {
            return "SHA-1";
        }
        if (name.startsWith("SHA3-") || name.startsWith("SHAKE")) {
            return "SHA-3";
        }
        return name.startsWith("SHA-") ? "SHA-2" : name;
    }

    public static Algorithm mac(String raw) {
        String n = raw.trim().toUpperCase(Locale.ROOT);
        if (n.startsWith("PBEWITHHMAC") || n.startsWith("HMACPBE")) {
            String hash = digestName(n.replace("PBEWITHHMAC", "").replace("HMACPBE", ""));
            return Algorithm.of("PBMAC1", Primitive.MAC).withDigest(hash);
        }
        if (n.startsWith("HMAC")) {
            String hash = digestName(n.substring(4).replaceFirst("^[-/]", ""));
            return Algorithm.of("HMAC", Primitive.MAC).withDigest(hash);
        }
        if (n.equals("CBC-MAC")) {
            return Algorithm.of("CBC-MAC", Primitive.MAC);
        }
        if (n.startsWith("KMAC")) {
            return Algorithm.of(n, Primitive.MAC);
        }
        if (n.contains("CMAC")) {
            return Algorithm.of("CMAC", Primitive.MAC);
        }
        if (n.contains("GMAC")) {
            return Algorithm.of("AES", Primitive.MAC).withMode("gmac", null);
        }
        if (n.startsWith("POLY1305")) {
            return Algorithm.of("Poly1305", Primitive.MAC);
        }
        if (n.startsWith("SIPHASH")) {
            return Algorithm.of("SipHash", Primitive.MAC);
        }
        return unknown(raw);
    }

    public static Algorithm secretKeyFactory(String raw) {
        String n = raw.trim().toUpperCase(Locale.ROOT);
        if (n.startsWith("PBKDF2")) {
            String hash = digestName(n.replaceFirst("PBKDF2(WITH)?(HMAC)?", "").replaceFirst("(AND|WITH)8BIT$", ""));
            return Algorithm.of("PBKDF2", Primitive.KDF).withDigest(hash == null ? "SHA-1" : hash);
        }
        if (n.startsWith("PBE")) {
            return passwordBased(n);
        }
        if (n.startsWith("SCRYPT")) {
            return Algorithm.of("scrypt", Primitive.KDF);
        }
        return cipher(raw).withMode(null, null);
    }

    public static Algorithm kdf(String raw) {
        String n = raw.trim().toUpperCase(Locale.ROOT);
        if (n.startsWith("HKDF")) {
            return Algorithm.of("HKDF", Primitive.KDF).withDigest(digestName(n.replaceFirst("HKDF[-_]?", "")));
        }
        return secretKeyFactory(raw);
    }

    private static Algorithm passwordBased(String n) {
        // PBES2 always names an HMAC and AES; everything else is the old PKCS#5 v1.5 or PKCS#12 scheme.
        if (n.contains("HMAC") && n.contains("AES")) {
            Matcher hash = Pattern.compile("HMAC(SHA-?\\d+(?:/\\d+)?)AND").matcher(n);
            Matcher bits = Pattern.compile("AES_?(128|256)").matcher(n);
            Algorithm a = Algorithm.of("PBES2", Primitive.BLOCK_CIPHER).withDigest(hash.find() ? digestName(hash.group(1)) : null);
            return bits.find() ? a.withKeyBits(Integer.parseInt(bits.group(1))) : a;
        }
        Matcher hash = Pattern.compile("PBEWITH(SHA-?\\d*|MD5|MD2)AND.*").matcher(n);
        return Algorithm.of("PBES1", Primitive.BLOCK_CIPHER).withDigest(hash.matches() ? digestName(hash.group(1)) : null);
    }

    // ---------------------------------------------------------------- encryption

    /**
     * Parses a JCA transformation such as {@code AES/GCM/NoPadding}. A bare block cipher name means ECB with
     * PKCS#5 padding in the JDK's own provider, so {@code AES} alone is reported as ECB.
     */
    public static Algorithm cipher(String raw) {
        String[] parts = raw.trim().split("/");
        String n = parts[0].trim().toUpperCase(Locale.ROOT);
        String mode = parts.length > 1 ? mode(parts[1]) : null;
        String padding = parts.length > 2 ? padding(parts[2]) : null;

        if (n.startsWith("PBE")) {
            return passwordBased(n);
        }
        if (n.equals("RSA")) {
            boolean oaep = "oaep".equals(padding);
            boolean raw15 = "raw".equals(padding);
            return Algorithm.of(oaep ? "RSAES-OAEP" : raw15 ? "RSA" : "RSAES-PKCS1", Primitive.PUBLIC_KEY_ENCRYPTION)
                    .withMode(null, padding == null ? "pkcs1v15" : padding);
        }
        if (n.startsWith("ECIES")) {
            return Algorithm.of("ECIES", Primitive.PUBLIC_KEY_ENCRYPTION);
        }
        if (n.startsWith("ELGAMAL")) {
            return Algorithm.of("ElGamal", Primitive.PUBLIC_KEY_ENCRYPTION);
        }
        if (n.startsWith("CHACHA")) {
            boolean aead = n.contains("POLY1305");
            return Algorithm.of("ChaCha20", aead ? Primitive.AUTHENTICATED_ENCRYPTION : Primitive.STREAM_CIPHER);
        }
        if (n.equals("RC4") || n.equals("ARCFOUR") || n.equals("ARC4")) {
            return Algorithm.of("RC4", Primitive.STREAM_CIPHER);
        }
        if (n.startsWith("SALSA20")) {
            return Algorithm.of("Salsa20", Primitive.STREAM_CIPHER);
        }
        Integer bits = null;
        Matcher sized = KEY_SIZE_SUFFIX.matcher(n);
        if (sized.matches()) {
            n = sized.group(1);
            bits = Integer.parseInt(sized.group(2));
        }
        boolean wrap = n.startsWith("AESWRAP") || n.startsWith("AESKW") || "kw".equals(mode) || "kwp".equals(mode);
        String family = blockCipherFamily(wrap ? "AES" : n);
        if (family == null) {
            return unknown(raw);
        }
        if (wrap) {
            return Algorithm.of(family, Primitive.BLOCK_CIPHER).withKeyBits(bits).withMode("wrap", null);
        }
        if (mode == null) {
            mode = "ecb";
            padding = "pkcs5";
        }
        Primitive primitive = mode.equals("gcm") || mode.equals("ccm")
                ? Primitive.AUTHENTICATED_ENCRYPTION : Primitive.BLOCK_CIPHER;
        return Algorithm.of(family, primitive).withKeyBits(bits).withMode(mode, padding);
    }

    /** A symmetric key name with no mode, as used by {@code KeyGenerator} and {@code SecretKeySpec}. */
    public static Algorithm secretKey(String raw) {
        String n = raw.trim().toUpperCase(Locale.ROOT);
        if (n.startsWith("HMAC")) {
            return mac(raw);
        }
        Algorithm a = n.startsWith("PBKDF2") ? secretKeyFactory(raw) : cipher(raw.split("/")[0]);
        return a.withMode(null, null);
    }

    private static String blockCipherFamily(String n) {
        return switch (n) {
            case "AES", "RIJNDAEL" -> "AES";
            case "DES" -> "DES";
            case "DESEDE", "TRIPLEDES", "3DES", "DESEDEWRAP" -> "3DES";
            case "RC2" -> "RC2";
            case "RC5" -> "RC5";
            case "RC6" -> "RC6";
            case "BLOWFISH" -> "Blowfish";
            case "TWOFISH" -> "Twofish";
            case "SERPENT" -> "Serpent";
            case "IDEA" -> "IDEA";
            case "CAST5" -> "CAST5";
            case "CAST6" -> "CAST6";
            case "CAMELLIA" -> "CAMELLIA";
            case "ARIA" -> "ARIA";
            case "SEED" -> "SEED";
            case "SM4" -> "SM4";
            case "SKIPJACK" -> "Skipjack";
            default -> null;
        };
    }

    private static String mode(String raw) {
        String m = raw.trim().toLowerCase(Locale.ROOT);
        if (m.isEmpty() || m.equals("none")) {
            return null;
        }
        return m.replaceFirst("^(cfb|ofb)\\d+$", "$1");
    }

    private static String padding(String raw) {
        String p = raw.trim().toUpperCase(Locale.ROOT);
        if (p.startsWith("OAEP")) {
            return "oaep";
        }
        return switch (p) {
            case "PKCS5PADDING" -> "pkcs5";
            case "PKCS7PADDING" -> "pkcs7";
            case "PKCS1PADDING" -> "pkcs1v15";
            case "NOPADDING" -> "raw";
            default -> "other";
        };
    }

    // ---------------------------------------------------------------- public-key algorithms

    /** Providers accept an object identifier wherever they accept a name. */
    private static final Map<String, String> OBJECT_IDS = Map.ofEntries(
            Map.entry("2.16.840.1.101.3.4.4.1", "ML-KEM-512"), Map.entry("2.16.840.1.101.3.4.4.2", "ML-KEM-768"),
            Map.entry("2.16.840.1.101.3.4.4.3", "ML-KEM-1024"), Map.entry("2.16.840.1.101.3.4.3.17", "ML-DSA-44"),
            Map.entry("2.16.840.1.101.3.4.3.18", "ML-DSA-65"), Map.entry("2.16.840.1.101.3.4.3.19", "ML-DSA-87"),
            Map.entry("1.2.840.113549.1.1.1", "RSA"), Map.entry("1.2.840.113549.1.1.5", "SHA1withRSA"),
            Map.entry("1.2.840.113549.1.1.10", "RSASSA-PSS"), Map.entry("1.2.840.113549.1.1.11", "SHA256withRSA"),
            Map.entry("1.2.840.113549.1.1.12", "SHA384withRSA"), Map.entry("1.2.840.113549.1.1.13", "SHA512withRSA"),
            Map.entry("1.2.840.10045.2.1", "EC"), Map.entry("1.2.840.10045.4.3.2", "SHA256withECDSA"),
            Map.entry("1.2.840.10045.4.3.3", "SHA384withECDSA"), Map.entry("1.2.840.10045.4.3.4", "SHA512withECDSA"),
            Map.entry("1.3.101.110", "X25519"), Map.entry("1.3.101.112", "Ed25519"));

    private static String withoutObjectId(String name) {
        String id = name.trim().replaceFirst("^(?i:OID\\.)", "");
        if (id.matches("2\\.16\\.840\\.1\\.101\\.3\\.4\\.3\\.(2\\d|3[01])")) {
            return "SLH-DSA";
        }
        return OBJECT_IDS.getOrDefault(id, name).trim();
    }

    public static Algorithm signature(String raw) {
        String n = withoutObjectId(raw).toUpperCase(Locale.ROOT);
        Algorithm pq = postQuantum(n);
        if (pq != null) {
            return pq;
        }
        if (n.startsWith("ED25519") || n.startsWith("ED448")) {
            return Algorithm.of("EdDSA", Primitive.SIGNATURE).withCurve(n.startsWith("ED448") ? "Ed448" : "Ed25519");
        }
        if (n.equals("EDDSA")) {
            return Algorithm.of("EdDSA", Primitive.SIGNATURE);
        }
        if (n.equals("RSASSA-PSS") || n.equals("RSAPSS")) {
            return Algorithm.of("RSASSA-PSS", Primitive.SIGNATURE);
        }
        int with = n.indexOf("WITH");
        if (with < 0) {
            return switch (n) {
                case "DSA", "DSS" -> Algorithm.of("DSA", Primitive.SIGNATURE).withDigest("SHA-1");
                case "ECDSA" -> Algorithm.of("ECDSA", Primitive.SIGNATURE).withDigest("SHA-1");
                case "RSA" -> Algorithm.of("RSASSA-PKCS1", Primitive.SIGNATURE);
                default -> unknown(raw);
            };
        }
        String hash = n.startsWith("NONE") ? null : digestName(n.substring(0, with));
        String key = n.substring(with + 4);
        if (key.startsWith("RSA")) {
            boolean pss = key.contains("MGF1") || key.contains("PSS");
            return Algorithm.of(pss ? "RSASSA-PSS" : "RSASSA-PKCS1", Primitive.SIGNATURE).withDigest(hash);
        }
        if (key.startsWith("ECDSA") || key.startsWith("PLAIN-ECDSA") || key.startsWith("CVC-ECDSA")) {
            return Algorithm.of("ECDSA", Primitive.SIGNATURE).withDigest(hash);
        }
        if (key.startsWith("DSA")) {
            return Algorithm.of("DSA", Primitive.SIGNATURE).withDigest(hash);
        }
        if (key.startsWith("SM2")) {
            return Algorithm.of("SM2", Primitive.SIGNATURE).withDigest(hash);
        }
        return unknown(raw);
    }

    /** Key pair and key factory names, where the later use of the key is not known yet. */
    public static Algorithm keyPair(String raw) {
        String n = withoutObjectId(raw).toUpperCase(Locale.ROOT);
        Algorithm pq = postQuantum(n);
        if (pq != null) {
            return pq;
        }
        return switch (n) {
            case "RSA" -> Algorithm.of("RSA", Primitive.PUBLIC_KEY_ENCRYPTION);
            case "RSASSA-PSS" -> Algorithm.of("RSASSA-PSS", Primitive.SIGNATURE);
            case "EC", "ECDSA" -> Algorithm.of(n.equals("EC") ? "EC" : "ECDSA", n.equals("EC") ? Primitive.OTHER : Primitive.SIGNATURE);
            case "DSA" -> Algorithm.of("DSA", Primitive.SIGNATURE);
            case "ELGAMAL" -> Algorithm.of("ElGamal", Primitive.PUBLIC_KEY_ENCRYPTION);
            default -> {
                Algorithm agreement = keyAgreement(n);
                yield agreement.primitive() != Primitive.UNKNOWN ? agreement : signature(raw);
            }
        };
    }

    public static Algorithm keyAgreement(String raw) {
        String n = raw.trim().toUpperCase(Locale.ROOT);
        if (n.startsWith("ECDH") || n.startsWith("ECCDH")) {
            return Algorithm.of("ECDH", Primitive.KEY_AGREEMENT);
        }
        if (n.startsWith("ECMQV") || n.equals("MQV")) {
            return Algorithm.of("MQV", Primitive.KEY_AGREEMENT);
        }
        return switch (n) {
            case "DH", "DIFFIEHELLMAN", "DIFFIE-HELLMAN" -> Algorithm.of("FFDH", Primitive.KEY_AGREEMENT);
            case "X25519" -> Algorithm.of("ECDH", Primitive.KEY_AGREEMENT).withCurve("X25519");
            case "X448" -> Algorithm.of("ECDH", Primitive.KEY_AGREEMENT).withCurve("X448");
            case "XDH" -> Algorithm.of("ECDH", Primitive.KEY_AGREEMENT);
            default -> unknown(raw);
        };
    }

    public static Algorithm kem(String raw) {
        String n = withoutObjectId(raw).toUpperCase(Locale.ROOT);
        Algorithm pq = postQuantum(n);
        if (pq != null) {
            return pq;
        }
        return n.equals("DHKEM") ? Algorithm.of("ECDH", Primitive.KEM) : unknown(raw);
    }

    private static Algorithm postQuantum(String n) {
        Matcher ml = ML.matcher(n);
        if (ml.matches()) {
            boolean kem = ml.group(1).equals("KEM");
            Algorithm a = Algorithm.of(kem ? "ML-KEM" : "ML-DSA", kem ? Primitive.KEM : Primitive.SIGNATURE);
            return ml.group(2) != null ? a.withKeyBits(Integer.parseInt(ml.group(2))) : a;
        }
        if (n.startsWith("SLH-DSA") || n.startsWith("SPHINCS")) {
            return Algorithm.of("SLH-DSA", Primitive.SIGNATURE);
        }
        if (n.startsWith("FALCON") || n.startsWith("FN-DSA")) {
            return Algorithm.of("Falcon", Primitive.SIGNATURE);
        }
        if (n.startsWith("LMS") || n.startsWith("HSS")) {
            return Algorithm.of("LMS", Primitive.SIGNATURE);
        }
        if (n.startsWith("XMSS")) {
            return Algorithm.of("XMSS", Primitive.SIGNATURE);
        }
        return switch (n) {
            case "HQC" -> Algorithm.of("HQC", Primitive.KEM);
            case "FRODOKEM", "FRODO" -> Algorithm.of("FrodoKEM", Primitive.KEM);
            case "CMCE", "MCELIECE", "CLASSIC-MCELIECE" -> Algorithm.of("Classic McEliece", Primitive.KEM);
            case "BIKE" -> Algorithm.of("BIKE", Primitive.KEM);
            case "NTRU" -> Algorithm.of("NTRU", Primitive.KEM);
            default -> null;
        };
    }

    /** Normalizes a curve name to its NIST name where it has one. */
    public static String curve(String raw) {
        String n = raw.trim().toLowerCase(Locale.ROOT).replace("_", "-");
        return switch (n) {
            case "secp192r1", "prime192v1", "p-192", "nistp192" -> "P-192";
            case "secp224r1", "p-224", "nistp224" -> "P-224";
            case "secp256r1", "prime256v1", "p-256", "nistp256" -> "P-256";
            case "secp384r1", "p-384", "nistp384" -> "P-384";
            case "secp521r1", "p-521", "nistp521" -> "P-521";
            case "x25519", "curve25519" -> "X25519";
            case "x448", "curve448" -> "X448";
            case "ed25519" -> "Ed25519";
            case "ed448" -> "Ed448";
            default -> raw.trim();
        };
    }

    /** Key size in bits that a curve name implies, or null. */
    public static Integer curveBits(String curve) {
        if (curve == null) {
            return null;
        }
        switch (curve) {
            case "X25519", "Ed25519" -> {
                return 256;
            }
            case "X448", "Ed448" -> {
                return 448;
            }
            default -> {
                Matcher m = Pattern.compile("\\D*(\\d{3}).*").matcher(curve);
                return m.matches() ? Integer.valueOf(m.group(1)) : null;
            }
        }
    }

    // ---------------------------------------------------------------- JWT

    /** JOSE names ({@code RS256}) and the longer names Java libraries use for them ({@code RSA256}). */
    public static Algorithm jose(String raw) {
        String n = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        Matcher m = Pattern.compile("(HS|HMAC|RS|RSA|PS|ES|ECDSA)(256K?|384|512)").matcher(n);
        if (m.matches()) {
            String hash = "SHA-" + m.group(2).replace("K", "");
            Algorithm a = switch (m.group(1)) {
                case "HS", "HMAC" -> Algorithm.of("HMAC", Primitive.MAC);
                case "RS", "RSA" -> Algorithm.of("RSASSA-PKCS1", Primitive.SIGNATURE);
                case "PS" -> Algorithm.of("RSASSA-PSS", Primitive.SIGNATURE);
                default -> Algorithm.of("ECDSA", Primitive.SIGNATURE).withCurve(switch (m.group(2)) {
                    case "256" -> "P-256";
                    case "256K" -> "secp256k1";
                    case "384" -> "P-384";
                    default -> "P-521";
                });
            };
            return a.withDigest(hash);
        }
        if (n.equals("EDDSA") || n.equals("ED25519") || n.equals("ED448")) {
            return signature(n);
        }
        if (n.startsWith("RSA_OAEP")) {
            return Algorithm.of("RSAES-OAEP", Primitive.PUBLIC_KEY_ENCRYPTION).withMode(null, "oaep");
        }
        if (n.equals("RSA1_5")) {
            return Algorithm.of("RSAES-PKCS1", Primitive.PUBLIC_KEY_ENCRYPTION).withMode(null, "pkcs1v15");
        }
        if (n.startsWith("ECDH_ES") || n.startsWith("ECDH_1PU")) {
            return Algorithm.of("ECDH", Primitive.KEY_AGREEMENT);
        }
        m = Pattern.compile("A(128|192|256)(GCM|KW|GCMKW|CBC_HS\\d+)").matcher(n);
        if (m.matches()) {
            String mode = m.group(2).startsWith("GCM") ? "gcm" : m.group(2).equals("KW") ? "wrap" : "cbc";
            return Algorithm.of("AES", mode.equals("wrap") ? Primitive.BLOCK_CIPHER : Primitive.AUTHENTICATED_ENCRYPTION)
                    .withKeyBits(Integer.parseInt(m.group(1))).withMode(mode, null);
        }
        return unknown(raw);
    }

    // ---------------------------------------------------------------- TLS

    /** A protocol version. The version is kept in {@code mode}; it is null for a bare {@code TLS}. */
    public static Algorithm protocol(String raw) {
        String n = raw.trim().toUpperCase(Locale.ROOT);
        if (n.startsWith("SSL")) {
            return Algorithm.of("SSL", Primitive.OTHER).withMode(n.contains("3") ? "3.0" : null, null);
        }
        Matcher m = Pattern.compile("D?TLS(?:V(1(?:\\.\\d)?))?").matcher(n);
        if (!m.matches()) {
            return unknown(raw);
        }
        String version = m.group(1);
        return Algorithm.of("TLS", Primitive.OTHER).withMode("1".equals(version) ? "1.0" : version, null);
    }

    /** The separate algorithms inside a TLS cipher suite, in the order key exchange, authentication, cipher, hash. */
    public static Map<String, Algorithm> cipherSuite(String raw) {
        Map<String, Algorithm> parts = new LinkedHashMap<>();
        Matcher m = SUITE.matcher(raw.trim().toUpperCase(Locale.ROOT));
        if (!m.matches()) {
            return parts;
        }
        String exchange = m.group(1);
        if (exchange != null) {
            if (exchange.startsWith("ECDHE") || exchange.startsWith("ECDH")) {
                parts.put("keyExchange", Algorithm.of("ECDH", Primitive.KEY_AGREEMENT));
            } else if (exchange.startsWith("DHE") || exchange.startsWith("DH")) {
                parts.put("keyExchange", Algorithm.of("FFDH", Primitive.KEY_AGREEMENT));
            } else if (exchange.startsWith("RSA")) {
                parts.put("keyExchange", Algorithm.of("RSAES-PKCS1", Primitive.PUBLIC_KEY_ENCRYPTION));
            }
            if (exchange.endsWith("ECDSA")) {
                parts.put("authentication", Algorithm.of("ECDSA", Primitive.SIGNATURE));
            } else if (exchange.endsWith("RSA") && !exchange.equals("RSA")) { // plain RSA proves identity by decrypting
                parts.put("authentication", Algorithm.of("RSASSA-PKCS1", Primitive.SIGNATURE));
            }
        }
        List<String> tail = new ArrayList<>(List.of(m.group(2).split("_")));
        Algorithm cipher = suiteCipher(tail);
        if (cipher != null) {
            parts.put("cipher", cipher);
        }
        return parts;
    }

    private static Algorithm suiteCipher(List<String> tail) {
        String text = String.join("_", tail);
        if (text.startsWith("CHACHA20")) {
            return cipher("ChaCha20-Poly1305");
        }
        if (text.startsWith("RC4")) {
            return cipher("RC4");
        }
        if (text.startsWith("3DES")) {
            return cipher("DESede/CBC/PKCS5Padding");
        }
        if (text.startsWith("DES")) {
            return cipher("DES/CBC/PKCS5Padding");
        }
        Matcher m = Pattern.compile("(AES|CAMELLIA|ARIA)_(\\d+)_(CBC|GCM|CCM).*").matcher(text);
        return m.matches() ? cipher(m.group(1) + "/" + m.group(3) + "/NoPadding").withKeyBits(Integer.parseInt(m.group(2))) : null;
    }

    public static Algorithm random(String raw) {
        String n = raw.trim().toUpperCase(Locale.ROOT);
        return Algorithm.of(n.equals("SHA1PRNG") ? "SHA1PRNG" : raw.trim(), Primitive.DRBG);
    }

    public static Algorithm unknown(String raw) {
        return Algorithm.of(raw == null || raw.isBlank() ? "unknown" : raw.trim(), Primitive.UNKNOWN);
    }
}
