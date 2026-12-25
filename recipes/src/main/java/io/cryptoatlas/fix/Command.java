package io.cryptoatlas.fix;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Runs a program without a shell and keeps the end of what it prints. */
final class Command {

    private static final int KEPT = 4_000_000;

    record Result(int exit, boolean timedOut, String output) {

        boolean ok() {
            return exit == 0 && !timedOut;
        }

        String tail(int lines) {
            List<String> all = output.lines().toList();
            return String.join("\n", all.subList(Math.max(0, all.size() - lines), all.size()));
        }
    }

    private Command() {
    }

    static Result run(List<String> command, Path folder, Map<String, String> environment, Duration limit) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        if (folder != null) {
            builder.directory(folder.toFile());
        }
        builder.environment().putAll(environment);
        Process process = builder.start();
        process.getOutputStream().close();
        Deque<byte[]> parts = new ArrayDeque<>();
        Thread reader = Thread.ofPlatform().daemon().start(() -> read(process.getInputStream(), parts));
        try {
            boolean done = process.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS);
            if (!done) {
                process.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
            reader.join(Duration.ofSeconds(10));
            ByteArrayOutputStream text = new ByteArrayOutputStream(); // a letter can be split between two parts
            synchronized (parts) {
                parts.forEach(text::writeBytes);
            }
            return new Result(done ? process.exitValue() : -1, !done, text.toString(StandardCharsets.UTF_8));
        } finally {
            process.destroyForcibly();
        }
    }

    private static void read(InputStream in, Deque<byte[]> parts) {
        long size = 0;
        byte[] buffer = new byte[8192];
        try (in) {
            for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
                synchronized (parts) {
                    parts.add(java.util.Arrays.copyOf(buffer, n));
                    size += n;
                    while (size > KEPT) {
                        size -= parts.removeFirst().length;
                    }
                }
            }
        } catch (IOException e) {
            // the program was stopped
        }
    }
}
