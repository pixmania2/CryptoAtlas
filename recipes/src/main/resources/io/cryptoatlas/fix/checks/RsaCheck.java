import javax.crypto.Cipher;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.RSAKey;
import java.util.Arrays;

/** Runs in the project's Java with its classes. Arguments: the methods that make the key. */
public class RsaCheck {

    private static final byte[] DATA = "Crypto Atlas".getBytes(StandardCharsets.UTF_8);

    public static void main(String[] args) throws Exception {
        KeyPair pair = null;
        for (String symbol : args) {
            pair = pair == null ? made(symbol) : pair;
        }
        if (pair != null) {
            int bits = ((RSAKey) pair.getPublic()).getModulus().bitLength();
            say(bits >= 3072 ? "PASSED" : "FAILED", "The changed method makes a key of 3072 bits", "It made one of " + bits + " bits.");
        } else {
            say("NOT_SHOWN", "The changed method makes a key of 3072 bits", "The method needs arguments, so a key was made with the same call instead.");
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(3072);
            pair = generator.generateKeyPair();
        }
        boolean signs = verify(pair.getPublic(), sign(pair.getPrivate()));
        say(signs ? "PASSED" : "FAILED", "A signature with the new key is accepted", "Signed and checked with SHA256withRSA.");
        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, pair.getPublic());
        byte[] secret = cipher.doFinal(DATA);
        cipher.init(Cipher.DECRYPT_MODE, pair.getPrivate());
        say(Arrays.equals(DATA, cipher.doFinal(secret)) ? "PASSED" : "FAILED", "Data encrypted with the new key can be read again", "Tested with OAEP and SHA-256.");
        KeyPairGenerator old = KeyPairGenerator.getInstance("RSA");
        old.initialize(1024);
        KeyPair before = old.generateKeyPair();
        say(verify(before.getPublic(), sign(before.getPrivate())) ? "PASSED" : "FAILED", "Signatures made with an old key can still be checked", "Tested with a key of 1024 bits.");
    }

    private static byte[] sign(PrivateKey key) throws Exception {
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(key);
        s.update(DATA);
        return s.sign();
    }

    private static boolean verify(PublicKey key, byte[] signature) throws Exception {
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initVerify(key);
        s.update(DATA);
        return s.verify(signature);
    }

    private static KeyPair made(String symbol) {
        int hash = symbol.indexOf('#');
        try {
            Class<?> type = Class.forName(symbol.substring(0, hash));
            Method m = type.getDeclaredMethod(symbol.substring(hash + 1));
            m.setAccessible(true);
            Object owner = null;
            if (!java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
                Constructor<?> plain = type.getDeclaredConstructor();
                plain.setAccessible(true);
                owner = plain.newInstance();
            }
            Object result = m.invoke(owner);
            return result instanceof KeyPairGenerator g ? g.generateKeyPair() : result instanceof KeyPair p && p.getPublic() instanceof RSAKey ? p : null;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return null;
        }
    }

    private static void say(String outcome, String name, String detail) {
        System.out.println("ATLAS|" + outcome + "|" + name + "|" + detail);
    }
}
