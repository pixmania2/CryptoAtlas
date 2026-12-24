package com.quillstone;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;
import java.util.function.Supplier;

class Fallbacks {

    private final String configured;

    Fallbacks(String configured) {
        this.configured = configured;
    }

    static Fallbacks standard() {
        return new Fallbacks("SHA-384");
    }

    MessageDigest preferred() throws GeneralSecurityException {
        try {
            return MessageDigest.getInstance("SHA3-512"); // AK501
        } catch (NoSuchAlgorithmException e) {
            return MessageDigest.getInstance("SHA-512"); // AK502
        }
    }

    MessageDigest optional() throws GeneralSecurityException {
        String name = Optional.ofNullable(configured).orElse("MD5");
        return MessageDigest.getInstance(name); // AK503
    }

    MessageDigest supplied() throws GeneralSecurityException {
        Supplier<String> name = () -> "SHA-1";
        return MessageDigest.getInstance(name.get()); // AK504
    }

    MessageDigest nested(int level) throws GeneralSecurityException {
        return MessageDigest.getInstance(level > 2 ? "SHA-512" : level > 1 ? "SHA-256" : "MD5"); // AK505
    }

    MessageDigest oldSwitch(int level) throws GeneralSecurityException {
        String name;
        switch (level) {
            case 1:
                name = "MD5";
                break;
            case 2:
                name = "SHA-1";
                break;
            default:
                name = "SHA-256";
        }
        return MessageDigest.getInstance(name); // AK506
    }
}
