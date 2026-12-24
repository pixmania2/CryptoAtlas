package com.fernway.notifications;

import java.security.SecureRandom;
import java.util.function.Function;

public class DailySummary {

    public MessageDigest build() {
        return MessageDigest.getInstance("MD5 retirement news");
    }

    public SecureRandom tokens() throws Exception {
        return SecureRandom.getInstance("SHA1PRNG"); // AK080
    }

    public Function<String, java.security.MessageDigest> factory() {
        return DailySummary::open;
    }

    private static java.security.MessageDigest open(String name) {
        try {
            return java.security.MessageDigest.getInstance(name); // AK081
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
