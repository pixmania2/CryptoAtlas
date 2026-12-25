package io.cryptoatlas.cli;

import io.cryptoatlas.collector.git.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtlasTest {

    @TempDir
    Path folder;

    private String run(int expected, String... args) {
        PrintStream before = System.out;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
        try {
            assertEquals(expected, Atlas.commandLine().execute(args));
        } finally {
            System.setOut(before);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private void project() throws Exception {
        Files.writeString(folder.resolve("Pay.java"), """
                import java.security.MessageDigest;
                class Pay {
                    byte[] run(byte[] data) throws Exception {
                        return MessageDigest.getInstance("MD5").digest(data);
                    }
                }
                """);
        Files.writeString(folder.resolve("application.yml"), "server.ssl.enabled-protocols: TLSv1.2\n");
    }

    @Test
    void scansAFolderAndExplainsAFinding() throws Exception {
        project();
        Path reports = folder.resolve("reports");
        String printed = run(0, "scan", folder.toString(), "--out", reports.toString());

        assertTrue(printed.contains("MD5") && printed.contains("TLS-1.2") && printed.contains("2 uses of cryptography"), printed);
        for (String name : new String[] {"report.json", "cbom.json", "findings.sarif"}) {
            assertTrue(Files.size(reports.resolve(name)) > 100, name);
        }
        Matcher id = Pattern.compile("CA-[0-9a-f]+").matcher(printed);
        assertTrue(id.find());
        String explained = run(0, "explain", folder.toString(), id.group());
        assertTrue(explained.contains("source code calls java.security.MessageDigest.getInstance"), explained);
    }

    @Test
    void contactsNoServerUnlessAsked() throws Exception {
        project();
        Files.writeString(folder.resolve("atlas.yaml"), "services: [{name: pay, endpoints: ['localhost:1']}]");

        assertTrue(run(0, "scan", folder.toString(), "--out", folder.resolve("reports").toString()).contains("were not contacted"));
    }

    @Test
    void plansTheWork() throws Exception {
        project();
        String plan = run(0, "plan", folder.toString());
        assertTrue(plan.contains("Replace MD5 with SHA-256") && plan.contains("Wave 1"), plan);
        assertNotEquals(0, Atlas.commandLine().setErr(new java.io.PrintWriter(new java.io.StringWriter()))
                .execute("plan", folder.toString(), "--q-day", "1999"));
    }

    @Test
    void refusesAMissingRecording() throws Exception {
        project();
        assertNotEquals(0, Atlas.commandLine().setErr(new java.io.PrintWriter(new java.io.StringWriter()))
                .execute("scan", folder.toString(), "--recording", "missing.jfr"));
    }

    private String git(String... arguments) throws Exception {
        return Git.must(Git.run(folder, arguments)).strip();
    }

    private void commit(String message) throws Exception {
        git("add", "-A");
        git("-c", "user.name=Ada", "-c", "user.email=ada@localhost", "-c", "commit.gpgSign=false", "commit", "-q", "-m", message);
    }

    @Test
    void theGateAnswersWithItsExitCode() throws Exception {
        git("init", "-q", "-b", "main");
        project();
        commit("Start");
        git("checkout", "-q", "-b", "change");
        Path summary = folder.resolve(".git/summary.md");
        assertTrue(run(0, "gate", folder.toString(), "--base", "main").startsWith("Passed: no new cryptography"));

        Files.writeString(folder.resolve("Keys.java"), """
                class Keys {
                    Object make() throws Exception {
                        return java.security.KeyPairGenerator.getInstance("RSA");
                    }
                }
                """);
        assertTrue(run(1, "gate", folder.toString(), "--base", "main", "--working").contains("Keys.java:3"));
        commit("Plant [a key](https://example.org) @everyone");
        run(1, "gate", folder.toString(), "--base", "main", "--summary", summary.toString(), "--sarif", folder.resolve(".git/x.sarif").toString());
        assertTrue(Files.readString(summary).contains("| `RSA` | quantum risk | `Keys.java:3` |"), Files.readString(summary));

        Files.writeString(folder.resolve("atlas.yaml"), "exceptions: [{algorithm: RSA, owner: '@everyone', reason: '[x](y)', until: 2999-01-01}]");
        commit("Ask for an exception");
        assertTrue(run(0, "gate", folder.toString(), "--base", "main", "--summary", summary.toString()).contains("Reviewer: this change adds an exception"));
        assertTrue(Files.readString(summary).contains("\\@everyone, until 2999-01-01: \\[x\\](y)"), "text from a change is never a link or a mention");

        Files.writeString(folder.resolve("atlas.yaml"), "exceptions: [{algorithm: RSA}]");
        commit("Forget the owner");
        run(2, "gate", folder.toString(), "--base", "main");
        run(2, "gate", folder.toString(), "--base", "nowhere");

        String history = run(0, "history", folder.toString(), "--steps", "commits");
        assertTrue(history.contains("+ RSA  Keys.java:3  by") && history.contains("Plant [a key]"), history);
    }
}
