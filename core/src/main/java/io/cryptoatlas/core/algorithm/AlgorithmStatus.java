package io.cryptoatlas.core.algorithm;

import java.util.Set;

/** The policy-free facts about each family: is it quantum-vulnerable, and is it already weak today? */
final class AlgorithmStatus {

    private static final Set<String> SHOR = Set.of(
            "RSA", "RSASSA-PKCS1", "RSASSA-PSS", "RSAES-PKCS1", "RSAES-OAEP", "RSA/ECDSA",
            "DSA", "ECDSA", "EdDSA", "EC", "ECDH", "FFDH", "MQV", "ECIES", "ElGamal", "SM2", "SM9", "BLS",
            "GOST", "HPKE", "X3DH", "SRP", "J-PAKE", "SPAKE2", "SPAKE2PLUS", "OPAQUE");

    private static final Set<String> BROKEN = Set.of(
            "DES", "RC2", "RC4", "MD2", "MD4", "MD5", "PBES1", "Skipjack", "SSL", "SHA-0");

    /** Withdrawn or disallowed for new use by NIST, or limited by a 64-bit block. */
    private static final Set<String> DEPRECATED = Set.of(
            "3DES", "SHA-1", "DSA", "Blowfish", "IDEA", "CAST5", "RC5", "PBKDF1", "RSAES-PKCS1", "RIPEMD");

    private AlgorithmStatus() {
    }

    static QuantumStatus quantum(Algorithm a) {
        if (a.primitive() == Primitive.UNKNOWN) {
            return QuantumStatus.UNKNOWN;
        }
        if (a.family().equals("TLS")) {
            // TLS 1.3 can negotiate hybrid groups; earlier versions cannot.
            return a.mode() != null && a.mode().compareTo("1.3") < 0 ? QuantumStatus.VULNERABLE : QuantumStatus.DEPENDS;
        }
        if (a.family().equals("SSL")) {
            return QuantumStatus.VULNERABLE;
        }
        return SHOR.contains(a.family()) ? QuantumStatus.VULNERABLE : QuantumStatus.SAFE;
    }

    static ClassicalStatus classical(Algorithm a) {
        if (a.primitive() == Primitive.UNKNOWN) {
            return ClassicalStatus.UNKNOWN;
        }
        if (BROKEN.contains(a.family()) || "ecb".equals(a.mode()) || keyTooShort(a)) {
            return ClassicalStatus.BROKEN;
        }
        if (a.family().equals("TLS") && a.mode() != null && a.mode().compareTo("1.2") < 0) {
            return ClassicalStatus.DEPRECATED;
        }
        if (a.digest() != null && a.primitive() == Primitive.SIGNATURE) {
            if (BROKEN.contains(a.digest()) || a.digest().equals("SHA-1")) {
                return ClassicalStatus.BROKEN; // forging needs only a collision
            }
        }
        if (DEPRECATED.contains(a.family()) || (a.digest() != null && BROKEN.contains(a.digest()))) {
            return ClassicalStatus.DEPRECATED;
        }
        return ClassicalStatus.OK;
    }

    private static boolean keyTooShort(Algorithm a) {
        if (a.keyBits() == null) {
            return false;
        }
        return switch (a.family()) {
            case "RSA", "RSASSA-PKCS1", "RSASSA-PSS", "RSAES-PKCS1", "RSAES-OAEP", "DSA", "FFDH", "ElGamal" ->
                    a.keyBits() < 2048;
            case "EC", "ECDSA", "ECDH", "ECIES", "MQV" -> a.keyBits() < 224;
            case "AES", "HMAC", "Blowfish" -> a.keyBits() < 112;
            default -> false;
        };
    }
}
