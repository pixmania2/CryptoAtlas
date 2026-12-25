package com.fernway.records;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;

/** Keeps account numbers encrypted in the database. ECB shows which of them are equal. */
public class RecordVault {

    private final SecretKey key;

    public RecordVault(SecretKey key) {
        this.key = key;
    }

    public String seal(String account) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding"); // AK110
        cipher.init(Cipher.ENCRYPT_MODE, key);
        return Base64.getEncoder().encodeToString(cipher.doFinal(account.getBytes(StandardCharsets.UTF_8)));
    }

    public String open(String stored) throws GeneralSecurityException {
        byte[] data = Base64.getDecoder().decode(stored);
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding"); // AK111
        cipher.init(Cipher.DECRYPT_MODE, key);
        return new String(cipher.doFinal(data), StandardCharsets.UTF_8);
    }
}
