package io.cryptoatlas.server;

import io.cryptoatlas.collector.git.Git;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Replays a small repository with the real worker program, and compares what it finds. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "atlas.worker.jar=../worker/target/atlas-worker.jar")
@DirtiesContext // stops the worker before its folder is deleted, because Windows keeps a file that is in use
@Timeout(120)
class HistoryTest {

    @TempDir
    static Path home;
    @TempDir
    static Path folders;

    @LocalServerPort
    int port;
    @Autowired
    JdbcClient db;
    private Api api;
    private Path project;
    private String base;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) throws Exception {
        TestDatabase.register(registry, "history");
        registry.add("atlas.home", () -> home);
    }

    @BeforeEach
    void aRepository() throws Exception {
        api = new Api(port);
        db.sql("delete from application").update();
        project = Files.createTempDirectory(folders, "project");
        Git.must(Git.run(project, "init", "-q", "-b", "main"));
        write("Old.java", "class Old {\n    Object a() throws Exception {\n        return java.security.MessageDigest.getInstance(\"MD5\");\n    }\n}\n");
        commit("Start");
        base = "/api/applications/" + api.post("/api/applications", Map.of("name", "Shop", "folder", project.toString())).get("id").asLong();
    }

    private void write(String file, String text) throws Exception {
        Files.createDirectories(project.resolve(file).getParent());
        Files.writeString(project.resolve(file), text);
    }

    private void commit(String message) throws Exception {
        Git.must(Git.run(project, "add", "-A"));
        Git.must(Git.run(project, "-c", "user.name=Ada", "-c", "user.email=ada@localhost", "-c", "commit.gpgSign=false", "commit", "-q", "-m", message));
    }

    private JsonNode replayed(int most) throws Exception {
        api.post(base + "/replays", Map.of("steps", "COMMITS", "most", most));
        while (true) {
            JsonNode history = api.get(base + "/history");
            String status = history.get("replay").get("status").asString();
            if (!List.of("QUEUED", "RUNNING").contains(status)) {
                assertEquals("DONE", status, history.get("replay").toString());
                return history;
            }
            Thread.sleep(100);
        }
    }

    private String scanned() throws Exception {
        long id = api.post(base + "/scans", new ScanOptions(false, true, List.of())).get("id").asLong();
        while (true) {
            JsonNode scan = api.get("/api/scans/" + id);
            if (!List.of("QUEUED", "RUNNING").contains(scan.get("status").asString())) {
                assertEquals("DONE", scan.get("status").asString(), scan.toString());
                return "scan-" + id;
            }
            Thread.sleep(100);
        }
    }

    @Test
    void showsWhichCommitBroughtWhat() throws Exception {
        write("Keys.java", "class Keys { Object a() throws Exception { return java.security.KeyPairGenerator.getInstance(\"RSA\"); } }");
        commit("Add keys");
        Files.delete(project.resolve("Old.java"));
        write("deep/Fresh.java", "class Fresh {\n    Object a() throws Exception {\n        return java.security.MessageDigest.getInstance(\"MD5\");\n    }\n}\n");
        commit("Rename a class");
        Files.delete(project.resolve("deep/Fresh.java"));
        write("notes.txt", "nothing");
        commit("Remove MD5");

        JsonNode moments = replayed(10).get("commits");
        assertEquals(List.of("Start", "Add keys", "Rename a class", "Remove MD5"), moments.valueStream().map(m -> m.get("detail").asString()).toList());
        assertEquals(1, moments.get(0).get("verdicts").get("WEAK").asInt());
        String first = moments.get(0).get("key").asString();
        String third = moments.get(2).get("key").asString();
        String last = moments.get(3).get("key").asString();

        JsonNode change = api.get(base + "/compare?from=" + first + "&to=" + third);
        assertEquals(1, change.get("added").size());
        assertEquals("Add keys", change.get("added").get(0).get("by").get("subject").asString());
        assertTrue(change.get("added").get(0).get("blocked").asBoolean());
        assertEquals("deep/Fresh.java", change.get("moved").get(0).get("to").get("path").asString());

        assertEquals("MD5", api.get(base + "/compare?from=" + first + "&to=" + last).get("removed").get(0).get("algorithm").asString());
        assertEquals("Start", api.get(base + "/compare?to=" + first).get("added").get(0).get("by").get("subject").asString());

        // Another walk adds moments and leaves the old ones as they are.
        replayed(2);
        assertEquals(4, db.sql("select count(*) from replay_point where replay_id = (select min(id) from replay)").query(Integer.class).single());
    }

    @Test
    void comparesScansAndWritesExceptionsToTheLog() throws Exception {
        String before = scanned();
        write("Keys.java", "class Keys { Object a() throws Exception { return java.security.KeyPairGenerator.getInstance(\"RSA\"); } }");
        write("atlas.yaml", "exceptions: [{algorithm: 'RSA*', owner: Ada, reason: Partner, until: 2999-01-01}]\n");
        String after = scanned();

        JsonNode added = api.get(base + "/compare?from=" + before + "&to=" + after).get("added").get(0);
        assertFalse(added.get("blocked").asBoolean());
        assertTrue(added.get("excused").asString().contains("Partner"));
        JsonNode exception = api.get(base + "/history").get("rules").get("exceptions").get(0);
        assertEquals(1, exception.get("uses").asInt());
        assertFalse(exception.get("expired").asBoolean());
        assertTrue(api.get("/api/audit").valueStream().anyMatch(e -> e.get("action").asString().equals("exception added")));

        Files.delete(project.resolve("atlas.yaml"));
        scanned();
        assertEquals("exception removed", api.get("/api/audit").get(0).get("action").asString());
    }

    @Test
    void refusesWhatCannotBeCompared() throws Exception {
        String scan = scanned();
        String commit = replayed(2).get("commits").get(0).get("key").asString();
        assertEquals(400, api.send("GET", base + "/compare?from=" + commit + "&to=" + scan, null).statusCode());
        assertEquals(400, api.send("GET", base + "/compare?to=nonsense", null).statusCode());
        assertEquals(404, api.send("GET", base + "/compare?to=scan-999999", null).statusCode());
        assertEquals(404, api.send("GET", base + "/compare?to=commit-999999-0", null).statusCode());
        assertEquals(400, api.send("POST", base + "/replays", Map.of("most", 1000)).statusCode());

        Path plain = Files.createTempDirectory(folders, "plain");
        long other = api.post("/api/applications", Map.of("name", "No repository", "folder", plain.toString())).get("id").asLong();
        assertTrue(api.get("/api/applications/" + other + "/history").get("noReplay").asString().contains("not part of a Git repository"));
        assertEquals(404, api.send("GET", "/api/applications/" + other + "/compare?to=" + scan, null).statusCode());
        assertEquals(404, api.send("GET", "/api/applications/" + other + "/compare?to=" + commit, null).statusCode());
    }

    @Test
    void anOddLetterInAFileDoesNotStopAScan() throws Exception {
        write("Odd.java", "class Odd { Object a() throws Exception {\n        return java.security.MessageDigest.getInstance(\"MD5\\0\"); } }");
        scanned();
    }

    @Test
    void aCancelledReplayStays() throws Exception {
        long id = api.post(base + "/replays", Map.of()).get("id").asLong();
        assertEquals(409, api.send("POST", base + "/replays", Map.of()).statusCode());
        assertEquals("CANCELLED", api.post("/api/replays/" + id + "/cancel", null).get("status").asString());
        assertEquals("CANCELLED", api.get(base + "/history").get("replay").get("status").asString());
    }
}
