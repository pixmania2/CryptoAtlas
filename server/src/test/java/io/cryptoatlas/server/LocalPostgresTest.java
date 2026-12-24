package io.cryptoatlas.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisabledIfSystemProperty(named = "user.name", matches = "root", disabledReason = "PostgreSQL does not run as root")
class LocalPostgresTest {

    @TempDir
    Path home;

    @Test
    void keepsItsDataAcrossRestartsAndAsksForItsPassword() throws Exception {
        Path spaced = home.resolve("a folder with spaces");
        try (LocalPostgres first = LocalPostgres.start(spaced); Connection c = connect(first); Statement s = c.createStatement()) {
            s.execute("create table kept as select 42 as answer");
            assertThrows(SQLException.class, () -> DriverManager.getConnection(first.url(), LocalPostgres.USER, "guess"));
        }
        LocalPostgres second = LocalPostgres.start(spaced);
        try (LocalPostgres again = LocalPostgres.start(spaced)) { // as after a crash that left the database running
            assertEquals(second.url(), again.url());
            try (Connection c = connect(again); Statement s = c.createStatement(); ResultSet r = s.executeQuery("select answer from kept")) {
                assertTrue(r.next());
                assertEquals(42, r.getInt(1));
            }
        }
    }

    private static Connection connect(LocalPostgres postgres) throws SQLException {
        return DriverManager.getConnection(postgres.url(), LocalPostgres.USER, postgres.password());
    }
}
