package io.cryptoatlas.server;

import io.cryptoatlas.collector.ProjectScan;
import io.cryptoatlas.fix.FixReport;
import io.cryptoatlas.fix.FixReport.Outcome;
import io.cryptoatlas.fix.FixReport.Result;
import io.cryptoatlas.fix.FixReport.Stage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The fix lab's side of the server. The test plays the worker, so nothing is built and no container starts. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"atlas.worker.count=0", "atlas.worker.token=" + Api.TOKEN, "atlas.worker.lease=1h"})
class FixesTest {

    private static final List<String> STEPS = List.of("Match", "Patch", "Build and test", "Check the cryptography", "Scan again", "Deliver");
    private static final String SOURCE = "src/main/java/p/Files.java";
    private static final String CODE = """
            package p;
            class Files {
                byte[] name(byte[] d) throws Exception { return java.security.MessageDigest.getInstance("MD5").digest(d); }
                byte[] sha1(byte[] d) throws Exception { return java.security.MessageDigest.getInstance("SHA-1").digest(d); }
                Object cipher() throws Exception { return javax.crypto.Cipher.getInstance("DES/CBC/PKCS5Padding"); }
            }
            """;

    @TempDir
    static Path folder;
    @TempDir
    static Path home;

    @LocalServerPort
    int port;
    @Autowired
    JdbcClient db;
    @Autowired
    Fixes fixes;
    private Api api;
    private Path project;
    private long application;
    private long scan;
    private String commit;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) throws Exception {
        TestDatabase.register(registry, "fixes");
        registry.add("atlas.home", () -> home);
    }

    @BeforeEach
    void aScannedRepository() throws Exception {
        api = new Api(port);
        db.sql("delete from application").update();
        project = Files.createTempDirectory(folder, "project");
        Files.createDirectories(project.resolve(SOURCE).getParent());
        Files.writeString(project.resolve(SOURCE), CODE);
        git("init", "-q", "-b", "main");
        git("config", "user.name", "Ada Example");
        git("config", "user.email", "ada@example.org");
        git("config", "core.autocrlf", "false");
        git("add", "-A");
        git("commit", "-q", "-m", "First");
        commit = git("rev-parse", "HEAD");
        application = api.post("/api/applications", Map.of("name", "Files", "folder", project.toString())).get("id").asLong();
        scan = api.post("/api/applications/" + application + "/scans", new ScanOptions(false, true, List.of())).get("id").asLong();
        api.worker("/claim", null);
        var result = new ProjectScan(new ProjectScan.Options(List.of(), Path.of("missing"), false, List.of(), false), m -> { }).run(project, "test");
        assertEquals(204, api.worker("/scans/" + scan + "/result", result).statusCode());
    }

    private String git(String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(arguments));
        Process p = new ProcessBuilder(command).directory(project.toFile()).redirectErrorStream(true).start();
        String output = new String(p.getInputStream().readAllBytes());
        assertEquals(0, p.waitFor(), output);
        return output.strip();
    }

    private String findingId(String algorithm) throws Exception {
        for (JsonNode f : api.get("/api/scans/" + scan + "/findings?context=PRODUCTION&limit=500").get("rows")) {
            if (f.toString().contains("\"" + algorithm)) {
                return f.get("id").asString();
            }
        }
        throw new AssertionError(algorithm);
    }

    private HttpResponse<String> ask(String finding) throws Exception {
        return api.send("POST", "/api/applications/" + application + "/fixes", Map.of("findingId", finding));
    }

    private FixReport report(Result result) {
        List<Stage> stages = STEPS.stream().map(s -> new Stage(s, result == Result.PASSED ? Outcome.PASSED : Outcome.FAILED, "Said by the test.", List.of())).toList();
        return new FixReport("CA-0a1b", "MD5", SOURCE + ":3", "java-digest", "Replace an old hash by SHA-256", "Hashes with SHA-256.", result, stages,
                "--- a\n+++ b\n", Map.of(SOURCE, CODE.replace("\"MD5\"", "\"SHA-256\"")), List.of(), List.of("Mind stored values."), null, commit, List.of("image"), "test", 3);
    }

    private JsonNode finish(long fix, Result result) throws Exception {
        api.worker("/fixes/claim", null);
        assertEquals(204, api.worker("/fixes/" + fix + "/result", report(result)).statusCode());
        return api.get("/api/fixes/" + fix);
    }

    @Test
    void aPassedFixBecomesABranchOnce() throws Exception {
        JsonNode fixable = api.get("/api/applications/" + application + "/fixable");
        assertEquals("java-digest", fixable.get("groups").get(0).get("recipe").asString());
        long fix = Api.JSON.readTree(ask(findingId("MD5")).body()).get("id").asLong();
        assertEquals(409, ask(findingId("MD5")).statusCode(), "one try at a time");

        JsonNode job = Api.JSON.readTree(api.worker("/fixes/claim", null).body());
        assertEquals(project.toString(), job.get("folder").asString());
        assertEquals(204, api.worker("/fixes/claim", null).statusCode(), "nobody else gets it");
        assertTrue(Api.JSON.readTree(api.worker("/fixes/" + fix + "/progress", Map.of("text", "Building")).body()).get("carryOn").asBoolean());
        assertEquals("Building", api.get("/api/fixes/" + fix).get("fix").get("progress").asString());
        assertEquals(409, api.send("POST", "/api/fixes/" + fix + "/branch", null).statusCode(), "nothing is proven yet");
        assertEquals(404, api.send("GET", "/api/fixes/" + fix + "/evidence", null).statusCode());

        JsonNode done = finish(fix, Result.PASSED);
        assertEquals("PASSED", done.get("fix").get("result").asString());
        assertEquals(6, done.get("report").get("stages").size());
        assertTrue(api.send("GET", "/api/fixes/" + fix + "/evidence", null).body().contains("Mind stored values."));
        assertEquals("--- a\n+++ b\n", api.send("GET", "/api/fixes/" + fix + "/diff", null).body());

        String branch = api.post("/api/fixes/" + fix + "/branch", null).get("branch").asString();
        assertTrue(git("show", branch + ":" + SOURCE).contains("\"SHA-256\""));
        assertEquals("Ada Example <ada@example.org>", git("log", "-1", "--format=%an <%ae>", branch));
        assertEquals("main", git("branch", "--show-current"));
        assertEquals("", git("status", "--porcelain"));
        assertEquals(409, api.send("POST", "/api/fixes/" + fix + "/branch", null).statusCode());

        String log = api.get("/api/audit").toString();
        for (String entry : List.of("fix requested", "fix tested", "branch created")) {
            assertTrue(log.contains(entry), log);
        }
    }

    @Test
    void aFailedFixKeepsItsEvidenceButGetsNoBranch() throws Exception {
        long fix = Api.JSON.readTree(ask(findingId("MD5")).body()).get("id").asLong();
        assertEquals("FAILED", finish(fix, Result.FAILED).get("fix").get("result").asString());
        assertEquals(409, api.send("POST", "/api/fixes/" + fix + "/branch", null).statusCode());
        assertEquals("main", git("branch", "--format=%(refname:short)"));
        assertEquals(202, ask(findingId("MD5")).statusCode(), "it can be tried again");
    }

    @Test
    void aFindingWithoutARecipeHasAWrittenPlan() throws Exception {
        String des = findingId("DES");
        JsonNode advice = api.get("/api/scans/" + scan + "/findings/" + des + "/fix");
        assertTrue(advice.get("recipe").isNull());
        assertFalse(advice.get("plan").get("steps").isEmpty());
        assertEquals(400, ask(des).statusCode());
        assertEquals(404, ask("CA-unknown").statusCode());
    }

    @Test
    void aCancelledFixStaysCancelled() throws Exception {
        long fix = Api.JSON.readTree(ask(findingId("MD5")).body()).get("id").asLong();
        api.worker("/fixes/claim", null);
        assertEquals("CANCELLED", api.post("/api/fixes/" + fix + "/cancel", null).get("status").asString());
        assertFalse(Api.JSON.readTree(api.worker("/fixes/" + fix + "/progress", Map.of("text", "x")).body()).get("carryOn").asBoolean());
        assertTrue(finish(fix, Result.PASSED).get("report").isNull());
    }

    @Test
    void aFixWhoseWorkerDisappearsIsTriedOnceMore() throws Exception {
        long fix = Api.JSON.readTree(ask(findingId("MD5")).body()).get("id").asLong();
        for (String after : List.of("QUEUED", "FAILED")) {
            assertEquals(200, api.worker("/fixes/claim", null).statusCode());
            db.sql("update fix set heartbeat_at = now() - interval '2 hours' where id = ?").param(fix).update();
            fixes.recover(Duration.ofHours(1));
            assertEquals(after, api.get("/api/fixes/" + fix).get("fix").get("status").asString());
        }
    }

    @Test
    void onlyAWorkerWithTheTokenMayHandInFixes() throws Exception {
        for (String path : List.of("/fixes/claim", "/fixes/1/progress", "/fixes/1/result", "/fixes/1/failure")) {
            Object body = path.endsWith("result") ? report(Result.PASSED) : Map.of("text", "x");
            assertEquals(403, api.send("POST", "/worker" + path, body, WorkerApi.TOKEN, "wrong").statusCode(), path);
        }
        assertEquals(403, api.send("POST", "/api/applications/" + application + "/fixes", Map.of("findingId", findingId("MD5")), "Origin", "https://example.org").statusCode());
    }
}
