package com.fernway.kit;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Every service hashes through this helper, so its algorithm depends on who calls it. */
public final class Digests {

    private Digests() {
    }

    public static String hex(String algorithm, byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm); // AK001
            return HexFormat.of().formatHex(digest.digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String standard(byte[] data) {
        return hex(Algorithms.DIGEST, data);
    }

    public static String checksum(byte[] data) {
        return hex(Algorithms.LEGACY_DIGEST, data);
    }
}
