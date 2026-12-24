package com.fernway.gateway;

import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.Signature;

public class PartnerSignature {

    enum Region { EU, US, LEGACY }

    public byte[] sign(Region region, PrivateKey key, byte[] payload) throws GeneralSecurityException {
        String algorithm = switch (region) {
            case EU -> "SHA256withECDSA";
            case US -> "SHA256withRSA";
            case LEGACY -> {
                System.getLogger("partner").log(System.Logger.Level.WARNING, "old partner");
                yield "SHA1withRSA";
            }
        };
        Signature signature = Signature.getInstance(algorithm); // AK020
        signature.initSign(key);
        signature.update(payload);
        return signature.sign();
    }

    public Signature pss() throws GeneralSecurityException {
        return Signature.getInstance("RSASSA-PSS"); // AK021
    }

    public Signature edwards() throws GeneralSecurityException {
        return Signature.getInstance("Ed25519"); // AK022
    }
}
