package com.fernway.identity;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;

public class Passwords {

    private final PasswordEncoder encoder = new BCryptPasswordEncoder(12); // AK036

    public String encode(String password) {
        return encoder.encode(password);
    }

    public byte[] legacy(char[] password, byte[] salt) throws GeneralSecurityException {
        SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1"); // AK037
        return factory.generateSecret(new PBEKeySpec(password, salt, 1000, 160)).getEncoded();
    }
}
