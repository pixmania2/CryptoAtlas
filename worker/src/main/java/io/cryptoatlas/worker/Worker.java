package io.cryptoatlas.worker;

import io.cryptoatlas.collector.ProjectScan;
import io.cryptoatlas.collector.git.Git;
import io.cryptoatlas.collector.git.GitProject;
import io.cryptoatlas.collector.git.Replay;
import io.cryptoatlas.core.Product;
import io.cryptoatlas.core.drift.Point;
import io.cryptoatlas.core.drift.Revision;
import io.cryptoatlas.core.model.ScanResult;
import io.cryptoatlas.fix.Draft;
import io.cryptoatlas.fix.FixLab;
import io.cryptoatlas.fix.FixOptions;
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
import java.util.concurrent.Callable;

/**
 * Fetches scans, fixes or replays from the server, runs them and sends the results back. It is a program of its own so that a scan that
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

    /** @param draft a change that a language model wrote, or null to use a recipe */
    record FixJob(long fixId, String folder, String findingId, String home, Draft draft) {
    }

    record ReplayJob(long replayId, String folder, Replay.Steps steps, int most, String home) {
    }

    record Walked(int position, Point point) {
    }

    /**
     * One job, whatever its kind.
     *
     * @param path where its progress and result go
     * @param stop ends what the job started outside this program
     */
    private record Work(String name, String path, Callable<Object> task, Runnable stop) {
    }

    record Answer(boolean carryOn) {
    }

    private final URI server;
    private final String token;
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5))
            .proxy(HttpClient.Builder.NO_PROXY).build();
    private final boolean longJobs;
    private volatile String progress = "";

    private Worker(URI server, String token, boolean longJobs) {
        this.server = server;
        this.token = token;
        this.longJobs = longJobs;
    }

    public static void main(String[] args) throws InterruptedException {
        String server = System.getenv("ATLAS_SERVER");
        String token = System.getenv("ATLAS_WORKER_TOKEN");
        if (server == null || token == null) {
            System.err.println("Set ATLAS_SERVER and ATLAS_WORKER_TOKEN. The Crypto Atlas server starts its own workers, so this is rarely needed.");
            System.exit(2);
        }
        new Worker(URI.create(server), token, "fixes".equals(System.getenv("ATLAS_WORKER_LANE"))).work();
    }

    private void work() throws InterruptedException {
        Instant heard = Instant.now();
        while (true) {
            try {
                HttpResponse<String> answer = post(longJobs ? "/worker/fixes/claim" : "/worker/claim", "");
                boolean replay = longJobs && answer.statusCode() == 204;
                if (replay) {
                    answer = post("/worker/replays/claim", "");
                }
                heard = Instant.now();
                if (answer.statusCode() == 200) {
                    run(replay ? replay(json.readValue(answer.body(), ReplayJob.class))
                            : longJobs ? fix(json.readValue(answer.body(), FixJob.class)) : scan(json.readValue(answer.body(), Job.class)));
                    heard = Instant.now();
                    continue;
                }
                if (answer.statusCode() == 403) {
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

    private void run(Work work) throws IOException, InterruptedException {
        log(work.name);
        progress = "Reading the project";
        Thread heartbeat = Thread.ofPlatform().daemon().start(() -> heartbeat(work));
        try {
            Object result = work.task.call();
            stop(heartbeat); // a stored result is no longer running, which a heartbeat would take for a cancelled job
            HttpResponse<String> answer = post(work.path + "/result", json.writeValueAsString(result));
            if (answer.statusCode() != 204) {
                throw new IOException("The server could not store the result (" + answer.statusCode() + ")");
            }
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception | StackOverflowError e) {
            log(work.name + " failed");
            e.printStackTrace();
            String text = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            post(work.path + "/failure", json.writeValueAsString(Map.of("text", text)));
        } finally {
            stop(heartbeat);
        }
    }

    private Work scan(Job job) {
        return new Work("Scan " + job.scanId + " of " + job.folder, "/worker/scans/" + job.scanId, () -> result(job), () -> { });
    }

    private Work fix(FixJob job) {
        FixLab lab = new FixLab(FixOptions.fromEnvironment(Path.of(job.home)), text -> progress = text);
        return new Work("Fix " + job.fixId + " in " + job.folder, "/worker/fixes/" + job.fixId, () -> {
            lab.clean(); // only one worker does fixes, so whatever is still there was left behind
            return lab.run(Path.of(job.folder), job.findingId, job.draft);
        }, lab::stop);
    }

    private Work replay(ReplayJob job) {
        String path = "/worker/replays/" + job.replayId;
        return new Work("Replay " + job.replayId + " of " + job.folder, path, () -> {
            Path home = Path.of(job.home);
            Git.delete(home); // only one worker does replays, so whatever is still there was left behind
            Path libraries = Path.of(System.getProperty("user.home"), ".m2", "repository");
            Replay replay = new Replay(GitProject.open(Path.of(job.folder)), libraries, home);
            List<Revision> revisions = replay.choose(job.steps, job.most);
            progress = "Reading 1 of " + revisions.size() + ", " + revisions.getFirst().name();
            replay.run(revisions, (point, number, total) -> {
                if (number < total) {
                    progress = "Reading " + (number + 1) + " of " + total + ", " + revisions.get(number).name();
                }
                try {
                    HttpResponse<String> answer = post(path + "/points", json.writeValueAsString(new Walked(number - 1, point)));
                    if (answer.statusCode() != 200) {
                        throw new IOException("The server could not store a moment (" + answer.statusCode() + ")");
                    }
                    return json.readValue(answer.body(), Answer.class).carryOn();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            });
            return Map.of();
        }, () -> { });
    }

    private static void stop(Thread heartbeat) throws InterruptedException {
        heartbeat.interrupt();
        heartbeat.join();
    }

    private ScanResult result(Job job) throws IOException {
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

    private void heartbeat(Work work) {
        try {
            while (true) {
                try {
                    HttpResponse<String> answer = post(work.path + "/progress", json.writeValueAsString(Map.of("text", progress)));
                    if (answer.statusCode() == 200 && !json.readValue(answer.body(), Answer.class).carryOn()) {
                        log(work.name + " is no longer wanted");
                        work.stop.run();
                        Runtime.getRuntime().halt(0); // the server starts a new worker for the next job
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
