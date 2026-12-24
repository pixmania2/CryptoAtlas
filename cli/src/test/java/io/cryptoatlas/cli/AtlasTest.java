package io.cryptoatlas.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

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
            assertEquals(expected, new CommandLine(new Atlas()).execute(args));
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
        assertNotEquals(0, new CommandLine(new Atlas()).setErr(new java.io.PrintWriter(new java.io.StringWriter()))
                .execute("plan", folder.toString(), "--q-day", "1999"));
    }

    @Test
    void refusesAMissingRecording() throws Exception {
        project();
        assertNotEquals(0, new CommandLine(new Atlas()).setErr(new java.io.PrintWriter(new java.io.StringWriter()))
                .execute("scan", folder.toString(), "--recording", "missing.jfr"));
    }
}
