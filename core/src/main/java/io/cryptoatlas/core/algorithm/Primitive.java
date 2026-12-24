package io.cryptoatlas.core.algorithm;

/** What a cryptographic algorithm is for. Names follow the CycloneDX {@code primitive} values. */
public enum Primitive {
    BLOCK_CIPHER("block-cipher"),
    STREAM_CIPHER("stream-cipher"),
    AUTHENTICATED_ENCRYPTION("ae"),
    PUBLIC_KEY_ENCRYPTION("pke"),
    KEY_AGREEMENT("key-agree"),
    KEM("kem"),
    SIGNATURE("signature"),
    HASH("hash"),
    MAC("mac"),
    KDF("kdf"),
    DRBG("drbg"),
    OTHER("other"),
    UNKNOWN("unknown");

    private final String cycloneDx;

    Primitive(String cycloneDx) {
        this.cycloneDx = cycloneDx;
    }

    public String cycloneDx() {
        return cycloneDx;
    }
}
