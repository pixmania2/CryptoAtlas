package io.cryptoatlas.collector.java;

import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Resolution;
import io.cryptoatlas.core.model.ScanResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class JavaCollectorTest {

    @TempDir
    Path project;

    @Test
    void followsAValueThroughAFieldAParameterAndAConcatenation() throws Exception {
        source("src/main/java/Hashes.java", """
                class Hashes {
                    static final String PREFIX = "SHA-";
                    byte[] small(byte[] in) throws Exception { return hash(PREFIX + 256, in); }
                    byte[] large(byte[] in) throws Exception { return hash(PREFIX + "512", in); }
                    private byte[] hash(String name, byte[] in) throws Exception {
                        return java.security.MessageDigest.getInstance(name).digest(in);
                    }
                }
                """);
        assertEquals(Set.of("SHA-256", "SHA-512"), names(scan().findings()));
    }

    @Test
    void saysSoWhenTheNameIsNotInTheSource() throws Exception {
        source("src/main/java/Hashes.java", """
                class Hashes {
                    Object hash() throws Exception { return java.security.MessageDigest.getInstance(System.getenv("HASH")); }
                }
                """);
        Finding only = scan().findings().getFirst();
        assertEquals(Resolution.UNRESOLVED, only.resolution());
        assertEquals(2, only.location().line());
    }

    @Test
    void combinesBouncyCastleObjectsThatWorkOnEachOther() throws Exception {
        source("src/main/java/Vault.java", """
                import org.bouncycastle.crypto.BlockCipher;
                import org.bouncycastle.crypto.engines.AESEngine;
                import org.bouncycastle.crypto.digests.SHA256Digest;
                import org.bouncycastle.crypto.macs.HMac;
                import org.bouncycastle.crypto.modes.GCMBlockCipher;
                import org.bouncycastle.pqc.crypto.mldsa.MLDSASigner;
                class Vault {
                    BlockCipher engine = new AESEngine();
                    Object cipher() { return new GCMBlockCipher(engine); }
                    Object unknown(BlockCipher other) { return new GCMBlockCipher(other); }
                    Object mac() { return new HMac(new SHA256Digest()); }
                    Object signer() { return new MLDSASigner(); }
                }
                """);
        assertEquals(Set.of("AES", "AES-GCM", "SHA-256", "HMAC-SHA-256", "ML-DSA"), names(scan().findings()));
    }

    @Test
    void readsADefaultFromSpringSettings() throws Exception {
        source("src/main/resources/application.properties", "app.hash=MD5\n");
        source("src/main/java/Hashes.java", """
                class Hashes {
                    @org.springframework.beans.factory.annotation.Value("${app.hash}") String name;
                    Object hash() throws Exception { return java.security.MessageDigest.getInstance(name); }
                }
                """);
        assertEquals(Set.of("MD5"), names(scan().findings()));
    }

    @Test
    void keepsTestCodeApart() throws Exception {
        String code = "class %s { Object h() throws Exception { return java.security.MessageDigest.getInstance(\"MD5\"); } }";
        source("src/main/java/Real.java", code.formatted("Real"));
        source("src/test/java/RealTest.java", code.formatted("RealTest"));
        assertEquals(List.of(CodeContext.PRODUCTION, CodeContext.TEST),
                scan().findings().stream().map(Finding::context).sorted().toList());
    }

    @Test
    void idsStayTheSameWhenCodeMovesDownTheFile() throws Exception {
        String code = "class A { Object h() throws Exception { return java.security.MessageDigest.getInstance(\"MD5\"); } }";
        source("src/main/java/A.java", code);
        Finding before = scan().findings().getFirst();
        source("src/main/java/A.java", "// a comment\n\n\n" + code);
        Finding after = scan().findings().getFirst();

        assertNotEquals(before.location().line(), after.location().line());
        assertEquals(before.id(), after.id());
    }

    @Test
    void readsFilesWithATabInsideAJavadocComment() throws Exception {
        source("src/main/java/A.java", """
                /**
                 *\tIndented with a tab.
                 */
                class A { Object h() throws Exception { return java.security.MessageDigest.getInstance("MD5"); } }
                """);
        ScanResult result = scan();
        assertEquals(List.of(), result.coverage().failedFiles());
        assertEquals(4, result.findings().getFirst().location().line());
    }

    @Test
    void ignoresMethodsThatOnlyShareAName() throws Exception {
        source("src/main/java/A.java", """
                class A {
                    static class MessageDigest { static Object getInstance(String name) { return name; } }
                    Object h() { return MessageDigest.getInstance("MD5"); }
                }
                """);
        assertEquals(List.of(), scan().findings());
    }

    @Test
    void doesNotCreditAClassWithItsSiblingsAlgorithms() throws Exception {
        source("src/main/java/A.java", """
                abstract class Base { abstract String name(); }
                abstract class Hash extends Base {
                    Object make() throws Exception { return java.security.MessageDigest.getInstance(name()); }
                }
                class Strong extends Hash { String name() { return "SHA-256"; } }
                abstract class Other extends Base { }
                class Weak extends Other { String name() { return "MD5"; } }
                """);
        assertEquals(Set.of("SHA-256"), names(scan().findings()));
    }

    @Test
    void aSuperCallRunsTheParentsVersion() throws Exception {
        source("src/main/java/A.java", """
                class Parent { String name() { return "SHA-256"; } }
                class Child extends Parent {
                    String name() { return "MD5"; }
                    Object make() throws Exception { return java.security.MessageDigest.getInstance(super.name()); }
                }
                """);
        assertEquals(Set.of("SHA-256"), names(scan().findings()));
    }

    @Test
    void anEnumConstantUsesItsOwnValues() throws Exception {
        source("src/main/java/A.java", """
                class Hasher {
                    private final String name;
                    Hasher(String name) { this.name = name; }
                    Object make() throws Exception { return java.security.MessageDigest.getInstance(name); }
                }
                enum Kind {
                    STRONG("SHA-256") { Hasher hasher() { return new Hasher(label()); } },
                    WEAK("MD5") { Hasher hasher() { return null; } };
                    private final String label;
                    Kind(String label) { this.label = label; }
                    String label() { return label; }
                    abstract Hasher hasher();
                }
                """);
        assertEquals(Set.of("SHA-256"), names(scan().findings()));
    }

    @Test
    void ignoresClassesTheObjectCannotBe() throws Exception {
        source("src/main/java/A.java", """
                import java.security.*;
                abstract class Badge implements Key { public String getAlgorithm() { return "badge"; } }
                class Reader {
                    Object read(PublicKey key) throws Exception { return KeyFactory.getInstance(key.getAlgorithm()); }
                }
                """);
        assertEquals(Resolution.UNRESOLVED, scan().findings().getFirst().resolution());
    }

    @Test
    void countsFilesItDoesNotRead() throws Exception {
        source("src/main/kotlin/A.kt", "class A");
        source("src/main/java/A.java", "class A { }");
        ScanResult result = scan();
        assertEquals(1, result.coverage().filesScanned());
        assertFalse(result.coverage().notScanned().isEmpty());
    }

    private void source(String path, String text) throws Exception {
        Path file = project.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private ScanResult scan() throws Exception {
        return new JavaCollector(List.of(), message -> { }).scan(project, "test");
    }

    private static Set<String> names(List<Finding> findings) {
        return findings.stream().map(f -> f.algorithm().displayName()).collect(Collectors.toSet());
    }
}
