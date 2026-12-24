package io.cryptoatlas.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs the real worker program, as people do. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "atlas.worker.jar=../worker/target/atlas-worker.jar")
@DirtiesContext // stops the worker before its folder is deleted, because Windows keeps a file that is in use
class WorkerTest {

    private static final Path LAB = Path.of("..", "lab").toAbsolutePath().normalize();

    @TempDir
    static Path home;

    @LocalServerPort
    int port;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) throws Exception {
        TestDatabase.register(registry, "worker");
        registry.add("atlas.home", () -> home);
    }

    @Test
    @Timeout(300) // the milestone's promise: the full lab scans and loads in under five minutes
    void scansCancelsAndCarriesOn() throws Exception {
        Api api = new Api(port);
        long id = api.post("/api/applications", Map.of("name", "Fernway", "folder", LAB.toString())).get("id").asLong();

        long cancelled = scan(api, id, List.of());
        while (api.get("/api/scans/" + cancelled).get("status").asString().equals("QUEUED")) {
            Thread.sleep(50);
        }
        assertEquals("CANCELLED", api.post("/api/scans/" + cancelled + "/cancel", null).get("status").asString());

        JsonNode failed = wait(api, scan(api, id, List.of("no-such-file.jfr")));
        assertEquals("FAILED", failed.get("status").asString());
        assertTrue(failed.get("problem").asString().startsWith("There is no recording at"));

        JsonNode done = wait(api, scan(api, id, List.of()));
        assertEquals("DONE", done.get("status").asString(), done.toString());
        assertTrue(done.get("counts").get("findings").asInt() > 100);
        assertTrue(api.get("/api/map").get("nodes").size() > 50);
    }

    private static long scan(Api api, long application, List<String> recordings) throws Exception {
        return api.post("/api/applications/" + application + "/scans", new ScanOptions(false, false, recordings)).get("id").asLong();
    }

    private static JsonNode wait(Api api, long scan) throws Exception {
        while (true) {
            JsonNode now = api.get("/api/scans/" + scan);
            if (!List.of("QUEUED", "RUNNING").contains(now.get("status").asString())) {
                return now;
            }
            Thread.sleep(200);
        }
    }
}
