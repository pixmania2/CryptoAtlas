package io.cryptoatlas.fix;

import io.cryptoatlas.collector.git.Command;
import io.cryptoatlas.collector.git.Git;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Runs untrusted builds in containers that are thrown away. They get no credentials and none of this computer's
 * environment, see the project read-only, and cannot use the network unless they are the one that fetches libraries.
 */
final class Docker {

    static final String SERVERS_IMAGE = "crypto-atlas-servers:1";
    private static final Duration SHORT = Duration.ofMinutes(1);
    private static final String LABEL = "crypto-atlas.home";
    private static final String USER = "1000:1000";

    /** @param output what the script left in {@code /tmp/out}, copied to this computer */
    record Run(Command.Result result, Path output) {
    }

    private final FixOptions options;
    private volatile String running;
    private volatile boolean stopped;

    Docker(FixOptions options) {
        this.options = options;
    }

    /** @throws IOException with a text for the person when Docker cannot be used */
    void check() throws IOException, InterruptedException {
        Command.Result version;
        try {
            version = docker(SHORT, "version", "--format", "{{.Server.Os}}");
        } catch (IOException e) {
            throw new IOException("Fixes are tested in containers, and Docker is not installed. Install Docker Desktop, start it and try again.", e);
        }
        if (!version.ok()) {
            throw new IOException("Fixes are tested in containers, and Docker is not running. Start Docker Desktop and try again.");
        }
        if (!version.output().strip().endsWith("linux")) {
            throw new IOException("Docker is set to Windows containers. Switch Docker Desktop to Linux containers and try again.");
        }
    }

    /** Removes containers that a run left behind because this program was stopped. */
    void clean() throws IOException, InterruptedException {
        for (String id : docker(SHORT, "ps", "-aq", "--filter", "label=" + label()).output().lines().toList()) {
            docker(SHORT, "rm", "-f", id);
        }
    }

    /** Stops the container of the current step, for a run that is no longer wanted. */
    void stop() {
        stopped = true;
        String name = running;
        if (name != null) {
            try {
                docker(SHORT, "rm", "-f", name);
            } catch (IOException e) {
                // clean() removes it next time
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    void need(String image) throws IOException, InterruptedException {
        if (docker(SHORT, "image", "inspect", image).ok()) {
            return;
        }
        if (image.equals(SERVERS_IMAGE)) {
            Path folder = Files.createTempDirectory(Files.createDirectories(options.home()), "image");
            try {
                Files.writeString(folder.resolve("Dockerfile"), Resources.text("checks/servers.Dockerfile"));
                must(docker(options.limit(), "build", "-q", "-t", image, folder.toString()), "The image with nginx and OpenSSH could not be made");
            } finally {
                Git.delete(folder);
            }
        } else {
            must(docker(options.limit(), "pull", "-q", image), "The image " + image + " could not be downloaded");
        }
    }

    boolean hasVolume(String volume) throws IOException, InterruptedException {
        return docker(SHORT, "volume", "inspect", volume).ok();
    }

    /** Makes the storage for a project's libraries. It is apart from this computer's own Maven repository. */
    void prepare(String volume, String image) throws IOException, InterruptedException {
        must(docker(SHORT, "volume", "create", "--label", label(), volume), "The storage for libraries could not be made");
        must(docker(SHORT, "run", "--rm", "--label", label(), "--network", "none", "--cap-drop", "ALL", "--cap-add", "CHOWN", "--security-opt", "no-new-privileges",
                "--user", "0", "--mount", "type=volume,source=" + volume + ",target=/m2", "--entrypoint", "chown", image, USER, "/m2"), "The storage for libraries could not be prepared");
    }

    /**
     * @param project folder that the script sees as {@code /src}, or null
     * @param scripts folder that it sees as {@code /atlas}
     * @param volume  storage for libraries, or null
     * @param network whether it may use the network
     * @param output  a folder that does not exist yet
     */
    Run run(String image, Path project, Path scripts, String volume, boolean network, Path output, String... command) throws IOException, InterruptedException {
        String name = "crypto-atlas-" + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
        List<String> all = new ArrayList<>(List.of("run", "--name", name, "--label", label(), "--user", USER, "--cap-drop", "ALL",
                "--security-opt", "no-new-privileges", "--pids-limit", "2000", "--memory", options.memoryMegabytes() + "m",
                "--memory-swap", options.memoryMegabytes() + "m", "--cpus", String.valueOf(Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 4)),
                "--env", "HOME=/tmp/home", "--mount", "type=bind,source=" + scripts + ",target=/atlas,readonly"));
        if (project != null) {
            all.addAll(List.of("--mount", "type=bind,source=" + project + ",target=/src,readonly"));
        }
        if (volume != null) {
            all.addAll(List.of("--mount", "type=volume,source=" + volume + ",target=/m2"));
        }
        if (network) {
            all.addAll(options.docker());
        } else {
            all.addAll(List.of("--network", "none"));
        }
        all.addAll(List.of("--entrypoint", "sh", image));
        all.addAll(List.of(command));
        running = name;
        if (stopped) {
            throw new InterruptedException("This run was stopped.");
        }
        try {
            Command.Result result = docker(options.limit(), all.toArray(String[]::new));
            if (docker(SHORT, "cp", name + ":/tmp/out", output.toString()).ok()) {
                return new Run(result, output);
            }
            return new Run(result, Files.createDirectories(output));
        } finally {
            docker(SHORT, "rm", "-f", name);
            running = null;
        }
    }

    String label() {
        return LABEL + "=" + Integer.toHexString(options.home().toString().hashCode());
    }

    private static void must(Command.Result result, String problem) throws IOException {
        if (!result.ok()) {
            throw new IOException(problem + ". Docker said: " + result.tail(5));
        }
    }

    private static Command.Result docker(Duration limit, String... arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("docker"));
        command.addAll(List.of(arguments));
        return Command.run(command, null, Map.of(), limit);
    }
}
