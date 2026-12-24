package com.fernway.gateway;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Map;

public class WebhookSigner {

    private static final Map<String, String> BY_PARTNER = Map.of(
            "northbank", "HmacSHA256",
            "oldmart", "HmacSHA1");

    public byte[] sign(String partner, byte[] secret, String body) throws GeneralSecurityException {
        String algorithm = BY_PARTNER.get(partner);
        Mac mac = Mac.getInstance(algorithm); // AK016
        mac.init(new SecretKeySpec(secret, algorithm)); // AK017
        return mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
    }

    public byte[] northbank(byte[] secret, byte[] body) throws GeneralSecurityException {
        Mac mac = Mac.getInstance(BY_PARTNER.get("northbank")); // AK018
        mac.init(new SecretKeySpec(secret, "HmacSHA256")); // AK019
        return mac.doFinal(body);
    }
}
