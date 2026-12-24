package com.fernway.kit;

/** Shared algorithm names. None of these lines use cryptography by themselves. */
public final class Algorithms {

    public static final String DIGEST = "SHA-256";
    public static final String LEGACY_DIGEST = "MD5";
    public static final String RSA = "RSA";
    private static final String AES = "AES";
    public static final String CARD_CIPHER = AES + "/GCM/" + "NoPadding";
    public static final String FILE_CIPHER = AES + "/CBC/" + "PKCS5Padding";
    public static final int KEY_BITS = 2048;

    private Algorithms() {
    }
}
