package io.cryptoatlas.collector.config;

import io.cryptoatlas.core.model.Component.Facts;
import io.cryptoatlas.collector.Estate;
import io.cryptoatlas.collector.ProjectScan;
import io.cryptoatlas.collector.TestFiles;
import io.cryptoatlas.core.export.CbomWriter;
import io.cryptoatlas.core.export.ReportWriter;
import io.cryptoatlas.core.export.SarifWriter;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.ScanResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Accuracy is measured by the benchmark module. These tests cover the promises around it. */
class ConfigCollectorTest {

    private static final Path LAB = Path.of("..", "lab").toAbsolutePath().normalize();

    @TempDir
    Path folder;

    @Test
    void reportsHoldNoPasswordOrPrivateKey() throws Exception {
        ScanResult result = new ProjectScan(new ProjectScan.Options(List.of(), Path.of("missing"), false, List.of(), false), m -> { })
                .run(LAB, "test");
        assertTrue(result.findings().stream().anyMatch(f -> f.location().path().endsWith("fernway.p12")), "the locked store was opened");

        String keyBody = Files.readAllLines(LAB.resolve("deploy/keys/server.key")).get(1);
        for (String report : List.of(ReportWriter.write(result), CbomWriter.write(result), SarifWriter.write(result))) {
            assertFalse(report.contains("fernway-lab"), "a key store password");
            assertFalse(report.contains(keyBody), "a private key");
        }
    }

    @Test
    void leavesOutWhatAtlasYamlExcludes() throws Exception {
        Files.createDirectories(folder.resolve("docs/deep"));
        Files.writeString(folder.resolve("a.properties"), "app.digest=MD5");
        Files.writeString(folder.resolve("docs/deep/b.properties"), "app.digest=SHA-1");
        Files.writeString(folder.resolve("c.sample.properties"), "app.digest=SHA-512");
        Files.writeString(folder.resolve("atlas.yaml"), "exclude: [docs/, '*.sample.*']");

        assertEquals(List.of("MD5"), names());
    }

    @Test
    void readsWhatTheOwnerSaysAboutAPart() throws Exception {
        Path file = folder.resolve("atlas.yaml");
        Files.writeString(file, "facts: {pay: {criticality: 0.9, secret-years: 15}}");
        assertEquals(new Facts(null, 0.9, 15.0, null), Estate.read(folder).facts().get("pay"));
        for (String wrong : List.of("criticality: 9", "criticality: high", "criticalty: 0.5", "trust-years: -1")) {
            Files.writeString(file, "facts: {pay: {" + wrong + "}}");
            assertThrows(IOException.class, () -> Estate.read(folder), wrong);
        }
    }

    @Test
    void messagesForPeopleAreNotSettings() throws Exception {
        Files.writeString(folder.resolve("Messages.properties"), """
                noProtocol=No SSL protocols requested
                sslProtocol=SSL Protocol
                error.protocol=SSL is not supported with AJP
                server.ssl.enabled-protocols=TLSv1.2, TLSv1.3
                """);
        assertEquals(List.of("TLS-1.2", "TLS-1.3"), names());
    }

    @Test
    void tellsTestKeysFromDeliveredOnes() {
        for (String path : List.of("test/org/a/localhost.jks", "tests/key.pem", "api/src/test/resources/a.pem", "src/it/a.yml", "java/a/TestSsl.java")) {
            assertTrue(TestFiles.contains(path), path);
        }
        for (String path : List.of("deploy/test/app.yml", "src/main/java/org/test/Hash.java", "latest/a.pem", "src/main/java/a/Contest.java")) {
            assertFalse(TestFiles.contains(path), path);
        }
    }

    @Test
    void aKeyInsideYamlCountsOnce() throws Exception {
        String key = Files.readString(LAB.resolve("deploy/keys/server.key"));
        Files.writeString(folder.resolve("a.yml"), "tls:\n  key: |\n" + key.indent(4));
        assertEquals(1, names().size());
    }

    @Test
    void readsHowAnEncryptedKeyIsProtected() {
        // Written by OpenSSL for throwaway keys: "pkcs8 -topk8 -v2 aes-256-cbc" and "-v1 PBE-SHA1-3DES".
        Map<String, String> keys = Map.of("AES-256-CBC", "MIGbMFcGCSqGSIb3DQEFDTBKMCkGCSqGSIb3DQEFDDAcBAiKqZYTP3A5BAICCAAwDAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoE"
                + "EO1QFew0cs91ehxPc3udLa0EQEUKJc5/VdjmFwGoiBkK4a9GIy7oedxM5yHcEeYHz6bC6d+jahSAzIWr9x3MNbtOj7VnE6ggrS3N"
                + "xqRaWIqzUug=",
                "PBES1-SHA-1", "MFgwHAYKKoZIhvcNAQwBAzAOBAgPIFvVqI2+cAICCAAEOKQCFhQpgcz+bnblistl6WAbYpKPfo5K7vSosgWJ1kSK2ip3GCXplkyT"
                + "38ehSjtriocAJnlrBU92");
        keys.forEach((expected, body) -> assertEquals(expected, KeyFiles.pem("-----BEGIN ENCRYPTED PRIVATE KEY-----\n" + body
                + "\n-----END ENCRYPTED PRIVATE KEY-----\n").entries().getLast().algorithm().displayName()));
    }

