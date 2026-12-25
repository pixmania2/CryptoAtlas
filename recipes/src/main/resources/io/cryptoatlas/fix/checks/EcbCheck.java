import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.util.Arrays;
import java.util.HexFormat;

/** Runs in the project's Java with its classes. Arguments: the class that the recipe added, and the old transformation. */
public class EcbCheck {

    private static final HexFormat HEX = HexFormat.of();

    public static void main(String[] args) throws Exception {
        Class<?> type = Class.forName(args[0]);
        Method encrypt = type.getDeclaredMethod("encrypt", Key.class, byte[].class);
        Method decrypt = type.getDeclaredMethod("decrypt", Key.class, byte[].class);
        encrypt.setAccessible(true);
        decrypt.setAccessible(true);

        // Test case 4 without additional data is test case 3 of the GCM specification that NIST published.
        Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding");
        gcm.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(HEX.parseHex("feffe9928665731c6d6a8f9467308308"), "AES"), new GCMParameterSpec(128, HEX.parseHex("cafebabefacedbaddecaf888")));
        byte[] vector = gcm.doFinal(HEX.parseHex("d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a721c3c0c95956809532fcf0e2449a6b525b16aedf5aa0de657ba637b391aafd255"));
        say(HEX.formatHex(vector).equals("42831ec2217774244b7221b784d0d49ce3aa212f2c02a4e035c17e2329aca12e21d514b25466931c7d8f6a5aac84aa051ba30b396a0aac973d58e091473f59854d5c2af327cd64a62cf35abd2ba6fab4"),
                "AES-GCM gives the published value", "Test case 3 of the GCM specification.");

        SecretKey key = new SecretKeySpec(HEX.parseHex("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"), "AES");
        byte[] data = "The same sixteen The same sixteen".getBytes(StandardCharsets.UTF_8);
        byte[] first = (byte[]) encrypt.invoke(null, key, data);
        byte[] second = (byte[]) encrypt.invoke(null, key, data);
        say(Arrays.equals(data, (byte[]) decrypt.invoke(null, key, first)), "New data can be read again", "Encrypted and decrypted with the added class.");
        say(!Arrays.equals(first, second), "The same text no longer looks the same", "Encrypting it twice gave two different results.");

        Cipher old = Cipher.getInstance(args[1]);
        old.init(Cipher.ENCRYPT_MODE, key);
        boolean read = true;
        for (int size : new int[] {0, 1, 15, 16, 33, 5000}) {
            byte[] stored = old.doFinal(new byte[size]);
            read &= Arrays.equals(new byte[size], (byte[]) decrypt.invoke(null, key, stored));
        }
        say(read, "Data encrypted before the change can still be read", "Tested with " + args[1] + " and six sizes from 0 to 5,000 bytes.");

        boolean noticed = false;
        first[first.length - 1] ^= 1;
        try {
            decrypt.invoke(null, key, first);
        } catch (InvocationTargetException e) {
            noticed = e.getCause() instanceof AEADBadTagException;
        }
        say(noticed, "Changed data is refused", "One bit was changed.");
    }

    private static void say(boolean right, String name, String detail) {
        System.out.println("ATLAS|" + (right ? "PASSED" : "FAILED") + "|" + name + "|" + detail);
    }
}
