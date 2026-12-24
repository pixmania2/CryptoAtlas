package com.fernway.ledger;

import com.fernway.kit.CipherFactory;
import com.fernway.kit.CipherSpec;

import javax.crypto.Cipher;
import java.security.GeneralSecurityException;

public class MainframeExport {

    private static final String FAMILY = "DES";

    public Cipher records() throws GeneralSecurityException {
        return new CipherFactory(CipherSpec.MAINFRAME).create();
    }

    public Cipher trailer() throws GeneralSecurityException {
        String transformation = String.format("%s/%s/%s", FAMILY, "CBC", "PKCS5Padding");
        return Cipher.getInstance(transformation); // AK054
    }

    public Cipher stream() throws GeneralSecurityException {
        StringBuilder name = new StringBuilder("RC").append(4);
        return Cipher.getInstance(name.toString()); // AK055
    }
}
