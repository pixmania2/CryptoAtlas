package io.cryptoatlas.server;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/** Talks to the server the way the web app and the workers do. */
final class Api {

    static {
        System.setProperty("jdk.httpclient.allowRestrictedHeaders", "host");
    }

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String TOKEN = "test-token";

    private final HttpClient http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
    private final String server;

    Api(int port) {
        server = "http://localhost:" + port;
    }

    HttpResponse<String> send(String method, String path, Object body, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(server + path)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (headers.length > 0) {
            request.headers(headers);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    JsonNode get(String path) throws IOException, InterruptedException {
        return ok(send("GET", path, null));
    }

    JsonNode post(String path, Object body) throws IOException, InterruptedException {
        return ok(send("POST", path, body));
    }

    HttpResponse<String> worker(String path, Object body) throws IOException, InterruptedException {
        return send("POST", "/worker" + path, body, WorkerApi.TOKEN, TOKEN);
    }

    private static JsonNode ok(HttpResponse<String> answer) {
        if (answer.statusCode() / 100 != 2) {
            throw new AssertionError(answer.request().uri() + " answered " + answer.statusCode() + ": " + answer.body());
        }
        return JSON.readTree(answer.body());
    }
}
