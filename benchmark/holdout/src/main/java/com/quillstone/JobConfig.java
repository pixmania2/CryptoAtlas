package com.quillstone;

import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import javax.crypto.Cipher;

record JobConfig(String cipher, String keyType, int keyBits) {

    static final class Builder {
        private String cipher = "AES/GCM/NoPadding";
        private String keyType;
        private int keyBits;

        Builder cipher(String value) {
            this.cipher = value;
            return this;
        }

        Builder key(String type, int bits) {
            this.keyType = type;
            this.keyBits = bits;
            return this;
        }

        JobConfig build() {
            return new JobConfig(cipher, keyType, keyBits);
        }
    }

    static JobConfig payroll() {
        return new Builder().cipher("DESede/CBC/PKCS5Padding").key("RSA", 4096).build();
    }

    static class Runner {
        Cipher open(JobConfig config) throws GeneralSecurityException {
            return Cipher.getInstance(config.cipher()); // AK507
        }

        KeyPairGenerator keys(JobConfig config) throws GeneralSecurityException {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(config.keyType()); // AK508
            generator.initialize(config.keyBits());
            return generator;
        }

        void run() throws GeneralSecurityException {
            open(payroll());
            keys(payroll());
        }
    }
}
