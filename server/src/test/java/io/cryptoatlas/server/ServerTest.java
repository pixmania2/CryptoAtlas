package io.cryptoatlas.server;

import io.cryptoatlas.collector.ProjectScan;
import io.cryptoatlas.core.export.SarifWriter;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.ScanResult;
import org.junit.jupiter.api.BeforeAll;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"atlas.worker.count=0", "atlas.worker.token=" + Api.TOKEN, "atlas.worker.lease=1h"})
class ServerTest {

    private static final Path LAB = Path.of("..", "lab").toAbsolutePath().normalize();
    private static final ScanOptions PLAIN = new ScanOptions(false, true, List.of());
    private static ScanResult lab;

    @TempDir
    static Path folders;

    @LocalServerPort
    int port;
    @Autowired
    JdbcClient db;
    @Autowired
    Scans scans;
    Api api;
    long application;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        TestDatabase.register(registry, "server");
    }

    @BeforeAll
    static void scanTheLab() throws Exception {
        lab = new ProjectScan(new ProjectScan.Options(List.of(), Path.of("missing"), false, List.of(), false), m -> { }).run(LAB, "test");
    }

    @BeforeEach
    void anEmptyServer() throws Exception {
        api = new Api(port);
        db.sql("delete from application").update();
        application = api.post("/api/applications", Map.of("name", "Fernway", "folder", LAB.toString())).get("id").asLong();
    }

    @Test
    void aFinishedScanCanBeSearchedMappedAndDownloaded() throws Exception {
        long scan = request();
        JsonNode job = Api.JSON.readTree(api.worker("/claim", null).body());
        assertEquals(LAB.toString(), job.get("folder").asString());
        assertTrue(Api.JSON.readTree(api.worker("/scans/" + scan + "/progress", Map.of("text", "Reading")).body()).get("carryOn").asBoolean());
        assertEquals("Reading", api.get("/api/scans/" + scan).get("progress").asString());
        assertEquals(204, api.worker("/scans/" + scan + "/result", lab).statusCode());

        JsonNode done = api.get("/api/applications").get(0).get("latest");
        assertEquals("DONE", done.get("status").asString());
        long own = lab.findings().stream().filter(f -> f.context() == CodeContext.PRODUCTION).count();
        assertEquals(own, done.get("counts").get("findings").asLong());
        assertEquals(lab, scans.result(scan), "nothing is lost on the way through the database");

        String search = "/api/scans/" + scan + "/findings?context=PRODUCTION";
        JsonNode weak = api.get(search + "&verdict=WEAK&limit=500");
        assertEquals(done.get("counts").get("verdicts").get("WEAK").asInt(), weak.get("total").asInt());
        assertEquals(own, sum(weak.get("choices").get("verdict")), "a filter's own values stay visible, so that it can be widened");
        assertEquals(weak.get("total").asLong(), sum(weak.get("choices").get("part")));
        assertEquals(1, api.get(search + "&text=ledgerhash+sha-1").get("total").asInt());
        assertEquals(0, api.get(search + "&text=%25%27%3B--").get("total").asInt());

        String id = weak.get("rows").get(0).get("id").asString();
        JsonNode detail = api.get("/api/scans/" + scan + "/findings/" + id);
        assertEquals(id, detail.get("finding").get("id").asString());
        assertFalse(detail.get("finding").get("proof").isEmpty());

        JsonNode map = api.get("/api/map?application=" + application);
        assertTrue(map.get("nodes").valueStream().anyMatch(n -> n.get("label").asString().equals("crypto-kit")));
        Set<String> keys = new HashSet<>();
        map.get("nodes").forEach(n -> keys.add(n.get("key").asString()));
        map.get("edges").forEach(e -> assertTrue(keys.contains(e.get("from").asString()) && keys.contains(e.get("to").asString())));

        String sarif = api.send("GET", "/api/scans/" + scan + "/export/sarif", null).body();
        assertEquals(SarifWriter.write(lab.withFindings(lab.findings().stream().filter(f -> f.context() == CodeContext.PRODUCTION).toList())), sarif);
        assertEquals("1.7", api.get("/api/scans/" + scan + "/export/cbom").get("specVersion").asString());
    }

    @Test
    void showsTheCodeAroundAJavaFindingButNeverASettingsFile() throws Exception {
        long scan = finished(lab);
        JsonNode java = first(scan, "LedgerHash+RSAEngine");
        assertTrue(java.get("source").get("lines").toString().contains("return new RSAEngine();"));
        JsonNode settings = first(scan, "kafka.properties");
        assertTrue(settings.get("source").isNull());
    }

    @Test
    void onlyOneScanOfAnApplicationRunsAtATime() throws Exception {
        request();
        HttpResponse<String> second = api.send("POST", "/api/applications/" + application + "/scans", PLAIN);
        assertEquals(409, second.statusCode());
        assertEquals("Fernway is already being scanned.", Api.JSON.readTree(second.body()).get("detail").asString());
    }

    @Test
    void eachWaitingScanGoesToExactlyOneWorker() throws Exception {
        Set<Long> wanted = new HashSet<>(Set.of(request()));
        for (int i = 0; i < 9; i++) {
            Path folder = Files.createDirectories(folders.resolve("app" + i));
            long id = api.post("/api/applications", Map.of("name", "app" + i, "folder", folder.toString())).get("id").asLong();
            wanted.add(api.post("/api/applications/" + id + "/scans", PLAIN).get("id").asLong());
        }
        List<Long> given = new ArrayList<>();
        try (ExecutorService workers = Executors.newFixedThreadPool(5)) {
            List<Future<HttpResponse<String>>> answers = new ArrayList<>();
            for (int i = 0; i < 15; i++) {
                answers.add(workers.submit(() -> api.worker("/claim", null)));
            }
            for (Future<HttpResponse<String>> answer : answers) {
                if (answer.get().statusCode() == 200) {
                    given.add(Api.JSON.readTree(answer.get().body()).get("scanId").asLong());
                }
            }
        }
        assertEquals(10, given.size());
        assertEquals(wanted, new HashSet<>(given));
    }

    @Test
    void aCancelledScanStaysCancelledWhenItsResultArrivesLate() throws Exception {
        long scan = request();
        api.worker("/claim", null);
        api.post("/api/scans/" + scan + "/cancel", null);

        assertFalse(Api.JSON.readTree(api.worker("/scans/" + scan + "/progress", Map.of("text", "")).body()).get("carryOn").asBoolean());
        api.worker("/scans/" + scan + "/result", lab);

        assertEquals("CANCELLED", api.get("/api/scans/" + scan).get("status").asString());
        assertEquals(0, api.get("/api/map").get("nodes").size());
    }

    @Test
    void aScanWhoseWorkerDisappearsIsTriedOnceMoreAndThenFails() throws Exception {
        long scan = request();
        for (String expected : List.of("QUEUED", "FAILED")) {
            api.worker("/claim", null);
            scans.recover(Duration.ofMinutes(1));
            assertEquals("RUNNING", api.get("/api/scans/" + scan).get("status").asString(), "a worker that was just heard from keeps its scan");
            db.sql("update scan set heartbeat_at = now() - interval '2 minutes'").update();
            scans.recover(Duration.ofMinutes(1));
            assertEquals(expected, api.get("/api/scans/" + scan).get("status").asString());
        }
        assertTrue(api.get("/api/scans/" + scan).get("problem").asString().startsWith("The worker stopped 2 times"));
    }

    @Test
    void removingAnApplicationRemovesItsDataAndLeavesATrace() throws Exception {
        finished(lab);
        assertEquals(204, api.send("DELETE", "/api/applications/" + application, null).statusCode());
        for (String table : List.of("scan", "scan_document", "finding", "map_node", "map_edge")) {
            assertEquals(0, db.sql("select count(*) from " + table).query(Integer.class).single(), table);
        }
        assertEquals("application removed", api.get("/api/audit").get(0).get("action").asString());
        assertTrue(Files.exists(LAB.resolve("pom.xml")));
    }

    @Test
    void folderProblemsAreExplained() throws Exception {
        for (Map.Entry<String, String> bad : Map.of("", "full path", "lab", "full path", folders.resolve("nowhere").toString(), "There is no folder").entrySet()) {
            HttpResponse<String> answer = api.send("POST", "/api/applications", Map.of("folder", bad.getKey()));
            assertEquals(400, answer.statusCode());
            assertTrue(answer.body().contains(bad.getValue()), answer.body());
        }
    }

    @Test
    void otherWebsitesAndStrangersAreKeptOut() throws Exception {
        String path = "/api/applications";
        assertEquals(403, api.send("GET", path, null, "Host", "evil.example").statusCode(), "a name that was pointed at this computer");
        assertEquals(403, api.send("POST", path, Map.of("folder", LAB.toString()), "Origin", "https://evil.example").statusCode());
        assertEquals(403, api.send("POST", path, Map.of("folder", LAB.toString()), "Origin", "null").statusCode());
        assertEquals(403, api.send("GET", path, null, "Origin", "http://localhost:1").statusCode(), "another program on this computer");
        assertEquals(403, api.send("GET", path, null, "Sec-Fetch-Site", "cross-site", "Sec-Fetch-Mode", "navigate").statusCode());
        assertEquals(200, api.send("GET", path, null, "Origin", "http://localhost:" + port, "Sec-Fetch-Site", "same-origin").statusCode());

        assertEquals(403, api.send("POST", "/worker/claim", null).statusCode());
        assertEquals(403, api.send("POST", "/worker/claim", null, WorkerApi.TOKEN, "guess").statusCode());
    }

    private long request() throws Exception {
        return api.post("/api/applications/" + application + "/scans", PLAIN).get("id").asLong();
    }

    private long finished(ScanResult result) throws Exception {
        long scan = request();
        api.worker("/claim", null);
        assertEquals(204, api.worker("/scans/" + scan + "/result", result).statusCode());
        return scan;
    }

    private JsonNode first(long scan, String text) throws Exception {
        String id = api.get("/api/scans/" + scan + "/findings?text=" + text).get("rows").get(0).get("id").asString();
        return api.get("/api/scans/" + scan + "/findings/" + id);
    }

    private static long sum(JsonNode choices) {
        return choices.valueStream().mapToLong(c -> c.get("count").asLong()).sum();
    }
}
