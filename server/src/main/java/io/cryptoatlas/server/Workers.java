package io.cryptoatlas.server;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.PreDestroy;

/**
 * Starts worker programs and replaces any that stops. A scan therefore cannot take the server down with it, and
 * cancelling one simply ends its worker.
 */
@Component
class Workers {

    private static final Logger LOG = LoggerFactory.getLogger(Workers.class);

    private final Settings settings;
    private final WorkerToken token;
    private final Scans scans;
    private final Fixes fixes;
    private final Replays replays;
    private final Environment environment;
    private final List<Process> running = new ArrayList<>();
    /** Fixes and replays have a worker of their own, because they can take many minutes and scans should not wait for them. */
    private Process fixing;
    private boolean active;

    Workers(Settings settings, WorkerToken token, Scans scans, Fixes fixes, Replays replays, Environment environment) {
        this.settings = settings;
        this.token = token;
        this.scans = scans;
        this.fixes = fixes;
        this.replays = replays;
        this.environment = environment;
    }

    @EventListener(ApplicationReadyEvent.class)
    synchronized void start() {
        if (settings.worker().count() == 0) {
            return;
        }
        if (settings.worker().jar().isBlank() || !Files.exists(Path.of(settings.worker().jar()))) {
            LOG.warn("No worker program at \"{}\", so scans will wait until one is started", settings.worker().jar());
            return;
        }
        active = true;
        check();
    }

    @Scheduled(fixedDelay = 1000)
    synchronized void check() {
        if (!active) {
            return;
        }
        running.removeIf(p -> !p.isAlive());
        try {
            while (running.size() < settings.worker().count()) {
                running.add(launch("scans"));
            }
            if (fixing == null || !fixing.isAlive()) {
                fixing = launch("fixes");
            }
        } catch (IOException e) {
            LOG.error("Could not start a worker", e);
        }
    }

    @Scheduled(fixedDelay = 5000)
    void recover() {
        scans.recover(settings.worker().lease());
        fixes.recover(settings.worker().lease());
        replays.recover(settings.worker().lease());
    }

    private Process launch(String lane) throws IOException {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Path home = settings.home().toAbsolutePath().normalize();
        ProcessBuilder builder = new ProcessBuilder(java, "-XX:+ExitOnOutOfMemoryError", "--sun-misc-unsafe-memory-access=allow",
                "-Datlas.home=" + home, "-jar", settings.worker().jar());
        // Through the environment, because other users of this computer can see a program's arguments.
        builder.environment().put("ATLAS_SERVER", "http://127.0.0.1:" + environment.getProperty("local.server.port"));
        builder.environment().put("ATLAS_WORKER_TOKEN", token.value());
        builder.environment().put("ATLAS_WORKER_LANE", lane);
        Path log = home.resolve("worker.log");
        Files.createDirectories(log.getParent());
        return builder.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile())).start();
    }

    @PreDestroy
    synchronized void stop() {
        active = false;
        List<Process> all = new ArrayList<>(running);
        if (fixing != null) {
            all.add(fixing);
        }
        all.forEach(Process::destroy);
        try {
            for (Process p : all) {
                if (!p.waitFor(5, TimeUnit.SECONDS)) {
                    p.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
