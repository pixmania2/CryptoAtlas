package com.fernway.kit;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;

public final class KeyPairs {

    private KeyPairs() {
    }

    public static KeyPair signing() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance(Algorithms.RSA); // AK002
        generator.initialize(Algorithms.KEY_BITS);
        return generator.generateKeyPair();
    }

    public static KeyPair partner() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA"); // AK003
        generator.initialize(1024);
        return generator.generateKeyPair();
    }

    public static KeyPair exchange() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC"); // AK004
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    public static KeyPair modern() throws GeneralSecurityException {
        return KeyPairGenerator.getInstance("X25519").generateKeyPair(); // AK005
    }

    public static KeyPair postQuantum() throws GeneralSecurityException {
        return KeyPairGenerator.getInstance("ML-DSA-65").generateKeyPair(); // AK006
    }
}
