package com.fernway.identity;

import javax.crypto.KeyAgreement;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;

public class KeyExchange {

    private static final String PROVIDER = "SunEC";

    public KeyAgreement start() throws GeneralSecurityException {
        return KeyAgreement.getInstance("ECDH", PROVIDER); // AK038
    }

    public KeyAgreement older() throws GeneralSecurityException {
        return KeyAgreement.getInstance("DiffieHellman"); // AK039
    }

    public PublicKey read(byte[] der, boolean curve) throws GeneralSecurityException {
        return KeyFactory.getInstance(curve ? "EC" : "RSA").generatePublic(new X509EncodedKeySpec(der)); // AK040
    }
}
