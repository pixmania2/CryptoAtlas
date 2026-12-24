package com.fernway.kit;

/** Cipher choices, each with its transformation and key size. */
public enum CipherSpec {

    CARD("AES/GCM/NoPadding", 256),
    ARCHIVE("AES/CBC/PKCS5Padding", 128),
    MAINFRAME("DESede/ECB/PKCS5Padding", 168);

    private final String transformation;
    private final int bits;

    CipherSpec(String transformation, int bits) {
        this.transformation = transformation;
        this.bits = bits;
    }

    public String transformation() {
        return transformation;
    }

    public String keyAlgorithm() {
        return transformation.substring(0, transformation.indexOf('/'));
    }

    public int bits() {
        return bits;
    }
}
