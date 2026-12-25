package io.cryptoatlas.core.algorithm;

import java.util.Locale;

/**
 * A normalized algorithm. {@code family} uses the CycloneDX 1.7 family names where one exists, so
 * {@code DESede}, {@code TripleDES} and {@code 3DES} all become {@code 3DES}.
 *
 * @param family  normalized family, or the raw name when the family is not known
 * @param digest  hash used inside a signature, MAC or KDF; null when there is none
 * @param keyBits key or parameter size; null when the evidence does not say
 * @param curve   normalized curve name such as {@code P-256}; null when there is none
 * @param mode    block cipher mode in lower case; null when there is none
 * @param padding CycloneDX padding name; null when there is none
 */
public record Algorithm(
        String family,
        Primitive primitive,
        String digest,
        Integer keyBits,
        String curve,
        String mode,
        String padding) {

    public static Algorithm of(String family, Primitive primitive) {
        return new Algorithm(family, primitive, null, null, null, null, null);
    }

    public Algorithm withDigest(String value) {
        return new Algorithm(family, primitive, value, keyBits, curve, mode, padding);
    }

    public Algorithm withKeyBits(Integer value) {
        return new Algorithm(family, primitive, digest, value, curve, mode, padding);
    }

    public Algorithm withCurve(String value) {
        return new Algorithm(family, primitive, digest, keyBits, value, mode, padding);
    }

    public Algorithm withMode(String newMode, String newPadding) {
        return new Algorithm(family, primitive, digest, keyBits, curve, newMode, newPadding);
    }

    public QuantumStatus quantum() {
        return AlgorithmStatus.quantum(this);
    }

    public ClassicalStatus classical() {
        return AlgorithmStatus.classical(this);
    }

    public Verdict verdict() {
        return Verdict.of(this);
    }

    /** Short human name, such as {@code RSASSA-PKCS1-SHA-256} or {@code AES-ECB}. */
    public String displayName() {
        if (family.equals("SHA-3") && digest != null) {
            return digest; // SHAKE128 has no fixed length
        }
        if (keyBits != null && (family.equals("SHA-2") || family.equals("SHA-3"))) {
            return digest != null ? digest : (family.equals("SHA-2") ? "SHA-" : "SHA3-") + keyBits; // the names people know them by
        }
        StringBuilder name = new StringBuilder(family);
        if (curve != null) {
            name.append('-').append(curve);
        } else if (keyBits != null) {
            name.append('-').append(keyBits);
        }
        if (mode != null) {
            name.append('-').append(mode.toUpperCase(Locale.ROOT));
        }
        if (digest != null) {
            name.append('-').append(digest);
        }
        return name.toString();
    }
}
