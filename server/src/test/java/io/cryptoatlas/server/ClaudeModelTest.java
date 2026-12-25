package io.cryptoatlas.server;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.ErrorResponseException;
import tools.jackson.databind.JsonNode;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Talks to a stand-in for the Claude API, so it costs nothing and needs no key. */
class ClaudeModelTest {

    private HttpServer server;
    private volatile String asked;
    private volatile int status = 200;
    private volatile String reason = "end_turn";
    private ClaudeModel model;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v1/messages", exchange -> {
            asked = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
            byte[] answer = (status == 200 ? events() : "{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"no\"}}").getBytes(UTF_8);
            exchange.getResponseHeaders().set("Content-Type", status == 200 ? "text/event-stream" : "application/json");
            exchange.sendResponseHeaders(status, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
        model = new ClaudeModel(AnthropicOkHttpClient.builder().apiKey("test").baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).maxRetries(0).build(), ClaudeModel.NEWEST);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String events() {
        return event("message_start", "\"message\":{\"id\":\"m\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"claude-opus-5-6\",\"content\":[],"
                + "\"stop_reason\":null,\"stop_sequence\":null,\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}")
                + event("content_block_start", "\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}")
                + event("content_block_delta", "\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"MD5 is \"}")
                + event("content_block_delta", "\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"broken.\"}")
                + event("content_block_stop", "\"index\":0")
                + event("message_delta", "\"delta\":{\"stop_reason\":\"" + reason + "\",\"stop_sequence\":null},\"usage\":{\"output_tokens\":5}")
                + event("message_stop", null);
    }

    private static String event(String type, String rest) {
        return "event: " + type + "\ndata: {\"type\":\"" + type + "\"" + (rest == null ? "" : "," + rest) + "}\n\n";
    }

    @Test
    void theQuestionAndTheShapeOfTheAnswerAreSent() {
        assertEquals("MD5 is broken.", model.ask("Be brief.", "What is MD5?", Map.of("type", "object", "additionalProperties", false)));
        JsonNode body = Api.JSON.readTree(asked);
        assertEquals("claude-opus-5-6", body.get("model").asString());
        assertEquals("Be brief.", body.get("system").asString());
        assertEquals("What is MD5?", body.get("messages").get(0).get("content").asString());
        assertEquals("medium", body.get("output_config").get("effort").asString());
        assertEquals("json_schema", body.get("output_config").get("format").get("type").asString());
        assertEquals("object", body.get("output_config").get("format").get("schema").get("type").asString());
        assertEquals("default", body.get("fallbacks").asString());
        assertTrue(body.get("stream").asBoolean());
    }

    @Test
    void anAnswerThatIsNotCompleteIsNotUsed() {
        for (String r : new String[]{"max_tokens", "refusal", "schema_enforcement_failed"}) {
            reason = r;
            assertEquals(502, failure().getStatusCode().value(), r);
        }
        status = 401;
        assertTrue(failure().getBody().getDetail().contains("ANTHROPIC_API_KEY"));
    }

    private ErrorResponseException failure() {
        return assertThrows(ErrorResponseException.class, () -> model.ask("a", "b", null));
    }
}
