package com.quillstone;

import static java.security.KeyPairGenerator.getInstance;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.AlgorithmParameterSpec;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.NamedParameterSpec;
import java.security.spec.RSAKeyGenParameterSpec;
import java.util.Properties;

class Exchange {

    private static AlgorithmParameterSpec curve(String name) {
        return new ECGenParameterSpec(name);
    }

    KeyPair p384() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC"); // AK519
        generator.initialize(curve("secp384r1"));
        return generator.generateKeyPair();
    }

    KeyPair rsa() throws GeneralSecurityException {
        var generator = getInstance("RSA"); // AK520
        generator.initialize(new RSAKeyGenParameterSpec(3072, RSAKeyGenParameterSpec.F4));
        return generator.generateKeyPair();
    }

    KeyPair xdh() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("XDH"); // AK521
        generator.initialize(NamedParameterSpec.X448);
        return generator.generateKeyPair();
    }

    javax.crypto.KeyAgreement qualified() throws GeneralSecurityException {
        return javax.crypto.KeyAgreement.getInstance("X25519"); // AK522
    }

    javax.crypto.Cipher fromFile(Properties settings) throws GeneralSecurityException {
        return javax.crypto.Cipher.getInstance(settings.getProperty("export.cipher")); // AK523
    }

    Object reflective() throws Exception {
        return Class.forName("java.security.Signature").getMethod("getInstance", String.class)
                .invoke(null, "SHA1withRSA"); // AK524
    }

    Object service() {
        return java.security.Security.getProvider("SunJCE").getService("Cipher", "DESede"); // AK525
    }
}
