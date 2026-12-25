package io.cryptoatlas.cli;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpCommandTest {

    @Test
    void linesArePassedOnAndEveryRequestGetsOneLineBack() throws Exception {
        List<String> seen = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/mcp", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
            var headers = exchange.getRequestHeaders();
            seen.add(headers.getFirst("Authorization") + " " + headers.getFirst("Mcp-Method") + " " + headers.getFirst("Mcp-Name"));
            byte[] answer = (body.contains("secret") ? "no" : body.contains("\"id\"") ? "{\n  \"jsonrpc\": \"2.0\", \"id\": 1, \"result\": \"grün\"\n}" : "").getBytes(UTF_8);
            exchange.sendResponseHeaders(body.contains("secret") ? 401 : answer.length == 0 ? 202 : 200, answer.length == 0 ? -1 : answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
        URI address = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        List<String> out;
        try {
            out = talk(address, """
                    {"jsonrpc":"2.0","id":1,"method":"initialize"}
                    {"jsonrpc":"2.0","method":"notifications/initialized"}

                    {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"get_plan","_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28"}}}
                    {"jsonrpc":"2.0","id":3,"method":"secret"}
                    not json
                    """);
        } finally {
            server.stop(0);
        }
        assertEquals(List.of("Bearer t0 null null", "Bearer t0 null null", "Bearer t0 tools/call get_plan", "Bearer t0 null null"), seen);
        assertEquals(4, out.size(), out.toString());
        assertEquals("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"grün\"}", out.getFirst());
        assertTrue(out.get(2).contains("\"id\":3") && out.get(2).contains("ATLAS_TOKEN"), out.get(2));
        assertTrue(out.get(3).contains("-32700"));

        assertTrue(talk(address, "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"ping\"}").getFirst().contains("Start the server first"));
    }

    private static List<String> talk(URI server, String lines) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        McpCommand.run(server, "t0", new ByteArrayInputStream(lines.getBytes(UTF_8)), new PrintStream(out, true, UTF_8));
        return out.toString(UTF_8).lines().toList();
    }
}
