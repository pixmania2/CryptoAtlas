package io.cryptoatlas.server;

import io.cryptoatlas.collector.Estate;
import io.cryptoatlas.collector.PolicyFile;
import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.drift.Policy;
import io.cryptoatlas.core.drift.Policy.Exemption;
import io.cryptoatlas.core.drift.Use;
import io.cryptoatlas.server.Applications.Application;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** The policy and the exceptions, as the project's {@code atlas.yaml} has them. */
@Repository
class Rules {

    /** @param uses how much of the newest scan it covers */
    record Exception(String subject, String owner, String reason, LocalDate until, boolean expired, long uses) {
    }

    /** @param problem why the file could not be read, or null */
    record View(Set<Verdict> block, List<String> allow, List<Exception> exceptions, String problem) {
    }

    private final JdbcClient db;
    private final JsonMapper json;
    private final Audit audit;

    Rules(JdbcClient db, JsonMapper json, Audit audit) {
        this.db = db;
        this.json = json;
        this.audit = audit;
    }

    static Policy read(Application application) throws IOException {
        Path file = Path.of(application.folder()).resolve(Estate.FILE);
        return PolicyFile.parse(Files.isRegularFile(file) ? Files.readString(file) : null);
    }

    static View view(Application application, List<Use> now) {
        try {
            Policy policy = read(application);
            LocalDate today = LocalDate.now();
            return new View(policy.block(), policy.allow(), policy.exceptions().stream().map(e -> new Exception(e.subject(), e.owner(), e.reason(), e.until(),
                    e.expired(today), now.stream().filter(u -> policy.blocks(u) && e.covers(u)).count())).toList(), null);
        } catch (IOException e) {
            return new View(Policy.DEFAULT.block(), List.of(), List.of(), e.getMessage());
        }
    }

    /** Writes to the log which exceptions came and went since the scan before. */
    void note(Application application) {
        List<Exemption> now;
        try {
            now = read(application).exceptions();
        } catch (IOException e) {
            audit.write("policy could not be read", application.name(), e.getMessage());
            return;
        }
        List<Exemption> before = db.sql("select exceptions::text from exceptions_seen where application_id = ?").param(application.id()).query(String.class).optional()
                .map(t -> List.of(json.readValue(t, Exemption[].class))).orElse(List.of());
        now.stream().filter(e -> !before.contains(e)).forEach(e -> audit.write("exception added", application.name(), text(e)));
        before.stream().filter(e -> !now.contains(e)).forEach(e -> audit.write("exception removed", application.name(), text(e)));
        db.sql("insert into exceptions_seen (application_id, exceptions) values (?, ?::jsonb) on conflict (application_id) do update set exceptions = excluded.exceptions")
                .params(application.id(), json.writeValueAsString(now)).update();
    }

    private static String text(Exemption e) {
        return e.subject() + ", " + e.owner() + ", until " + e.until() + ": " + e.reason();
    }
}
