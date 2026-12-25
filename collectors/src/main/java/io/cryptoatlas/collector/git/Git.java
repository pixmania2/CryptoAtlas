package io.cryptoatlas.collector.git;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Runs the installed Git. Never changes the repository it is asked about. */
public final class Git {

    private static final Map<String, String> QUIET = Map.of("GIT_TERMINAL_PROMPT", "0", "GIT_LFS_SKIP_SMUDGE", "1", "GIT_OPTIONAL_LOCKS", "0", "LC_ALL", "C");
    private static final Duration LIMIT = Duration.ofMinutes(10);

    private Git() {
    }

    public static Command.Result run(Path folder, String... arguments) throws IOException, InterruptedException {
        return run(folder, Map.of(), arguments);
    }

    static Command.Result run(Path folder, Map<String, String> environment, String... arguments) throws IOException, InterruptedException {
        // Hooks and helpers are programs that a repository can name, and none of them may run here.
        List<String> command = new ArrayList<>(List.of("git", "-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false", "-c", "log.showSignature=false",
                "-c", "core.longpaths=true", "-c", "core.quotePath=false", "-C", folder.toString()));
        if (!arguments[0].equals("status")) { // the person's own line breaks decide whether their files count as changed
            command.addAll(List.of("-c", "core.autocrlf=false"));
        }
        command.addAll(List.of(arguments));
        Map<String, String> all = new HashMap<>(QUIET);
        all.putAll(environment);
        try {
            return Command.run(command, null, all, LIMIT);
        } catch (IOException e) {
            throw new IOException("Git could not be started. Install it, or add it to the path.", e);
        }
    }

    /** @throws IOException with what Git said, when it failed */
    public static String must(Command.Result result) throws IOException {
        if (!result.ok()) {
            throw new IOException("Git said: " + result.tail(5));
        }
        return result.output();
    }

    /** Copies a repository into a new folder and checks out one commit there. */
    public static void copy(Path repository, Path target, String commit) throws IOException, InterruptedException {
        // Without --local, Git copies its files when it cannot link them, as between two drives.
        must(run(repository, "clone", "-q", "--no-checkout", "--no-tags", repository.toString(), target.toString()));
        must(run(target, "checkout", "-q", "--detach", commit));
    }

    /** Deletes a temporary copy. Git makes some of its files read-only, which Windows takes seriously. */
    public static void delete(Path folder) throws IOException {
        if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (!attrs.isSymbolicLink()) {
                    file.toFile().setWritable(true);
                }
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException e) throws IOException {
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
