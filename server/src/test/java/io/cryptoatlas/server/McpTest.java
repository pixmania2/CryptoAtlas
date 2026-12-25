package io.cryptoatlas.server;

import io.cryptoatlas.collector.ProjectScan;
import io.cryptoatlas.core.model.ScanResult;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"atlas.worker.count=0", "atlas.worker.token=" + Api.TOKEN})
class McpTest {

    private static final Path SHOP = Path.of("..", "lab", "checkout-web").toAbsolutePath().normalize();
    private static ScanResult result;

    @LocalServerPort
    int port;
    @Autowired
    JdbcClient db;
    Api api;
    long application;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        TestDatabase.register(registry, "mcp");
    }

    @BeforeAll
    static void scan() throws Exception {
        result = new ProjectScan(new ProjectScan.Options(List.of(), Path.of("missing"), false, List.of(), false), m -> { }).run(SHOP, "test");
    }

    @BeforeEach
    void oneScannedApplication() throws Exception {
        api = new Api(port);
        db.sql("delete from account").update();
        db.sql("delete from application").update();
        application = api.post("/api/applications", Map.of("name", "Checkout", "folder", SHOP.toString())).get("id").asLong();
        scanIt();
    }

    private void scanIt() throws Exception {
        long scan = api.post("/api/applications/" + application + "/scans", new ScanOptions(false, true, List.of())).get("id").asLong();
        api.worker("/claim", null);
        assertEquals(204, api.worker("/scans/" + scan + "/result", result).statusCode());
    }

    @Test
    void everyToolAnswersInBothVersionsOfTheProtocol() throws Exception {
        scanIt();
        String finding = result.findings().getFirst().id();
        Map<String, Map<String, Object>> calls = Map.of(
                "list_applications", Map.of(),
                "search_findings", Map.of("application", application, "text", "md5"),
                "get_finding", Map.of("application", application, "finding", finding),
                "get_coverage", Map.of("application", application),
                "get_exposure", Map.of("qDay", 2031),
                "get_plan", Map.of("application", application, "daysPerMonth", 10),
                "get_changes", Map.of("application", application));
        JsonNode tools = modern("tools/list", Map.of(), 200).get("result").get("tools");
        assertEquals(calls.keySet(), new HashSet<>(tools.valueStream().map(t -> t.get("name").asString()).toList()));
        assertTrue(tools.valueStream().allMatch(t -> t.get("annotations").get("readOnlyHint").asBoolean()));

        for (var call : calls.entrySet()) {
            Map<String, Object> params = Map.of("name", call.getKey(), "arguments", call.getValue());
            JsonNode now = modern("tools/call", params, 200).get("result");
            assertFalse(now.get("isError").asBoolean(), call.getKey() + ": " + now);
            assertEquals("complete", now.get("resultType").asString());
            JsonNode before = earlier("tools/call", params).get("result");
            assertEquals(now.get("structuredContent"), before.get("structuredContent"), call.getKey());
            assertEquals(Api.JSON.readTree(before.get("content").get(0).get("text").asString()), before.get("structuredContent"));
            assertFalse(before.has("resultType"));
        }

        assertEquals("Checkout", tool("list_applications", Map.of()).get("applications").get(0).get("name").asString());
        assertEquals(finding, tool("get_finding", calls.get("get_finding")).get("answer").get("finding").get("id").asString());
        assertEquals(2031, tool("get_exposure", calls.get("get_exposure")).get("assumptions").get("qDay").asInt());
        JsonNode page = tool("search_findings", Map.of("application", application, "verdict", "QUANTUM", "limit", 1)).get("answer");
        assertEquals(1, page.get("findings").size());
        assertEquals("QUANTUM", page.get("findings").get(0).get("verdict").asString());
        assertTrue(page.get("total").asInt() > 1);
        assertEquals(0, tool("get_changes", calls.get("get_changes")).get("totals").get("added").asInt());
    }

    @Test
    void mistakesInACallAreExplainedToTheAssistant() throws Exception {
        for (Map<String, Object> arguments : List.<Map<String, Object>>of(Map.of(), Map.of("application", 0), Map.of("application", application))) {
            JsonNode answer = earlier("tools/call", Map.of("name", "get_finding", "arguments", arguments)).get("result");
            assertTrue(answer.get("isError").asBoolean());
            assertFalse(answer.get("content").get(0).get("text").asString().isBlank());
        }
        assertTrue(earlier("tools/call", Map.of("name", "get_plan", "arguments", Map.of("daysPerMonth", 0))).get("result").get("isError").asBoolean());
        assertEquals(-32602, earlier("tools/call", Map.of("name", "delete_application")).get("error").get("code").asInt());
    }

    @Test
    void theNewProtocolChecksItsHeaders() throws Exception {
        JsonNode hello = modern("server/discover", Map.of(), 200).get("result");
        assertEquals("2026-07-28", hello.get("supportedVersions").get(0).asString());
        assertEquals("crypto-atlas", hello.get("_meta").get("io.modelcontextprotocol/serverInfo").get("name").asString());
        assertEquals(-32601, modern("resources/list", Map.of(), 404).get("error").get("code").asInt());

        Object list = message(1, "tools/list", withVersion(Map.of(), "2026-07-28"));
        assertEquals(-32020, refused(list, "MCP-Protocol-Version", "2025-11-25"));
        assertEquals(-32020, refused(list, "MCP-Protocol-Version", "2026-07-28"));
        assertEquals(-32020, refused(list, "MCP-Protocol-Version", "2026-07-28", "Mcp-Method", "tools/call"));
        assertEquals(-32020, refused(message(1, "tools/call", withVersion(Map.of("name", "list_applications"), "2026-07-28")),
                "MCP-Protocol-Version", "2026-07-28", "Mcp-Method", "tools/call", "Mcp-Name", "get_plan"));
        assertEquals(-32022, refused(message(1, "tools/list", withVersion(Map.of(), "2099-01-01")), "MCP-Protocol-Version", "2099-01-01", "Mcp-Method", "tools/list"));
        assertEquals(200, api.send("POST", "/mcp", message(1, "tools/call", withVersion(Map.of("name", "list_applications"), "2026-07-28")),
                "MCP-Protocol-Version", "2026-07-28", "Mcp-Method", "tools/call", "Mcp-Name", "=?base64?bGlzdF9hcHBsaWNhdGlvbnM=?=").statusCode());
    }

    @Test
    void anEarlierClientSaysHelloFirst() throws Exception {
        JsonNode hello = earlier("initialize", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of())).get("result");
        assertEquals("2025-06-18", hello.get("protocolVersion").asString());
        assertEquals("2025-11-25", earlier("initialize", Map.of("protocolVersion", "1.0")).get("result").get("protocolVersion").asString());
        HttpResponse<String> noted = api.send("POST", "/mcp", Map.of("jsonrpc", "2.0", "method", "notifications/initialized"));
        assertEquals(202, noted.statusCode());
        assertEquals("", noted.body());
        assertTrue(earlier("ping", Map.of()).get("result").isEmpty());
        assertEquals(405, api.send("GET", "/mcp", null).statusCode());
        assertEquals(400, api.send("POST", "/mcp", List.of()).statusCode());
        assertEquals(403, api.send("POST", "/mcp", message(1, "ping", Map.of()), "Origin", "https://evil.example.com").statusCode());
    }

    @Test
    void inATeamItNeedsAnAccessTokenThatCanOnlyRead() throws Exception {
        String ada = TeamTest.cookie(api.send("POST", "/api/accounts", TeamTest.account("ada", "ADMIN")));
        assertEquals(401, api.send("POST", "/mcp", message(1, "ping", Map.of())).statusCode());
        String token = Api.JSON.readTree(api.send("POST", "/api/tokens", Map.of("name", "assistant"), "Cookie", ada).body()).get("token").asString();
        HttpResponse<String> answer = api.send("POST", "/mcp", message(1, "tools/call", Map.of("name", "list_applications")), "Authorization", "Bearer " + token);
        assertEquals(200, answer.statusCode(), answer.body());
        assertTrue(answer.body().contains("Checkout"));
        assertEquals(403, api.send("DELETE", "/api/applications/" + application, null, "Authorization", "Bearer " + token).statusCode());
    }

    private JsonNode tool(String name, Map<String, Object> arguments) throws Exception {
        return earlier("tools/call", Map.of("name", name, "arguments", arguments)).get("result").get("structuredContent");
    }

    private JsonNode earlier(String method, Map<String, Object> params) throws Exception {
        return api.post("/mcp", message("a", method, params));
    }

    private JsonNode modern(String method, Map<String, Object> params, int expected) throws Exception {
        List<String> headers = new ArrayList<>(List.of("MCP-Protocol-Version", "2026-07-28", "Mcp-Method", method));
        if (params.containsKey("name")) {
            headers.addAll(List.of("Mcp-Name", params.get("name").toString()));
        }
        HttpResponse<String> answer = api.send("POST", "/mcp", message(7, method, withVersion(params, "2026-07-28")), headers.toArray(String[]::new));
        assertEquals(expected, answer.statusCode(), answer.body());
        JsonNode body = Api.JSON.readTree(answer.body());
        assertEquals(7, body.get("id").asInt());
        return body;
    }

    private int refused(Object message, String... headers) throws Exception {
        HttpResponse<String> answer = api.send("POST", "/mcp", message, headers);
        assertEquals(400, answer.statusCode(), answer.body());
        return Api.JSON.readTree(answer.body()).get("error").get("code").asInt();
    }

    private static Map<String, Object> message(Object id, String method, Map<String, Object> params) {
        return Map.of("jsonrpc", "2.0", "id", id, "method", method, "params", params);
    }

    private static Map<String, Object> withVersion(Map<String, Object> params, String version) {
        Map<String, Object> all = new HashMap<>(params);
        all.put("_meta", Map.of("io.modelcontextprotocol/protocolVersion", version, "io.modelcontextprotocol/clientCapabilities", Map.of()));
        return all;
    }
}
