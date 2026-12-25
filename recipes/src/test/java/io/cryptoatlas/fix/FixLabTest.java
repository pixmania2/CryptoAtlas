package io.cryptoatlas.fix;

import io.cryptoatlas.collector.git.Command;
import io.cryptoatlas.collector.git.Git;
import io.cryptoatlas.fix.FixReport.Outcome;
import io.cryptoatlas.fix.FixReport.Result;
import io.cryptoatlas.fix.FixReport.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * All six steps on the lab, with real containers. This is what milestone 5 was accepted for. It downloads images and
 * libraries the first time, so it only runs when {@code ATLAS_TEST_DOCKER} is {@code true}.
 */
@EnabledIfEnvironmentVariable(named = "ATLAS_TEST_DOCKER", matches = "true")
class FixLabTest {

    @TempDir
    static Path folder;
    private static Path home;
    private static TestProject lab;

    @BeforeAll
    static void copyLab() throws IOException {
        // One home for every run, so that the images' libraries are fetched once.
        home = Files.createDirectories(Path.of("target/fix-home").toAbsolutePath());
        lab = TestProject.lab(Files.createDirectories(folder.resolve("lab")));
    }

    /** The storage for libraries that this test made. Each run has new folders, so nobody uses it again. */
    private static void removeStorage() throws IOException, InterruptedException {
        List<String> volumes = docker("volume", "ls", "-q", "--filter", "label=" + new Docker(TestProject.options(home)).label());
        for (String volume : volumes) {
            docker("volume", "rm", volume);
        }
    }

