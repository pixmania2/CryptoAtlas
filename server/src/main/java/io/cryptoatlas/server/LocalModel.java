package io.cryptoatlas.server;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A model that somebody runs themselves, such as with Ollama. */
final class LocalModel implements LanguageModel {

    private static final URI OLLAMA = URI.create("http://localhost:11434/v1");
    /** A model without a graphics card is slow. */
    private static final Duration PATIENCE = Duration.ofMinutes(10);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String name;
    private final URI url;
    private final JsonMapper json;

    LocalModel(String name, URI url, JsonMapper json) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Set atlas.ai.model to the name of the model, such as one that \"ollama list\" shows.");
        }
        this.name = name;
        this.url = url == null ? OLLAMA : url;
        this.json = json;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String place() {
        return LocalOnlyFilter.isThisComputer(url.getHost()) ? "this computer" : url.getHost();
    }

    @Override
    public String ask(String task, String question, Map<String, Object> shape) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", name);
        body.put("messages", List.of(Map.of("role", "system", "content", task), Map.of("role", "user", "content", question)));
        body.put("stream", false);
        if (shape != null) {
            body.put("response_format", Map.of("type", "json_schema", "json_schema", Map.of("name", "answer", "strict", true, "schema", shape)));
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(url.toString().replaceAll("/+$", "") + "/chat/completions")).timeout(PATIENCE)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        try {
            HttpResponse<String> answer = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (answer.statusCode() != 200) {
                throw Problem.unanswered("The model at " + url + " answered with error " + answer.statusCode() + ". Check that it has a model named " + name + ".");
            }
            JsonNode choice = json.readTree(answer.body()).path("choices").path(0);
            if (!choice.path("message").path("content").isString() || !choice.path("finish_reason").asString("stop").equals("stop")) {
                throw Problem.unanswered("The model did not finish its answer. Nothing was kept.");
            }
            return choice.get("message").get("content").asString();
        } catch (IOException | JacksonException e) {
            throw Problem.unanswered("No model answers at " + url + ". Start it, or change atlas.ai.url.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw Problem.unanswered("The server is stopping.");
        }
    }
}
