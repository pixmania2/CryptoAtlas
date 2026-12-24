package io.cryptoatlas.server;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * A PostgreSQL that belongs to Crypto Atlas alone, so nothing has to be installed and an existing PostgreSQL is left
 * untouched. It listens on this computer only, on a free port, with a password made up when it is first created.
 */
final class LocalPostgres implements AutoCloseable {

    static final String USER = "atlas";

    private static final Logger LOG = LoggerFactory.getLogger(LocalPostgres.class);
    private static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");

    private final Path programs;
    private final Path data;
    private final Path log;
    private final String password;
    private final int port;
    /** Held while the database is in use, so that a second start cannot stop it for the first. */
    private final FileChannel lock;

    private LocalPostgres(Path programs, Path data, Path log, String password, int port, FileChannel lock) {
        this.programs = programs;
        this.data = data;
        this.log = log;
        this.password = password;
        this.port = port;
        this.lock = lock;
    }

    static LocalPostgres start(Path home) throws IOException {
        if ("root".equals(System.getProperty("user.name")) && !WINDOWS) {
            throw new CannotStart("PostgreSQL does not run as root.",
                    "Start Crypto Atlas as an ordinary user, or set SPRING_DATASOURCE_URL to a database of your own.");
        }
        Files.createDirectories(home);
        FileChannel lock = FileChannel.open(home.resolve("lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            if (lock.tryLock() == null) {
                throw new OverlappingFileLockException();
            }
            return start(home, lock);
        } catch (OverlappingFileLockException e) {
            lock.close();
            throw new CannotStart("Crypto Atlas is already running with the data in " + home + ".",
                    "Use the one that is running, or stop it first.");
        } catch (IOException | RuntimeException e) {
            lock.close();
            throw e;
        }
    }

    private static LocalPostgres start(Path home, FileChannel lock) throws IOException {
        Resource archive = archive();
        // The archive's size changes with its version, so an update is unpacked next to the old one.
        Path programs = home.resolve("postgres-" + archive.contentLength());
        if (!Files.exists(programs)) {
            LOG.info("Unpacking the database program to {}", programs);
            unpack(archive, programs);
        }
        Path data = home.resolve("data");
        Path secret = home.resolve("database-password");
        Path log = home.resolve("database.log");
        if (!Files.exists(data.resolve("PG_VERSION"))) {
            LOG.info("Creating the database in {}", data);
            byte[] random = new byte[24];
            new SecureRandom().nextBytes(random);
            Files.writeString(secret, HexFormat.of().formatHex(random));
            if (!WINDOWS) {
                secret.toFile().setReadable(false, false);
                secret.toFile().setReadable(true, true);
            }
            run(log, 120, programs, "initdb", "-D", data.toString(), "-U", USER, "-A", "scram-sha-256",
                    "--pwfile=" + secret, "-E", "UTF8", "--locale=C");
        }
        String password = Files.readString(secret).strip();

        Integer running = runningPort(programs, data, log);
        if (running != null) {
            LOG.info("The database from an earlier run is still up on port {}", running);
            return new LocalPostgres(programs, data, log, password, running, lock);
        }
        int port = freePort();
        List<String> options = new ArrayList<>(List.of("-p " + port, "-c listen_addresses=127.0.0.1"));
        if (!WINDOWS) {
            options.add("-c unix_socket_directories=");
        }
        run(log, 90, programs, "pg_ctl", "start", "-w", "-t", "60", "-D", data.toString(),
                "-l", home.resolve("database-server.log").toString(), "-o", String.join(" ", options));
        return new LocalPostgres(programs, data, log, password, port, lock);
    }

    String url() {
        return "jdbc:postgresql://127.0.0.1:" + port + "/postgres";
    }

    String password() {
        return password;
    }

    @Override
    public void close() throws IOException {
        try (lock) {
            run(log, 60, programs, "pg_ctl", "stop", "-m", "fast", "-w", "-D", data.toString());
        }
    }

    private static Integer runningPort(Path programs, Path data, Path log) throws IOException {
        Path state = data.resolve("postmaster.pid"); // its fourth line is the port
        if (!Files.exists(state) || execute(log, 30, programs, "pg_ctl", "status", "-D", data.toString()) != 0) {
            return null;
        }
        List<String> lines = Files.readAllLines(state);
        return lines.size() < 4 ? null : Integer.valueOf(lines.get(3).strip());
    }

    private static Resource archive() throws IOException {
        Resource[] found = new PathMatchingResourcePatternResolver().getResources("classpath*:postgres-*.txz");
        if (found.length != 1) {
            throw new CannotStart("This build has no database program for this computer.",
                    "Build it on this computer, or set SPRING_DATASOURCE_URL to a database of your own.");
        }
        return found[0];
    }

    private static void unpack(Resource archive, Path target) throws IOException {
        Path partial = Files.createTempDirectory(target.getParent(), "unpacking-");
        try (InputStream in = archive.getInputStream();
             TarArchiveInputStream tar = new TarArchiveInputStream(new XZCompressorInputStream(new BufferedInputStream(in)))) {
            for (TarArchiveEntry e = tar.getNextEntry(); e != null; e = tar.getNextEntry()) {
                Path file = partial.resolve(e.getName()).normalize();
                if (!file.startsWith(partial)) {
                    throw new IOException("Unexpected path in the database archive: " + e.getName());
                }
                if (e.isDirectory()) {
                    Files.createDirectories(file);
                } else if (e.isSymbolicLink()) {
                    Files.createDirectories(file.getParent());
                    Files.createSymbolicLink(file, Path.of(e.getLinkName()));
                } else {
                    Files.createDirectories(file.getParent());
                    Files.copy(tar, file, StandardCopyOption.REPLACE_EXISTING);
                    if ((e.getMode() & 0100) != 0) {
                        file.toFile().setExecutable(true);
                    }
                }
            }
        }
        try {
            Files.move(partial, target);
        } catch (FileAlreadyExistsException e) {
            LOG.debug("Another start unpacked it first", e);
        }
    }

    private static void run(Path log, int seconds, Path programs, String program, String... arguments) throws IOException {
        int code = execute(log, seconds, programs, program, arguments);
        if (code != 0) {
            throw new IOException(program + " failed with code " + code + ". See " + log);
        }
    }

    private static int execute(Path log, int seconds, Path programs, String program, String... arguments) throws IOException {
        List<String> command = new ArrayList<>(List.of(programs.resolve("bin").resolve(program + (WINDOWS ? ".exe" : "")).toString()));
        command.addAll(List.of(arguments));
        // The output goes to a file, because on Windows the started server would keep a pipe open for ever.
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
        builder.environment().put("LC_ALL", "C");
        Process process = builder.start();
        try {
            if (!process.waitFor(seconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IOException(program + " did not finish within " + seconds + " seconds. See " + log);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new IOException("Interrupted while running " + program, e);
        }
        return process.exitValue();
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
