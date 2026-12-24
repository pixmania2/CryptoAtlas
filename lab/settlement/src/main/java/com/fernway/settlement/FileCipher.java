package com.fernway.settlement;

import com.fernway.kit.Algorithms;

import javax.crypto.Cipher;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class FileCipher {

    private static final Map<String, String> FORMATS = new HashMap<>();

    static {
        FORMATS.put("v1", "Blowfish/CBC/PKCS5Padding");
        FORMATS.put("v2", Algorithms.FILE_CIPHER);
    }

    public Cipher forFormat(String format) throws GeneralSecurityException {
        return Cipher.getInstance(FORMATS.get(format)); // AK070
    }

    /** The first value is always overwritten, so only the second can reach the call. */
    public Cipher overwritten() throws GeneralSecurityException {
        String name = "DES/ECB/PKCS5Padding";
        name = "ChaCha20-Poly1305";
        return Cipher.getInstance(name); // AK071
    }

    public Cipher wrapKey(boolean modern) throws GeneralSecurityException {
        String name = "RSA/ECB/PKCS1Padding";
        if (modern) {
            name = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding";
        }
        return Cipher.getInstance(name); // AK072
    }

    public void probe() throws GeneralSecurityException {
        for (String candidate : List.of("AES/CTR/NoPadding", "AES/CCM/NoPadding")) {
            Cipher.getInstance(candidate); // AK073
        }
    }
}
