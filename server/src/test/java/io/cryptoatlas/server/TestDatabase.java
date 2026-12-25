package io.cryptoatlas.server;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * An empty database for one test class: the same private PostgreSQL that the product starts. Set {@code
 * ATLAS_TEST_DATABASE}, such as {@code jdbc:postgresql://localhost:5432/postgres?user=me}, to create it on a server of
 * your own instead, which is needed when the build runs as root.
 */
final class TestDatabase {

    private static LocalPostgres local;

    private TestDatabase() {
    }

    static synchronized void register(DynamicPropertyRegistry registry, String name) throws IOException, SQLException {
        String server = System.getenv("ATLAS_TEST_DATABASE");
        String user = null;
        String password = null;
        if (server == null) {
            if (local == null) {
                Path folder = Files.createTempDirectory("atlas-test");
                local = LocalPostgres.start(folder);
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    try {
                        local.close();
                        FileSystemUtils.deleteRecursively(folder);
                    } catch (IOException e) {
                        e.printStackTrace();
                    }
                }));
            }
            server = local.url();
            user = LocalPostgres.USER;
            password = local.password();
        }
        String database = "atlas_test_" + name;
        try (Connection c = user == null ? DriverManager.getConnection(server) : DriverManager.getConnection(server, user, password);
             Statement s = c.createStatement()) {
            s.execute("drop database if exists " + database + " with (force)");
            s.execute("create database " + database);
        }
        String url = server.replaceFirst("/\\w+(\\?|$)", "/" + database + "$1");
        registry.add("spring.datasource.url", () -> url);
        if (user != null) {
            String owner = user;
            String secret = password;
            registry.add("spring.datasource.username", () -> owner);
            registry.add("spring.datasource.password", () -> secret);
        }
    }
}
