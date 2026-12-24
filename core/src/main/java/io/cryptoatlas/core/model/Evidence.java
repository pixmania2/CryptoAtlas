package io.cryptoatlas.core.model;

/**
 * One reason to believe a finding. A finding that several collectors agree on has several.
 *
 * @param detail   what was seen, in words, such as "Flight Recorder saw SHA-1 here 12 times"
 * @param location where it was seen, which can differ from where the finding is
 */
public record Evidence(EvidenceLevel level, String detail, Location location) {

    private static final String PUBLIC_KEY = "public key SHA-256 ";

    /** Describes a key so that the same key found elsewhere can be recognised. */
    public static String withPublicKey(String detail, String fingerprint) {
        return fingerprint == null ? detail : detail + ", " + PUBLIC_KEY + fingerprint;
    }

    /** The fingerprint of the public key this evidence is about, or null. */
    public String publicKey() {
        int at = detail.indexOf(PUBLIC_KEY);
        return at < 0 ? null : detail.substring(at + PUBLIC_KEY.length());
    }
}
