package com.fernway.settlement;

import com.fernway.kit.Digests;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

public class BatchDigest {

    private final String algorithm;

    public BatchDigest(String algorithm) {
        this.algorithm = algorithm;
    }

    static BatchDigest nightly() {
        return new BatchDigest("SHA-384");
    }

    static BatchDigest fromHost() {
        return new BatchDigest(System.getenv("BATCH_DIGEST"));
    }

    /** Partly known: one caller names the algorithm, the other reads it from the environment. */
    public MessageDigest open() throws GeneralSecurityException {
        return MessageDigest.getInstance(algorithm); // AK074
    }

    /** Cannot be known from source; this is what runtime evidence is for. */
    public MessageDigest hidden() throws GeneralSecurityException {
        String name = new String(Base64.getDecoder().decode("U0hBLTE="));
        return MessageDigest.getInstance(name); // AK075
    }

    public String footer(byte[] data) {
        return Digests.checksum(data);
    }

    public MessageDigest tunable() throws GeneralSecurityException {
        return MessageDigest.getInstance(System.getProperty("fernway.digest", "SHA-256")); // AK076
    }
}
