package io.cryptoatlas.fix;

import io.cryptoatlas.fix.FixReport.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static io.cryptoatlas.fix.TestProject.added;
import static io.cryptoatlas.fix.TestProject.removed;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What each recipe changes, and which places it leaves to a person. Nothing is built here. */
class RecipesTest {

    @TempDir
    Path folder;

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            java-digest          | MD5         | Digests.java            | public static final String LEGACY_DIGEST = "SHA-256";
            java-digest          | SHA-1       | Receipts.java           | MessageDigest digest = MessageDigest.getInstance("SHA-256"); // AK113
            codec-digest         | MD5         | RequestFingerprint.java | return DigestUtils.sha256Hex(url); // AK023
            guava-digest         | SHA-1       | RequestFingerprint.java | return Hashing.sha256().hashString(merchant, StandardCharsets.UTF_8).toString(); // AK024
            rsa-key-size         | RSA-1024    | KeyPairs.java           | generator.initialize(3072);
            script-key-size      | RSA-1024    | make-keys.sh            | openssl genrsa -out backup.key 3072
            tls-context          | TLS-1.2     | gateway/TlsClient.java  | return SSLContext.getInstance("TLS"); // AK010
            tls-protocols        | TLS-1.1     | gateway/TlsClient.java  | private static final String[] OLD_PROTOCOLS = {"TLSv1.2", "TLSv1.3"};
            tls-protocols        | TLS-1.2     | HttpsEndpoint.java      | ssl.setProtocols(new String[] {"TLSv1.3", "TLSv1.2"}); // AK101
            tls-settings         | TLS-1.2     | kafka.properties        | ssl.enabled.protocols=TLSv1.3,TLSv1.2
            tls-hybrid-groups    | ECDH-X25519 | PartnerPort.java        | parameters.setNamedGroups(new String[] {"X25519MLKEM768", "x25519", "secp256r1"}); // AK112
            nginx-protocols      | TLS-1.0     | nginx.conf              | ssl_protocols TLSv1.2 TLSv1.3;
            nginx-ciphers        | 3DES-CBC    | nginx.conf              | ssl_ciphers ECDHE-RSA-AES128-GCM-SHA256;
            nginx-hybrid         | ECDH-P-256  | nginx.conf              | ssl_ecdh_curve X25519MLKEM768:X25519:prime256v1;
            """)
    void changesOneLineOfTheLab(String recipe, String algorithm, String file, String line) throws Exception {
        FixReport report = TestProject.lab(folder).preview(algorithm, file);
        assertEquals(recipe, report.recipe());
        assertEquals(List.of(line), added(report));
        assertEquals(1, removed(report).size());
        assertEquals(Result.INCOMPLETE, report.result(), "a preview proves nothing");
    }

    @Test
    void everyRecipeHasANameAndATitleOfItsOwn() {
        assertEquals(15, Recipes.ALL.stream().map(Recipe::id).distinct().count());
        assertEquals(15, Recipes.ALL.stream().map(Recipe::title).distinct().count());
    }

    @Test
    void replacesABouncyCastleHashWithItsImport() throws Exception {
        FixReport report = TestProject.lab(folder).preview("SHA-1", "LedgerHash.java");
        assertEquals(List.of("public SHA256Digest old() {", "return new SHA256Digest(); // AK056"), added(report));
        assertTrue(removed(report).contains("import org.bouncycastle.crypto.digests.SHA1Digest;"));
    }

    @Test
    void movesAesEcbToGcmOnBothSidesAndKeepsTheRestOfTheCode() throws Exception {
        FixReport report = TestProject.lab(folder).preview("AES-ECB", "RecordVault.java");
        String text = report.files().get("records/src/main/java/com/fernway/records/RecordVault.java").replace("\r\n", "\n"); // as Git checks out on Windows
        assertTrue(text.contains("return Base64.getEncoder().encodeToString(AuthenticatedAes.encrypt(key, account.getBytes(StandardCharsets.UTF_8)));"), text);
        assertTrue(text.contains("""
                        byte[] data = Base64.getDecoder().decode(stored);
                        return new String(AuthenticatedAes.decrypt(key, data), StandardCharsets.UTF_8);
                """), text);
        assertFalse(text.contains("import javax.crypto.Cipher;"));
        assertTrue(report.files().get("records/src/main/java/com/fernway/records/AuthenticatedAes.java").startsWith("package com.fernway.records;"));
        assertEquals(2, report.files().size());
    }

    @Test
    void changesEveryWeakLineOfAnSshServerTogether() throws Exception {
        assertEquals(List.of("KexAlgorithms mlkem768x25519-sha256,curve25519-sha256,diffie-hellman-group14-sha256",
                "Ciphers aes256-gcm@openssh.com,aes256-ctr", "MACs hmac-sha2-256,hmac-sha2-256-etm@openssh.com",
                "HostKeyAlgorithms ssh-ed25519,rsa-sha2-512,rsa-sha2-256"), added(TestProject.lab(folder).preview("HMAC-MD5", "sshd_config")));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            String md5(byte[] d) throws Exception { return "" + java.security.MessageDigest.getInstance("MD5").digest(d); }           | has the name of the old hash
            byte[] of(byte[] d, String signature) throws Exception { return java.security.MessageDigest.getInstance("MD5").digest(d); } | part of a signature
            byte[] of(String password) throws Exception { return java.security.MessageDigest.getInstance("MD5").digest(password.getBytes()); } | stored or sent password
            Object of(byte[] d) throws Exception { return new javax.crypto.spec.SecretKeySpec(java.security.MessageDigest.getInstance("MD5").digest(d), "HmacSHA256"); } | part of a key
            static final String MD5 = "MD5"; byte[] of(byte[] d) throws Exception { return java.security.MessageDigest.getInstance(MD5).digest(d); } | has the name of the old hash
            // Content-MD5${} byte[] of(byte[] d) throws Exception { return java.security.MessageDigest.getInstance("MD5").digest(d); }   | fixed by a standard
            """)
    void leavesAHashAloneThatOthersDependOn(String code, String reason) throws Exception {
        FixReport report = new TestProject(folder).java("A", "class A {\n" + code.replace("${}", "\n").replace("; byte[]", ";\n byte[]") + "\n}\n").preview("MD5", "A.java");
        assertEquals(Result.PLAN, report.result());
        assertNull(report.recipe());
        assertTrue(report.plan().why().contains(reason), report.plan().why());
        assertTrue(report.files().isEmpty());
        assertFalse(report.plan().steps().isEmpty());
    }

    @Test
    void wordsThatOnlyLookLikeASignatureDoNotCount() throws Exception {
        FixReport report = new TestProject(folder).java("A", """
                class A {
                    byte[] shadow(byte[] design, int assigned) throws Exception { return java.security.MessageDigest.getInstance("SHA").digest(design); }
                }
                """).preview("SHA-1", "A.java");
        assertEquals("java-digest", report.recipe());
    }

    @Test
    void leavesAConstantAloneThatAnotherKindOfCallUses() throws Exception {
        FixReport report = new TestProject(folder).java("A", """
                class A {
                    static final String NAME = "SHA-1";
                    byte[] of(byte[] d) throws Exception { return java.security.MessageDigest.getInstance(NAME).digest(d); }
                    Object spec() { return new java.security.spec.MGF1ParameterSpec(NAME); }
                    Object key(byte[] b) { return new javax.crypto.spec.SecretKeySpec(b, NAME); }
                }
                """).preview("SHA-1", "A.java");
        assertEquals(Result.PLAN, report.result());
        assertTrue(report.plan().why().contains("is also used by"), report.plan().why());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            c.init(Cipher.ENCRYPT_MODE, k); c.update(d); return c.doFinal(d);  | not used in the simple way
            c.init(Cipher.ENCRYPT_MODE, k); return c.doFinal();                | not used in the simple way
            c.init(Cipher.ENCRYPT_MODE, k); return c.doFinal(d);               | Only one side was found
            """)
    void leavesAnUnusualCipherAlone(String use, String reason) throws Exception {
        FixReport report = new TestProject(folder).java("A", """
                import javax.crypto.Cipher;
                class A {
                    byte[] go(java.security.Key k, byte[] d) throws Exception {
                        Cipher c = Cipher.getInstance("AES");
                        %s
                    }
                }
                """.formatted(use)).preview("AES-ECB", "A.java");
        assertEquals(Result.PLAN, report.result());
        assertTrue(report.plan().why().contains(reason), report.plan().why());
    }

    @Test
    void keepsWindowsLineBreaksTabsAndComments() throws Exception {
        String text = "package p;\r\n\r\nclass A\r\n{\r\n\t/* a\tnote */ byte[]  of( byte[] d ) throws Exception { // why\r\n"
                + "\t\treturn java.security.MessageDigest\r\n\t\t\t.getInstance( \"MD5\" /* old */ ).digest( d );\r\n\t}\r\n}\r\n";
        FixReport report = new TestProject(folder).with("src/main/java/p/A.java", text).preview("MD5", "A.java");
        assertEquals(text.replace("MD5", "SHA-256"), report.files().get("src/main/java/p/A.java"));
    }

    @Test
    void changesTheDefaultOfASettingButNothingElseOnTheLine() throws Exception {
        FixReport report = TestProject.lab(folder).preview("SHA-1", "DocumentSigner.java");
        assertEquals(Result.PLAN, report.result(), "a signer decides together with whoever checks");
        Files.createDirectories(folder.resolve("x"));
        TestProject other = new TestProject(folder.resolve("x")).java("A", """
                import org.springframework.beans.factory.annotation.Value;
                class A {
                    @Value("${archive.digest:SHA-1}")
                    private String name;
                    byte[] of(byte[] d) throws Exception { return java.security.MessageDigest.getInstance(name).digest(d); }
                }
                """);
        assertEquals(List.of("@Value(\"${archive.digest:SHA-256}\")"), added(other.preview("SHA-1", "A.java")));
    }

    @Test
    void readsTheSettingsThatHoldInOneNginxServer() {
        String text = """
                http { ssl_ciphers HIGH; ssl_protocols TLSv1.2;
                  server { # not this } one
                    ssl_protocols TLSv1; }
                  server {
                    location / { return 200; }
                    ssl_ecdh_curve X25519;
                    ssl_protocols TLSv1.3;
                  }
                }
                """;
        assertEquals("ssl_ciphers HIGH;\nssl_protocols TLSv1.3;\nssl_ecdh_curve X25519;\n", NginxRecipe.settings(text, text.indexOf("ssl_ecdh_curve")));
    }

    @Test
    void neverWritesOutsideTheProject() throws IOException {
        Path project = Files.createDirectories(folder.resolve("project"));
        Path outside = Files.createDirectories(folder.resolve("outside"));
        Workspace w = new Workspace(project, List.of());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> w.write("../outside/a", "x"));
        try {
            Files.createSymbolicLink(project.resolve("link"), outside);
        } catch (IOException e) {
            return; // Windows lets only some accounts make links
        }
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> w.write("link/a", "x"));
        assertFalse(Files.exists(outside.resolve("a")));
    }
}
