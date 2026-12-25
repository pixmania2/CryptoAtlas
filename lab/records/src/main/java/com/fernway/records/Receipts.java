package com.fernway.records;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Numbers that prove that a receipt was not changed. */
public class Receipts {

    public String number(String receipt) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1"); // AK113
            return HexFormat.of().formatHex(digest.digest(receipt.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public boolean matches(String receipt, String number) {
        return number(receipt).equals(number);
    }
}
