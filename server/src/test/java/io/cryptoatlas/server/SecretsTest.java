package io.cryptoatlas.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretsTest {

    @Test
    void passwordsAndKeysAreTakenOutAndPutBack() {
        String code = """
                String password = "hunter2!";
                private static final String API_KEY = "live_abc";
                config = {"client_secret": 'p\\'wned', "name": "shop"}
                props.put("db.password", "s3cret");
                byte[] k = decode("q83vEjRWeJCrze8SNFZ4kKvN7xI0VniQ");
                const pem = `-----BEGIN PRIVATE KEY-----
                MIIEvQIBADANBg
                -----END PRIVATE KEY-----`;
                const again = "hunter2!", passwordAgain = "hunter2!";
                """;
        Secrets secrets = new Secrets();
        String shown = secrets.hide(code);
        for (String s : new String[]{"live_abc", "wned", "s3cret", "q83vEj", "MIIEvQ", "password = \"hunter2!"}) {
            assertFalse(shown.contains(s), s + " in " + shown);
        }
        assertTrue(shown.contains("\"name\": \"shop\""));
        assertEquals(6, secrets.count());
        assertEquals(code, secrets.restore(shown));
    }

    @Test
    void namesOfAlgorithmsStay() {
        String code = """
                Cipher.getInstance("RSA/ECB/PKCS1Padding");
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
                String suite = "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384";
                String header = "x-content-type-options-for-files";
                """;
        assertEquals(code, new Secrets().hide(code));
    }
}
