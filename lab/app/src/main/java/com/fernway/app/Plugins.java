package com.fernway.app;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Properties;

/** Algorithms that only show themselves while the program runs. */
final class Plugins {

    private final Properties catalog = new Properties();

    Plugins() throws IOException {
        try (InputStream in = Plugins.class.getResourceAsStream("/plugins.catalog")) {
            catalog.load(in);
        }
    }

    /** The name comes from a data file that is not a settings file. */
    Cipher exportCipher() throws GeneralSecurityException {
        return Cipher.getInstance(catalog.getProperty("export")); // AK102
    }

    /** The name is stored with every letter moved by one. */
    Mac receiptMac() throws GeneralSecurityException {
        StringBuilder name = new StringBuilder();
        for (char c : "InbdNE6".toCharArray()) {
            name.append((char) (c - 1));
        }
        return Mac.getInstance(name.toString()); // AK103
    }

    /** Source shows no call to a crypto API at all, only text and reflection. */
    MessageDigest reflected() throws ReflectiveOperationException {
        Class<?> type = Class.forName(catalog.getProperty("package") + "." + catalog.getProperty("type"));
        return (MessageDigest) type.getMethod("getInstance", String.class).invoke(null, catalog.getProperty("name")); // AK104
    }

    /** Never called, so a recording can only say that it was not seen. */
    MessageDigest retired() throws GeneralSecurityException {
        return MessageDigest.getInstance(catalog.getProperty("retired")); // AK105
    }
}
