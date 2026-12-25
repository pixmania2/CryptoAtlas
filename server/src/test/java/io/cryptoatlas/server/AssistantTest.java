package io.cryptoatlas.server;

import com.sun.net.httpserver.HttpServer;
import io.cryptoatlas.collector.ProjectScan;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.ScanResult;
import org.junit.jupiter.api.AfterAll;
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

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Help from a language model, with a stand-in for one that somebody runs on this computer. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"atlas.worker.count=0", "atlas.worker.token=" + Api.TOKEN, "atlas.ai.provider=local", "atlas.ai.model=tiny"})
class AssistantTest {

    private static final String PATH = "app/names.py";
    private static final String CODE = """
            import hashlib

            DB_PASSWORD = "correct-horse"


            def name(data):
                return hashlib.md5(data).hexdigest()
            """;
    private static HttpServer model;
    private static volatile JsonNode asked;
    private static volatile String answer;

    @TempDir
    static Path folder;

    @LocalServerPort
    int port;
    @Autowired
    JdbcClient db;
    private Api api;
    private long scan;
    private String finding;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) throws Exception {
        TestDatabase.register(registry, "assistant");
        model = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        model.createContext("/v1/chat/completions", exchange -> {
            asked = Api.JSON.readTree(exchange.getRequestBody().readAllBytes());
            byte[] body = Api.JSON.writeValueAsBytes(Map.of("choices", List.of(Map.of("finish_reason", "stop", "message", Map.of("role", "assistant", "content", answer)))));
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        model.start();
        registry.add("atlas.ai.url", () -> "http://127.0.0.1:" + model.getAddress().getPort() + "/v1");
    }

    @AfterAll
    static void stop() {
        model.stop(0);
    }

    @BeforeEach
    void aScannedProject() throws Exception {
        api = new Api(port);
        db.sql("delete from application").update();
        Files.createDirectories(folder.resolve("app"));
        Files.writeString(folder.resolve(PATH), CODE);
        ScanResult result = new ProjectScan(new ProjectScan.Options(List.of(), Path.of("missing"), false, List.of(), false), m -> { }).run(folder, "test");
        finding = result.findings().stream().map(Finding::id).findFirst().orElseThrow();
        long application = api.post("/api/applications", Map.of("name", "Names", "folder", folder.toString())).get("id").asLong();
        scan = api.post("/api/applications/" + application + "/scans", new ScanOptions(false, true, List.of())).get("id").asLong();
        api.worker("/claim", null);
        assertEquals(204, api.worker("/scans/" + scan + "/result", result).statusCode());
        asked = null;
    }

    private String at() {
        return "/api/scans/" + scan + "/findings/" + finding + "/ai";
    }

    private HttpResponse<String> send(String kind, String digest) throws Exception {
        return api.send("POST", at() + "/" + kind.toLowerCase(), Map.of("digest", digest));
    }

    private static String edits(String path, String old, String text) {
        return Api.JSON.writeValueAsString(Map.of("summary", "Uses SHA-256.", "risks", List.of("Old names no longer match."),
                "edits", List.of(Map.of("path", path, "old", old, "text", text))));
    }

    @Test
    void whatIsSentIsExactlyWhatWasShown() throws Exception {
        assertEquals("tiny", api.get("/api/ai").get("model").asString());
        JsonNode question = api.get(at() + "?kind=EXPLAIN");
        assertNull(asked, "looking at the question sends nothing");
        assertEquals("this computer", question.get("place").asString());
        assertEquals(1, question.get("hidden").asInt());
        assertFalse(question.get("text").asString().contains("correct-horse"));

        answer = "This makes a name with MD5. HIDDEN_1_ is not part of it.";
        HttpResponse<String> told = send("EXPLAIN", question.get("digest").asString());
        assertEquals(200, told.statusCode(), told.body());
        assertTrue(told.body().contains("tiny"));
        assertEquals(question.get("task").asString(), asked.get("messages").get(0).get("content").asString());
        assertEquals(question.get("text").asString(), asked.get("messages").get(1).get("content").asString());
        assertTrue(api.get("/api/audit").valueStream().anyMatch(e -> e.get("action").asString().equals("AI asked") && e.get("detail").asString().contains(PATH)));

        asked = null;
        Files.writeString(folder.resolve(PATH), CODE.replace("(data)", "(data )"));
        assertEquals(409, send("EXPLAIN", question.get("digest").asString()).statusCode());
        assertNull(asked);
    }

    @Test
    void aDraftWaitsForTheFixLabAndCannotBecomeABranch() throws Exception {
        JsonNode question = api.get(at() + "?kind=DRAFT");
        assertTrue(question.get("text").asString().contains("DB_PASSWORD = \"HIDDEN_1_\""));
        answer = edits(PATH, "\"HIDDEN_1_\"\n\n\ndef name(data):\n    return hashlib.md5(data)", "\"HIDDEN_1_\"\n\n\ndef name(data):\n    return hashlib.sha256(data)");
        HttpResponse<String> made = send("DRAFT", question.get("digest").asString());
        assertEquals(202, made.statusCode(), made.body());
        assertEquals("json_schema", asked.get("response_format").get("type").asString());

        long fix = Api.JSON.readTree(made.body()).get("id").asLong();
        JsonNode job = Api.JSON.readTree(api.worker("/fixes/claim", null).body());
        assertEquals(fix, job.get("fixId").asLong());
        assertEquals("tiny", job.get("draft").get("author").asString());
        assertTrue(job.get("draft").get("edits").get(0).get("old").asString().startsWith("\"correct-horse\""), "the secret is put back");
        assertEquals(409, api.send("POST", "/api/fixes/" + fix + "/branch", null).statusCode());
    }

    @Test
    void anAnswerThatDoesNotFitIsNotKept() throws Exception {
        String digest = api.get(at() + "?kind=DRAFT").get("digest").asString();
        for (String bad : List.of("Sure! Here is the change.", "{\"summary\":\"No good change is possible here.\",\"risks\":[],\"edits\":[]}",
                edits("../secrets.py", "a", "b"), edits(".github/workflows/build.yml", "a", "b"), edits(PATH, "hashlib.md5(text)", "b"), edits(PATH, "data", "b"))) {
            answer = bad;
            HttpResponse<String> refused = send("DRAFT", digest);
            assertEquals(502, refused.statusCode(), bad);
        }
        assertEquals(0, db.sql("select count(*) from fix").query(Integer.class).single());
    }
}