    private static List<String> docker(String... arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("docker"));
        command.addAll(List.of(arguments));
        Command.Result result = Command.run(command, null, Map.of(), Duration.ofMinutes(1));
        assertTrue(result.ok(), result.output());
        return result.output().lines().filter(l -> !l.isBlank()).toList();
    }

    @AfterAll
    static void leavesNothingBehind() throws IOException, InterruptedException {
        removeStorage();
        try (var copies = Files.list(home.resolve("copies"))) {
            assertEquals(List.of(), copies.toList());
        }
    }

    private static FixReport run(String algorithm, String file) throws IOException, InterruptedException {
        return new FixLab(TestProject.options(home), System.out::println).run(lab.folder, lab.finding(algorithm, file).id());
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            java-digest,         MD5,         Digests.java
            codec-digest,        MD5,         RequestFingerprint.java
            guava-digest,        SHA-1,       RequestFingerprint.java
            bouncycastle-digest, SHA-1,       LedgerHash.java
            rsa-key-size,        RSA-1024,    KeyPairs.java
            script-key-size,     RSA-1024,    make-keys.sh
            aes-ecb,             AES-ECB,     RecordVault.java
            tls-context,         TLS-1.2,     gateway/TlsClient.java
            tls-protocols,       TLS-1.2,     HttpsEndpoint.java
            tls-settings,        TLS-1.2,     kafka.properties
            tls-hybrid-groups,   ECDH-X25519, PartnerPort.java
            nginx-protocols,     TLS-1.0,     nginx.conf
            nginx-ciphers,       3DES-CBC,    nginx.conf
            nginx-hybrid,        ECDH-X25519, nginx.conf
            sshd-algorithms,     FFDH-2048,   sshd_config
            """)
    void passesAllSixSteps(String recipe, String algorithm, String file) throws Exception {
        FixReport report = run(algorithm, file);
        assertEquals(recipe, report.recipe());
        assertEquals(Result.PASSED, report.result(), Evidence.markdown(report));
        assertEquals(FixLab.STAGES, report.stages().stream().map(Stage::name).toList());
        assertTrue(report.stages().stream().allMatch(s -> s.outcome() == Outcome.PASSED));
        assertFalse(report.stages().get(3).checks().stream().anyMatch(c -> c.name().equals("Every check could run")), Evidence.markdown(report));
    }

    /** The partner's format demands MD5. The recipe cannot know that, but a test of the project does. */
    @Test
    void showsWhichStepStopsAWrongFix() throws Exception {
        FixReport report = run("MD5", "PartnerFeed.java");
        assertEquals(Result.FAILED, report.result());
        assertEquals(Outcome.FAILED, report.stages().get(2).outcome());
        assertTrue(report.stages().get(2).checks().stream().anyMatch(c -> c.detail().contains("theFeedEndsTheWayThePartnerExpects")));
        assertEquals(Outcome.NOT_RUN, report.stages().get(5).outcome());
    }

    @Test
    void claimsNothingWhenTheProjectDoesNotBuild() throws Exception {
        TestProject broken = TestProject.lab(Files.createDirectories(folder.resolve("broken")));
        broken.with("records/src/main/java/com/fernway/records/Broken.java", "package com.fernway.records; class Broken { int x = ; }");
        FixReport report = new FixLab(TestProject.options(home), t -> { }).run(broken.folder, broken.finding("SHA-1", "Receipts.java").id());
        assertEquals(Result.INCOMPLETE, report.result());
        assertTrue(report.stages().get(2).summary().contains("even without the change"));
    }

    @Test
    void buildsOnlyTheChangedModuleWhenAnotherOneCannotBeBuilt() throws Exception {
        TestProject part = TestProject.lab(Files.createDirectories(folder.resolve("part")));
        part.with("gateway/src/main/java/com/fernway/gateway/Broken.java", "package com.fernway.gateway; class Broken { int x = ; }");
        FixReport report = new FixLab(TestProject.options(home), t -> { }).run(part.folder, part.finding("SHA-1", "Receipts.java").id());
        assertEquals(Result.PASSED, report.result(), Evidence.markdown(report));
        assertTrue(report.stages().get(2).checks().stream().anyMatch(c -> c.name().equals("The rest of the project") && c.outcome() == Outcome.NOT_SHOWN));
    }

    /** A kept result of the build before the change must not outlive the libraries that this build downloaded. */
    @Test
    void worksAgainAfterTheProjectMovedOrDockerWasCleaned() throws Exception {
        TestProject moved = TestProject.lab(Files.createDirectories(folder.resolve("moved")));
        String id = moved.finding("SHA-1", "Receipts.java").id();
        assertEquals(Result.PASSED, new FixLab(TestProject.options(home), t -> { }).run(moved.folder, id).result());
        removeStorage();
        FixReport report = new FixLab(TestProject.options(home), t -> { }).run(moved.folder, id);
        assertEquals(Result.PASSED, report.result(), Evidence.markdown(report));
    }

    /** What a hostile build could try. Each line of its output says whether it worked. */
    @Test
    void keepsAHostileBuildInside() throws Exception {
        FixOptions options = TestProject.options(home);
        Docker docker = new Docker(options);
        Path scripts = Files.createDirectories(home.resolve("hostile"));
        Files.writeString(scripts.resolve("run.sh"), """
                mkdir -p /tmp/out
                {
                  touch /src/pom.xml 2>/dev/null && echo "changed the project"
                  touch /atlas/x 2>/dev/null && echo "changed the scripts"
                  [ "$(id -u)" = 0 ] && echo "is root"
                  [ "$(sed -n 's/^CapEff:[^0-9a-f]*//p' /proc/self/status)" != 0000000000000000 ] && echo "has capabilities"
                  [ -S /var/run/docker.sock ] && echo "sees docker"
                  ls /sys/class/net | grep -qv '^lo$' && ip route 2>/dev/null | grep -q default && echo "has a network"
                  timeout 5 bash -c 'echo > /dev/tcp/1.1.1.1/443' 2>/dev/null && echo "reached the internet"
                  env | grep -i -E 'token|secret|password|proxy' && echo "sees the environment"
                } > /tmp/out/found.txt 2>&1
                echo end >> /tmp/out/found.txt
                """);
        String image = "maven:3.9-eclipse-temurin-21";
        docker.need(image);
        Path out = home.resolve("hostile-out");
        Git.delete(out);
        docker.run(image, lab.folder, scripts, null, false, out, "/atlas/run.sh");
        assertEquals("end\n", Files.readString(out.resolve("found.txt")));
    }
}
