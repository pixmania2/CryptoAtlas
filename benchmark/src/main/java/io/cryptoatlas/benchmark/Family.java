package io.cryptoatlas.benchmark;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The kind of algorithm behind a name, so that tools that write "SHA256withRSA", "RS256" and "RSASSA-PKCS1-SHA-256" can
 * be compared. It is coarse on purpose: key sizes, modes and curves are not compared, which helps every tool equally.
 */
record Family(String name, Role role) {

    enum Role { PUBLIC_KEY, POST_QUANTUM, HASH, MAC, KDF, CIPHER, TLS, SSH, ANY_PUBLIC_KEY, OTHER }

    /** Tools report the hash inside a signature or the cipher inside a TLS suite as findings of their own. */
    private static final Map<Role, Set<Role>> PARTS = Map.of(
            Role.PUBLIC_KEY, Set.of(Role.HASH, Role.MAC, Role.KDF, Role.CIPHER, Role.POST_QUANTUM),
            Role.POST_QUANTUM, Set.of(Role.HASH, Role.MAC, Role.KDF, Role.CIPHER, Role.PUBLIC_KEY),
            Role.MAC, Set.of(Role.HASH, Role.CIPHER),
            Role.KDF, Set.of(Role.HASH, Role.MAC),
            Role.TLS, Set.of(Role.HASH, Role.MAC, Role.CIPHER, Role.KDF, Role.PUBLIC_KEY, Role.ANY_PUBLIC_KEY),
            Role.SSH, Set.of(Role.HASH, Role.MAC, Role.CIPHER, Role.PUBLIC_KEY, Role.ANY_PUBLIC_KEY));

    private static final Map<Pattern, Family> NAMES = new LinkedHashMap<>();

    static {
        name("ML-KEM", Role.POST_QUANTUM, "ML-?KEM|KYBER");
        name("ML-DSA", Role.POST_QUANTUM, "ML-?DSA|DILITHIUM");
        name("SLH-DSA", Role.POST_QUANTUM, "SLH-?DSA|SPHINCS");
        name("post-quantum", Role.POST_QUANTUM, "FALCON|FN-DSA|XMSS|\\bLMS|\\bHSS|FRODO|MCELIECE|\\bBIKE|\\bHQC|NTRU|X-?WING|PICNIC|RAINBOW|NEWHOPE|MAYO|SNOVA|GMSS");
        name("TLS", Role.TLS, "^D?TLS|^SSL|\\bTLSV?1|\\bSSLV?[23]");
        name("SSH", Role.SSH, "^SSH\\b");
        name("PBKDF", Role.KDF, "PBKDF|^PBE|PBES|^PKCS-?12|PBMAC");
        name("bcrypt", Role.KDF, "BCRYPT");
        name("scrypt", Role.KDF, "SCRYPT");
        name("Argon2", Role.KDF, "ARGON");
        name("KDF", Role.KDF, "KDF|X9\\.63|CONCAT|COUNTERKDF|SP800");
        name("ECIES", Role.PUBLIC_KEY, "^ECIES|^IES|^HPKE");
        name("RSA", Role.PUBLIC_KEY, "RSA|RSS?SSA|^[RP]S(256|384|512)|OAEP|1\\.2\\.840\\.113549\\.1\\.1\\.1");
        name("elliptic", Role.PUBLIC_KEY, "ECDSA|ECDH|EDDSA|ED-?25519|ED-?448|X25519|X448|^DHKEM|\\bXDH|CURVE25519|SECP|PRIME256|^ES(256|384|512)|^EC\\b|^EC-|NIST ?P|^P-?(256|384|521)|ECMQV|SM2|ELLIPTIC|ECCSI|\\bECC\\b|BRAINPOOL|ECKCDSA|ECGOST|ECNR|NACL|SEALEDBOX");
        name("DH", Role.PUBLIC_KEY, "^FFDH|^DH|DIFFIE|MODP");
        name("DSA", Role.PUBLIC_KEY, "\\bDSA");
        name("ElGamal", Role.PUBLIC_KEY, "ELGAMAL");
        name("HMAC", Role.MAC, "HMAC|^HS(256|384|512)");
        name("MAC", Role.MAC, "CMAC|GMAC|KMAC|SIPHASH|CBC-?MAC|\\bMAC\\b|TUPLEHASH");
        name("ChaCha20", Role.CIPHER, "X?CHACHA|XSALSA|SALSA");
        name("Poly1305", Role.MAC, "POLY1305");
        name("AES", Role.CIPHER, "\\bAES|^A(128|192|256)|RIJNDAEL|FERNET");
        name("3DES", Role.CIPHER, "3-?DES|DES-?EDE|TRIPLE-?DES|TDEA|DESEDE");
        name("DES", Role.CIPHER, "\\bDES");
        name("RC4", Role.CIPHER, "RC4|ARCFOUR|\\bARC4");
        name("RC2", Role.CIPHER, "RC2|\\bARC2");
        name("Blowfish", Role.CIPHER, "BLOWFISH");
        name("SHA-3", Role.HASH, "SHA-?3\\b|SHA3-|KECCAK|SHAKE");
        name("SHA-1", Role.HASH, "SHA-?1\\b|^SHA$");
        name("SHA-224", Role.HASH, "SHA-?(2-)?224");
        name("SHA-256", Role.HASH, "SHA-?(2-)?256|^SHA-?2$");
        name("SHA-384", Role.HASH, "SHA-?(2-)?384");
        name("SHA-512", Role.HASH, "SHA-?(2-)?512");
        name("MD5", Role.HASH, "MD5");
        name("MD4", Role.HASH, "MD4");
        name("MD2", Role.HASH, "MD2");
        name("RIPEMD", Role.HASH, "RIPEMD|RMD160");
        name("BLAKE", Role.HASH, "BLAKE");
        name("hash", Role.HASH, "WHIRLPOOL|SM3|GOST ?R? ?34\\.?11|GOST3411|SKEIN|KUPYNA|DSTU7564|TIGER");
        name("unknown public key", Role.ANY_PUBLIC_KEY, "^UNKNOWN");
    }

    private static void name(String family, Role role, String pattern) {
        NAMES.put(Pattern.compile(pattern), new Family(family, role));
    }

    static Family of(String algorithm) {
        String name = algorithm.trim().toUpperCase(Locale.ROOT).replace('_', '-');
        for (Map.Entry<Pattern, Family> entry : NAMES.entrySet()) {
            if (entry.getKey().matcher(name).find()) {
                return entry.getValue();
            }
        }
        Matcher word = Pattern.compile("[A-Z]+\\d*").matcher(name);
        return new Family(word.find() ? word.group() : name, Role.OTHER);
    }

    boolean publicKey() {
        return role == Role.PUBLIC_KEY || role == Role.ANY_PUBLIC_KEY;
    }

    /** Whether a tool that reported {@code other} found this. */
    boolean sameAs(Family other) {
        return equals(other) || other.role == Role.ANY_PUBLIC_KEY && publicKey() || role == Role.ANY_PUBLIC_KEY && other.publicKey();
    }

    /** Whether {@code other} is a building block of this, so that reporting it is neither a hit nor a mistake. */
    boolean contains(Family other) {
        return PARTS.getOrDefault(role, Set.of()).contains(other.role);
    }
}
