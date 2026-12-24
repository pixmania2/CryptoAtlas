package com.fernway.ledger;

import com.fernway.kit.Algorithms;
import com.fernway.kit.CipherFactory;
import com.fernway.kit.CipherSpec;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;

public class CardVault {

    private final CipherFactory cards = new CipherFactory(CipherSpec.CARD);

    public byte[] seal(SecretKey key, byte[] iv, byte[] pan) throws GeneralSecurityException {
        Cipher cipher = cards.create();
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        return cipher.doFinal(pan);
    }

    public Cipher direct() throws GeneralSecurityException {
        return Cipher.getInstance(Algorithms.CARD_CIPHER); // AK050
    }

    public SecretKey newKey() throws GeneralSecurityException {
        KeyGenerator generator = KeyGenerator.getInstance("AES"); // AK051
        generator.init(256);
        return generator.generateKey();
    }

    public SecretKey keyFor(byte[] raw) {
        return new SecretKeySpec(raw, 0, 32, "AES"); // AK052
    }

    public Cipher short_() throws GeneralSecurityException {
        return Cipher.getInstance("AES"); // AK053
    }
}
