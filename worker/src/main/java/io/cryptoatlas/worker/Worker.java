package io.cryptoatlas.worker;

import io.cryptoatlas.collector.ProjectScan;
import io.cryptoatlas.core.Product;
import io.cryptoatlas.core.model.ScanResult;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Fetches scans from the server, runs them and sends the results back. It is a program of its own so that a scan that
 * needs too much memory, or a harmful project, never touches the server.
 */
public final class Worker {

    private static final Duration PAUSE = Duration.ofMillis(500);
    private static final Duration HEARTBEAT = Duration.ofSeconds(1);
    /** With no answer for this long the server is gone, and a worker without one has no purpose. */
    private static final Duration PATIENCE = Duration.ofSeconds(30);

    record Options(boolean probe, boolean sourceOnly, List<String> recordings) {
    }

    record Job(long scanId, String folder, Options options) {
    }

    record Answer(boolean carryOn) {
    }

    private final URI server;
    private final String token;
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5))
            .proxy(HttpClient.Builder.NO_PROXY).build();
    private volatile String progress = "";

    private Worker(URI server, String token) {
        this.server = server;
        this.token = token;
    }

    public static void main(String[] args) throws InterruptedException {
        String server = System.getenv("ATLAS_SERVER");
        String token = System.getenv("ATLAS_WORKER_TOKEN");
        if (server == null || token == null) {
            System.err.println("Set ATLAS_SERVER and ATLAS_WORKER_TOKEN. The Crypto Atlas server starts its own workers, so this is rarely needed.");
            System.exit(2);
        }
        new Worker(URI.create(server), token).work();
    }

    private void work() throws InterruptedException {
        Instant heard = Instant.now();
        while (true) {
            try {
                HttpResponse<String> answer = post("/worker/claim", "");
                heard = Instant.now();
                if (answer.statusCode() == 200) {
                    run(json.readValue(answer.body(), Job.class));
                    heard = Instant.now();
                    continue;
                }
                if (answer.statusCode() == 401) {
                    log("The server does not know this worker's token");
                    return;
                }
            } catch (IOException e) {
                if (heard.plus(PATIENCE).isBefore(Instant.now())) {
                    log("The server is gone: " + e);
                    return;
                }
            }
            Thread.sleep(PAUSE);
        }
    }

    private void run(Job job) throws IOException, InterruptedException {
        log("Scan " + job.scanId + " of " + job.folder);
        progress = "Reading the project";
        Thread heartbeat = Thread.ofPlatform().daemon().start(() -> heartbeat(job));
        String path = "/worker/scans/" + job.scanId;
        try {
            ScanResult result = scan(job);
            stop(heartbeat); // a stored scan is no longer running, which a heartbeat would take for a cancelled one
            HttpResponse<String> answer = post(path + "/result", json.writeValueAsString(result));
            if (answer.statusCode() != 204) {
                throw new IOException("The server could not store the result (" + answer.statusCode() + ")");
            }
        } catch (IOException | RuntimeException | StackOverflowError e) {
            log("Scan " + job.scanId + " failed");
            e.printStackTrace();
            String text = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            post(path + "/failure", json.writeValueAsString(Map.of("text", text)));
        } finally {
            stop(heartbeat);
        }
    }

    private static void stop(Thread heartbeat) throws InterruptedException {
        heartbeat.interrupt();
        heartbeat.join();
    }

    private ScanResult scan(Job job) throws IOException {
        Path folder = Path.of(job.folder);
        if (!Files.isDirectory(folder)) {
            throw new IOException("There is no folder at " + folder);
        }
        List<Path> recordings = job.options.recordings.stream().map(folder::resolve).toList();
        for (Path recording : recordings) {
            if (!Files.isRegularFile(recording)) {
                throw new IOException("There is no recording at " + recording);
            }
        }
        Path repository = Path.of(System.getProperty("user.home"), ".m2", "repository");
        ProjectScan.Options options = new ProjectScan.Options(List.of(), repository, !job.options.sourceOnly, recordings, job.options.probe);
        return new ProjectScan(options, text -> progress = text).run(folder, Product.VERSION);
    }

    private void heartbeat(Job job) {
        try {
            while (true) {
                try {
                    HttpResponse<String> answer = post("/worker/scans/" + job.scanId + "/progress", json.writeValueAsString(Map.of("text", progress)));
                    if (answer.statusCode() == 200 && !json.readValue(answer.body(), Answer.class).carryOn()) {
                        log("Scan " + job.scanId + " is no longer wanted");
                        Runtime.getRuntime().halt(0); // the server starts a new worker for the next scan
                    }
                } catch (IOException e) {
                    log("No answer to a heartbeat: " + e);
                }
                Thread.sleep(HEARTBEAT);
            }
        } catch (InterruptedException e) {
            // the scan is over
        }
    }

    private HttpResponse<String> post(String path, String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(server.resolve(path)).timeout(Duration.ofMinutes(2))
                .header("Content-Type", "application/json").header("X-Atlas-Worker", token)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void log(String text) {
        System.out.println(Instant.now() + " " + text);
    }
}
