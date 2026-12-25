package io.cryptoatlas.cli;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Callable;

/** Many assistants can only start a program and talk to it line by line. This passes the lines on to the server. */
@Command(name = "mcp", mixinStandardHelpOptions = true,
        description = "Connects an AI assistant to a running Crypto Atlas server, for assistants that start a program instead of opening an address. It can only read.")
final class McpCommand implements Callable<Integer> {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Option(names = "--server", paramLabel = "URL", defaultValue = "http://localhost:8787", description = "Where the server is. Default: ${DEFAULT-VALUE}")
    private URI server;

    @Override
    public Integer call() throws IOException, InterruptedException {
        run(server, System.getenv("ATLAS_TOKEN"), System.in, new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        return 0;
    }

    /** @param token an access token, needed when people have to sign in; it comes from ATLAS_TOKEN, because others can see a program's arguments */
    static void run(URI server, String token, InputStream in, PrintStream out) throws IOException, InterruptedException {
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
            BufferedReader lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                if (!line.isBlank()) {
                    String answer = pass(http, server.resolve("/mcp"), token, line);
                    if (answer != null) {
                        out.println(answer);
                    }
                }
            }
        }
    }

    private static String pass(HttpClient http, URI address, String token, String line) throws InterruptedException {
        JsonNode message;
        try {
            message = JSON.readTree(line);
        } catch (JsonProcessingException e) {
            return error(null, -32700, "This is not JSON");
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(address).timeout(Duration.ofMinutes(2))
                .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(line));
        // Over HTTP some of the message is repeated in headers.
        JsonNode params = message.path("params");
        JsonNode version = params.path("_meta").path("io.modelcontextprotocol/protocolVersion");
        if (version.asText("").matches("[\\w.-]+") && message.path("method").asText("").matches("[\\w/.-]+")) {
            request.header("MCP-Protocol-Version", version.asText()).header("Mcp-Method", message.get("method").asText());
            if (params.path("name").asText("").matches("[\\w.-]+")) {
                request.header("Mcp-Name", params.get("name").asText());
            }
        }
        if (token != null && !token.isBlank()) {
            request.header("Authorization", "Bearer " + token.strip());
        }
        JsonNode id = message.get("id");
        try {
            HttpResponse<String> answer = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (id == null) {
                return null; // nobody waits for an answer to a notification
            }
            if (answer.statusCode() == 401 || answer.statusCode() == 403) {
                return error(id, -32000, "Crypto Atlas did not let this program in. Make an access token on its Team page and set it as ATLAS_TOKEN.");
            }
            JsonNode body = JSON.readTree(answer.body());
            return body.has("jsonrpc") ? body.toString() : error(id, -32000, "The server at " + address + " answered with status " + answer.statusCode());
        } catch (IOException e) {
            return id == null ? null : error(id, -32000, "Crypto Atlas does not answer at " + address + ". Start the server first.");
        }
    }

    private static String error(JsonNode id, int code, String text) {
        ObjectNode all = JSON.createObjectNode().put("jsonrpc", "2.0");
        all.set("id", id);
        all.putObject("error").put("code", code).put("message", text);
        return all.toString();
    }
}
