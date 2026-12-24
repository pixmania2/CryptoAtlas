package org.larkfield;

import java.io.InputStream;
import java.io.IOException;
import java.security.DigestInputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.function.Function;
import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.spec.SecretKeySpec;

public class Archive {

    static class Holder<T> {
        private final T value;

        Holder(T value) {
            this.value = value;
        }

        T get() {
            return value;
        }
    }

    private static final Holder<String> CIPHER = new Holder<>("DES/CBC/PKCS5Padding");
    private String digestName;

    { digestName = "sha-512"; }

    InputStream checked(InputStream in) throws GeneralSecurityException {
        return new DigestInputStream(in, MessageDigest.getInstance(digestName.toUpperCase(Locale.ROOT))); // AK601
    }

    InputStream opened(InputStream in) throws GeneralSecurityException {
        return new CipherInputStream(in, Cipher.getInstance(CIPHER.get())); // AK602
    }

    SecretKeySpec key(byte[] raw) {
        String transformation = CIPHER.get();
        int slash = transformation.indexOf('/');
        return new SecretKeySpec(raw, transformation.substring(0, slash)); // AK603
    }

    private static <T> T using(String name, Function<String, T> action) {
        return action.apply(name);
    }

    MessageDigest viaFunction() {
        return using("MD5", name -> {
            try {
                return MessageDigest.getInstance(name); // AK604
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    MessageDigest pick(String... names) throws GeneralSecurityException {
        return MessageDigest.getInstance(names[0]); // AK605
    }

    void callers() throws GeneralSecurityException {
        pick("SHA-224", "SHA-1");
    }

    String readName() throws IOException {
        try (InputStream in = Archive.class.getResourceAsStream("/digest.txt")) {
            return new String(in.readAllBytes()).trim();
        }
    }

    MessageDigest fromResource() throws GeneralSecurityException, IOException {
        return MessageDigest.getInstance(readName()); // AK606
    }
}