    @Test
    void damagedFilesNeverStopAScan() throws Exception {
        Random random = new Random(7);
        List<Path> samples = List.of(LAB.resolve("deploy/keys/server.pem"), LAB.resolve("deploy/keys/partner-ec.pem"),
                LAB.resolve("deploy/keys/partners.jks"), LAB.resolve("app/src/main/resources/fernway.p12"), LAB.resolve("deploy/k8s/pay.yaml"),
                LAB.resolve("deploy/nginx/nginx.conf"));
        for (int i = 0; i < 120; i++) {
            Path sample = samples.get(i % samples.size());
            byte[] bytes = Files.readAllBytes(sample);
            for (int k = 0; k < 1 + i % 9; k++) {
                bytes[random.nextInt(bytes.length)] = (byte) random.nextInt(256);
            }
            Files.write(folder.resolve(i + "-" + sample.getFileName()), java.util.Arrays.copyOf(bytes, i % 5 == 0 ? bytes.length / 2 : bytes.length));
        }
        assertDoesNotThrow(() -> new ConfigCollector().scan(folder));
    }

    @Test
    void matchesAPrivateKeyWithItsPublicKey() throws Exception {
        for (String[] kind : new String[][]{{"RSA", "1024"}, {"RSA", "4096"}, {"EC", "256"}, {"EC", "521"}}) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(kind[0]);
            generator.initialize(Integer.parseInt(kind[1]));
            KeyPair pair = generator.generateKeyPair();
            byte[] secret = pair.getPrivate().getEncoded();
            String text = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder().encodeToString(secret) + "\n-----END PRIVATE KEY-----\n";
            String expected = KeyFiles.fingerprint(pair.getPublic().getEncoded());

            // Java leaves the public point out of EC keys, so then there is nothing to match.
            assertEquals(kind[0].equals("RSA") ? expected : null, KeyFiles.pem(text).entries().getFirst().fingerprint());
        }
        ScanResult lab = new ProjectScan(new ProjectScan.Options(List.of(), Path.of("missing"), false, List.of(), false), m -> { }).run(LAB, "test");
        assertEquals(1, lab.findings().stream().filter(f -> f.location().path().startsWith("deploy/keys/server.")).map(Finding::publicKey).distinct().count());
        assertNotNull(lab.findings().stream().filter(f -> f.location().path().endsWith("partner-ec.pem")).findFirst().orElseThrow().publicKey());
    }

    @Test
    void readsTheKeyInsideAnSshCertificate() throws Exception {
        assertEquals(List.of("EC-P-384"), sshKey("ecdsa-sha2-nistp384-cert-v01@openssh.com", "a random value", "nistp384", "the point"));
        assertEquals(List.of("RSA-1024"), sshKey("ssh-rsa-cert-v01@openssh.com", "a random value", "exponent", "\0" + "\u00ff".repeat(128)));
        assertEquals(List.of("DSA-1024"), sshKey("ssh-dss-cert-v01@openssh.com", "a random value", "\0" + "\u00ff".repeat(128)));
        assertEquals(List.of("EdDSA-Ed448"), sshKey("ssh-ed448", "the point"));
        assertEquals(List.of(), sshKey("ssh-something-new", "the point"));
    }

    private List<String> sshKey(String... fields) throws Exception {
        java.io.ByteArrayOutputStream blob = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream out = new java.io.DataOutputStream(blob);
        for (String field : fields) {
            out.writeInt(field.length());
            out.writeBytes(field);
        }
        Files.writeString(folder.resolve("host-cert.pub"), fields[0] + " " + java.util.Base64.getEncoder().encodeToString(blob.toByteArray()) + " host");
        return names();
    }

    @Test
    void wordsThatOnlyLookLikeAlgorithmsAreIgnored() throws Exception {
        Files.writeString(folder.resolve("application.yml"), """
                routing: {algorithm: round-robin}
                compression.algorithm: zstd
                description: hashed with MD5
                jdk.tls.disabledAlgorithms: RC4, DES
                metadata: {labels: {hash: sha256}}
                image: app@sha256:9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08
                """);

        assertEquals(List.of(), names());
    }

    private List<String> names() throws Exception {
        return new ConfigCollector().scan(folder).findings().stream().map(Finding::algorithm).map(a -> a.displayName()).toList();
    }
}
