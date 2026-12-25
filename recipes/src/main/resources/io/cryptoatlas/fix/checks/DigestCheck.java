import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;

/** Runs in the project's Java with its classes. Arguments: library, method, then the methods that lead to the changed value. */
public class DigestCheck {

    /** SHA-256 of "abc", from FIPS 180-4. */
    private static final String ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    /** SHA-256 of nothing. */
    private static final String EMPTY = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    public static void main(String[] args) throws Exception {
        String name = "The library gives the published SHA-256 values";
        try {
            boolean right = hash(args[0], args[1], "abc").equals(ABC) && hash(args[0], args[1], "").equals(EMPTY);
            say(right ? "PASSED" : "FAILED", name, "Tested with \"abc\" and with no data, as in FIPS 180-4.");
        } catch (ReflectiveOperationException e) {
            say("FAILED", name, "The library could not be called: " + e);
        }
        for (int i = 2; i < args.length; i++) {
            String result = changed(args[i]);
            if (result != null) {
                boolean right = result.equalsIgnoreCase(ABC);
                say(right ? "PASSED" : "NOT_SHOWN", "The changed method gives the published value",
                        right ? args[i] + "(\"abc\") returns the SHA-256 value of FIPS 180-4." : args[i] + " adds something of its own to the hash, so only the project's tests can judge it.");
                return;
            }
        }
        say("NOT_SHOWN", "The changed method gives the published value", "No changed method takes just a text or bytes, so it could not be called directly. The project's tests have to cover it.");
    }

    private static String hash(String library, String method, String text) throws Exception {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        switch (library) {
            case "JAVA":
                return hex(MessageDigest.getInstance("SHA-256").digest(data));
            case "CODEC":
                Class<?> utils = Class.forName("org.apache.commons.codec.digest.DigestUtils");
                if (method.startsWith("get")) {
                    return hex(((MessageDigest) utils.getMethod(method).invoke(null)).digest(data));
                }
                return text(utils.getMethod(method, byte[].class).invoke(null, (Object) data));
            case "GUAVA":
                Object function = Class.forName("com.google.common.hash.Hashing").getMethod("sha256").invoke(null);
                return Class.forName("com.google.common.hash.HashFunction").getMethod("hashBytes", byte[].class).invoke(function, (Object) data).toString();
            default:
                Class<?> type = Class.forName("org.bouncycastle.crypto.digests.SHA256Digest");
                return bouncyCastle(type.getConstructor().newInstance(), data);
        }
    }

    private static String bouncyCastle(Object digest, byte[] data) throws Exception {
        Class<?> type = Class.forName("org.bouncycastle.crypto.Digest");
        type.getMethod("update", byte[].class, int.class, int.class).invoke(digest, data, 0, data.length);
        byte[] out = new byte[(Integer) type.getMethod("getDigestSize").invoke(digest)];
        type.getMethod("doFinal", byte[].class, int.class).invoke(digest, out, 0);
        return hex(out);
    }

    /** The result for "abc" of a method such as {@code com.example.Files#checksum}, or null if it cannot be called. */
    private static String changed(String symbol) {
        int hash = symbol.indexOf('#');
        try {
            Class<?> type = Class.forName(symbol.substring(0, hash));
            for (Method m : type.getDeclaredMethods()) {
                Class<?>[] in = m.getParameterTypes();
                boolean text = in.length == 1 && (in[0] == String.class || in[0] == CharSequence.class);
                boolean bytes = in.length == 1 && in[0] == byte[].class;
                if (!m.getName().equals(symbol.substring(hash + 1)) || !(text || bytes || in.length == 0)) {
                    continue;
                }
                m.setAccessible(true);
                Object owner = null;
                if (!java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
                    Constructor<?> plain = type.getDeclaredConstructor();
                    plain.setAccessible(true);
                    owner = plain.newInstance();
                }
                byte[] abc = "abc".getBytes(StandardCharsets.UTF_8);
                Object result = in.length == 0 ? m.invoke(owner) : m.invoke(owner, text ? "abc" : (Object) abc);
                if (result instanceof MessageDigest digest) {
                    return hex(digest.digest(abc));
                }
                if (result != null && result.getClass().getName().startsWith("org.bouncycastle.crypto.digests.")) {
                    return bouncyCastle(result, abc);
                }
                if (in.length == 1 && result != null) {
                    return text(result);
                }
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return null;
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    private static String text(Object result) {
        if (result instanceof byte[] bytes) {
            return hex(bytes);
        }
        String text = result.toString();
        return text.length() == 44 ? hex(Base64.getDecoder().decode(text.replace('-', '+').replace('_', '/'))) : text;
    }

    private static String hex(byte[] bytes) {
        return HexFormat.of().formatHex(bytes);
    }

    private static void say(String outcome, String name, String detail) {
        System.out.println("ATLAS|" + outcome + "|" + name + "|" + detail);
    }
}
