package io.cryptoatlas.server;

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
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"atlas.worker.count=0", "atlas.worker.token=" + Api.TOKEN, "atlas.team.hosts=atlas.example.com"})
class TeamTest {

    private static final String PASSWORD = "correct horse battery";

    @TempDir
    static Path folder;

    @LocalServerPort
    int port;
    @Autowired
    JdbcClient db;
    @Autowired
    Accounts accounts;
    Api api;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        TestDatabase.register(registry, "team");
    }

    @BeforeEach
    void nobodyYet() {
        api = new Api(port);
        db.sql("delete from account").update();
        db.sql("delete from application").update();
    }

    @Test
    void withoutAccountsThisComputerMayDoEverythingAndOthersNothing() throws Exception {
        JsonNode session = api.get("/api/session");
        assertFalse(session.get("team").asBoolean());
        assertEquals("ADMIN", session.get("role").asString());
        assertEquals(200, api.send("GET", "/api/applications", null).statusCode());
        assertEquals(401, api.send("GET", "/api/applications", null, "Host", "atlas.example.com").statusCode());
        assertEquals(401, api.send("POST", "/api/accounts", account("eve", "ADMIN"), "Host", "atlas.example.com").statusCode());
        assertEquals(403, api.send("GET", "/api/applications", null, "Host", "evil.example.com").statusCode());
    }

    @Test
    void theFirstAccountTurnsTheLoginOnAndIsSignedIn() throws Exception {
        assertEquals(400, api.send("POST", "/api/accounts", account("vera", "VIEWER")).statusCode());
        assertEquals(400, api.send("POST", "/api/accounts", Map.of("name", "ada", "password", "short", "role", "ADMIN")).statusCode());
        String ada = first();
        assertEquals("ada", get("/api/session", ada).get("name").asString());
        assertEquals(401, api.send("GET", "/api/applications", null).statusCode());
        assertTrue(api.get("/api/session").get("name").isNull());
        assertEquals(200, api.send("GET", "/", null).statusCode(), "the sign-in page itself is open");
        assertEquals(204, api.worker("/claim", null).statusCode(), "workers have their own token");
    }

    @Test
    void aResetEndsEverySessionAndIsWrittenDown() throws Exception {
        String ada = first();
        accounts.reset();
        assertFalse(api.get("/api/session").get("team").asBoolean());
        assertEquals(401, api.send("GET", "/api/applications", null, "Cookie", ada, "Host", "atlas.example.com").statusCode());
        assertEquals("all accounts removed", api.get("/api/audit").get(0).get("action").asString());
    }

    @Test
    void everyRoleMayDoOnlyItsOwnWork() throws Exception {
        String ada = first();
        for (String role : List.of("VIEWER", "EDITOR")) {
            assertEquals(201, api.send("POST", "/api/accounts", account(role, role), "Cookie", ada).statusCode());
        }
        long id = Api.JSON.readTree(api.send("POST", "/api/applications", Map.of("folder", folder.toString()), "Cookie", ada).body()).get("id").asLong();
        String viewer = signIn("viewer");
        String editor = signIn("EDITOR");
        Map<String, Object> scan = Map.of("probe", false, "sourceOnly", true, "recordings", List.of());

        assertEquals(1, get("/api/applications", viewer).size());
        assertEquals(200, api.send("POST", "/api/exposure", null, "Cookie", viewer).statusCode());
        assertEquals(403, api.send("POST", "/api/applications/" + id + "/scans", scan, "Cookie", viewer).statusCode());
        assertEquals(403, api.send("DELETE", "/api/applications/" + id, null, "Cookie", viewer).statusCode());
        assertEquals(403, api.send("PUT", "/api/assumptions", Map.of(), "Cookie", viewer).statusCode());
        assertEquals(403, api.send("GET", "/api/accounts", null, "Cookie", viewer).statusCode());

        assertEquals(202, api.send("POST", "/api/applications/" + id + "/scans", scan, "Cookie", editor).statusCode());
        assertEquals(403, api.send("DELETE", "/api/applications/" + id, null, "Cookie", editor).statusCode());
        assertEquals(403, api.send("POST", "/api/applications", Map.of("folder", folder.toString()), "Cookie", editor).statusCode());
        assertEquals(403, api.send("POST", "/api/accounts", account("eve", "ADMIN"), "Cookie", editor).statusCode());

        JsonNode log = get("/api/audit", viewer);
        assertTrue(log.valueStream().anyMatch(e -> e.get("action").asString().equals("scan requested") && e.get("who").asString().equals("EDITOR")), log.toString());
        assertTrue(log.valueStream().anyMatch(e -> e.get("action").asString().equals("application added") && e.get("who").asString().equals("ada")));
        assertEquals(204, api.send("DELETE", "/api/applications/" + id, null, "Cookie", ada).statusCode());
    }

    @Test
    void aChangeOfRoleOrPasswordCountsAtOnce() throws Exception {
        String ada = first();
        api.send("POST", "/api/accounts", account("bob", "EDITOR"), "Cookie", ada);
        String bob = signIn("bob");
        long id = get("/api/accounts", ada).valueStream().filter(a -> a.get("name").asString().equals("bob")).findFirst().orElseThrow().get("id").asLong();

        assertEquals(204, api.send("PUT", "/api/accounts/" + id, Map.of("role", "VIEWER"), "Cookie", ada).statusCode());
        assertEquals("VIEWER", get("/api/session", bob).get("role").asString());
        assertEquals(204, api.send("PUT", "/api/accounts/" + id, Map.of("password", "another long password"), "Cookie", ada).statusCode());
        assertEquals(401, api.send("GET", "/api/applications", null, "Cookie", bob).statusCode());

        long own = get("/api/accounts", ada).valueStream().filter(a -> a.get("name").asString().equals("ada")).findFirst().orElseThrow().get("id").asLong();
        assertEquals(409, api.send("PUT", "/api/accounts/" + own, Map.of("role", "VIEWER"), "Cookie", ada).statusCode());
        assertEquals(409, api.send("DELETE", "/api/accounts/" + own, null, "Cookie", ada).statusCode());
        assertEquals(204, api.send("DELETE", "/api/session", null, "Cookie", ada).statusCode());
        assertEquals(401, api.send("GET", "/api/applications", null, "Cookie", ada).statusCode());
    }

    @Test
    void guessingAPasswordGetsSlow() throws Exception {
        first();
        for (int i = 0; i < 5; i++) {
            assertEquals(401, api.send("POST", "/api/session", Map.of("name", "Ada", "password", "wrong password " + i)).statusCode());
        }
        assertEquals(429, api.send("POST", "/api/session", Map.of("name", "ada", "password", PASSWORD)).statusCode());
    }

    @Test
    void anAccessTokenCanOnlyRead() throws Exception {
        String ada = first();
        HttpResponse<String> made = api.send("POST", "/api/tokens", Map.of("name", "assistant"), "Cookie", ada);
        String token = "Bearer " + Api.JSON.readTree(made.body()).get("token").asString();
        assertFalse(db.sql("select digest from access_token").query(String.class).single().contains(token.substring(13)));

        assertEquals(200, api.send("GET", "/api/applications", null, "Authorization", token).statusCode());
        assertEquals(403, api.send("POST", "/api/applications", Map.of("folder", folder.toString()), "Authorization", token).statusCode());
        assertEquals(403, api.send("GET", "/api/accounts", null, "Authorization", token).statusCode());
        assertEquals(409, api.send("POST", "/api/tokens", Map.of("name", "more"), "Authorization", token).statusCode());
        assertEquals(401, api.send("GET", "/api/applications", null, "Authorization", token + "0").statusCode());

        long id = get("/api/tokens", ada).get(0).get("id").asLong();
        assertEquals(204, api.send("DELETE", "/api/tokens/" + id, null, "Cookie", ada).statusCode());
        assertEquals(401, api.send("GET", "/api/applications", null, "Authorization", token).statusCode());
    }

    @Test
    void anotherWebsiteCannotUseTheSession() throws Exception {
        String ada = first();
        assertEquals(403, api.send("POST", "/api/applications", Map.of("folder", folder.toString()), "Cookie", ada, "Origin", "https://evil.example.com").statusCode());
        assertEquals(403, api.send("GET", "/api/applications", null, "Cookie", ada, "Sec-Fetch-Site", "cross-site").statusCode());
        assertEquals(201, api.send("POST", "/api/applications", Map.of("folder", folder.toString()), "Cookie", ada,
                "Host", "atlas.example.com", "Origin", "https://atlas.example.com").statusCode());
        HttpResponse<String> in = api.send("POST", "/api/session", Map.of("name", "ada", "password", PASSWORD));
        String cookie = in.headers().firstValue("Set-Cookie").orElseThrow();
        assertTrue(cookie.contains("HttpOnly") && cookie.contains("SameSite=Strict") && cookie.contains("Secure"), cookie);
    }

    static Map<String, String> account(String name, String role) {
        return Map.of("name", name, "password", PASSWORD, "role", role);
    }

    private String first() throws Exception {
        HttpResponse<String> made = api.send("POST", "/api/accounts", account("ada", "ADMIN"));
        assertEquals(201, made.statusCode(), made.body());
        return cookie(made);
    }

    private String signIn(String name) throws Exception {
        HttpResponse<String> in = api.send("POST", "/api/session", Map.of("name", name, "password", PASSWORD));
        assertEquals(200, in.statusCode(), in.body());
        return cookie(in);
    }

    static String cookie(HttpResponse<String> answer) {
        return answer.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    }

    private JsonNode get(String path, String cookie) throws Exception {
        HttpResponse<String> answer = api.send("GET", path, null, "Cookie", cookie);
        assertEquals(200, answer.statusCode(), path + ": " + answer.body());
        return Api.JSON.readTree(answer.body());
    }
}
