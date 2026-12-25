package io.cryptoatlas.server;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.drift.Use;
import io.cryptoatlas.core.map.CryptoMap;
import io.cryptoatlas.core.map.MapBuilder;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Component;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.ScanResult;
import io.cryptoatlas.server.Applications.Application;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** Scans, both as jobs waiting for a worker and as finished snapshots. */
@Repository
class Scans {

    /** How often a scan is given to a worker before it is called failed. */
    private static final int ATTEMPTS = 2;

    enum Status {
        QUEUED, RUNNING, DONE, FAILED, CANCELLED
    }

    /**
     * @param verdicts  how many findings there are of each {@link Verdict}, in code that is not a test
     * @param tests     findings in test code only
     * @param conflicts places where two kinds of evidence disagree
     * @param seen      findings that a recording shows; null when there was no recording
     */
    record Counts(int findings, Map<Verdict, Integer> verdicts, int tests, int parts, int conflicts, Integer seen) {
    }

    record Scan(long id, long applicationId, Status status, ScanOptions options, String progress, String problem,
                OffsetDateTime requestedAt, OffsetDateTime startedAt, OffsetDateTime finishedAt, String toolVersion, Counts counts) {
        /** From the request until the result was stored, so it includes any waiting. */
        @JsonProperty
        public Double seconds() {
            return finishedAt == null ? null : ChronoUnit.MILLIS.between(requestedAt, finishedAt) / 1000.0;
        }
    }

    /** Work for a worker. */
    record Job(long scanId, String folder, ScanOptions options) {
    }

    private static final String COLUMNS = "id, application_id, status, options, progress, problem, requested_at, started_at, "
            + "finished_at, tool_version, counts";

    private final JdbcClient db;
    private final JdbcTemplate batches;
    private final JsonMapper json;
    private final Applications applications;
    private final Audit audit;
    private final Rules rules;

    Scans(JdbcClient db, JdbcTemplate batches, JsonMapper json, Applications applications, Audit audit, Rules rules) {
        this.db = db;
        this.batches = batches;
        this.json = json;
        this.applications = applications;
        this.audit = audit;
        this.rules = rules;
    }

    // ---------------------------------------------------------------- asking for scans

    @Transactional
    Scan request(long applicationId, ScanOptions options) {
        Application application = applications.get(applicationId);
        try {
            Scan scan = db.sql("insert into scan (application_id, status, options) values (?, 'QUEUED', ?::jsonb) returning " + COLUMNS)
                    .params(applicationId, json.writeValueAsString(options)).query(this::scan).single();
            audit.write("scan requested", application.name(), "scan " + scan.id + (options.probe() ? ", with its servers contacted" : ""));
            return scan;
        } catch (DuplicateKeyException e) {
            throw Problem.conflict(application.name() + " is already being scanned.");
        }
    }

    @Transactional
    Scan cancel(long id) {
        int changed = db.sql("update scan set status = 'CANCELLED', finished_at = now(), progress = '' "
                + "where id = ? and status in ('QUEUED', 'RUNNING')").param(id).update();
        Scan scan = get(id);
        if (changed == 1) {
            audit.write("scan cancelled", applications.get(scan.applicationId).name(), "scan " + id);
        }
        return scan;
    }

    // ---------------------------------------------------------------- workers

    /** Hands the oldest waiting scan to exactly one worker, however many ask at once. */
    @Transactional
    Optional<Job> claim() {
        return db.sql("""
                update scan set status = 'RUNNING', attempts = attempts + 1, started_at = now(), heartbeat_at = now(), progress = 'Starting'
                from application a
                where scan.application_id = a.id
                  and scan.id = (select id from scan where status = 'QUEUED' order by id limit 1 for update skip locked)
                returning scan.id, a.folder, scan.options""")
                .query((row, n) -> new Job(row.getLong(1), row.getString(2), json.readValue(row.getString(3), ScanOptions.class))).optional();
    }

    /** @return whether the worker should carry on; false once the scan was cancelled or given to another worker */
    boolean progress(long id, String text) {
        return db.sql("update scan set heartbeat_at = now(), progress = ? where id = ? and status = 'RUNNING'").params(text, id).update() == 1;
    }

    @Transactional
    void fail(long id, String problem) {
        if (db.sql("update scan set status = 'FAILED', problem = ?, finished_at = now(), progress = '' where id = ? and status = 'RUNNING'")
                .params(problem, id).update() == 1) {
            audit.write("scan failed", applications.get(get(id).applicationId).name(), "scan " + id + ": " + problem);
        }
    }

    /** Puts scans back in the queue when their worker went silent. A scan that stops workers twice is given up on. */
    @Transactional
    void recover(java.time.Duration lease) {
        List<Long> silent = db.sql("select id from scan where status = 'RUNNING' and heartbeat_at < now() - make_interval(secs => ?) for update skip locked")
                .param((double) lease.toSeconds()).query(Long.class).list();
        for (long id : silent) {
            if (db.sql("update scan set status = 'QUEUED', progress = 'Waiting for another try' where id = ? and attempts < ?")
                    .params(id, ATTEMPTS).update() == 0) {
                fail(id, "The worker stopped " + ATTEMPTS + " times during this scan. The project may need more memory than the worker has.");
            }
        }
    }

    // ---------------------------------------------------------------- results

    @Transactional
    void finish(long id, ScanResult result) {
        // Taking the row first keeps a cancelled scan cancelled, even when its result arrives late.
        Optional<Long> application = db.sql("select application_id from scan where id = ? and status = 'RUNNING' for update")
                .param(id).query(Long.class).optional();
        if (application.isEmpty()) {
            return;
        }
        db.sql("insert into scan_document (scan_id, result) values (?, ?::jsonb)").params(id, json.writeValueAsString(result)).update();
        findings(id, result);
        map(id, MapBuilder.build(result, String.valueOf(id)));
        Counts counts = count(result);
        db.sql("""
                update scan set status = 'DONE', progress = '', finished_at = now(), tool_version = ?, counts = ?::jsonb,
                    coverage = ?::jsonb, conflicts = ?::jsonb where id = ?""")
                .params(result.toolVersion(), json.writeValueAsString(counts), json.writeValueAsString(result.coverage()),
                        json.writeValueAsString(result.conflicts()), id).update();
        audit.write("scan finished", applications.get(application.get()).name(), "scan " + id + ", " + counts.findings + " uses of cryptography");
        rules.note(applications.get(application.get()));
    }

    private static Counts count(ScanResult result) {
        List<Finding> own = result.findings().stream().filter(f -> f.context() == CodeContext.PRODUCTION).toList();
        Map<Verdict, Integer> verdicts = new TreeMap<>();
        for (Verdict v : Verdict.values()) {
            verdicts.put(v, (int) own.stream().filter(f -> f.algorithm().verdict() == v).count());
        }
        boolean recorded = own.stream().anyMatch(f -> f.seenRunning() != null);
        return new Counts(own.size(), verdicts, result.findings().size() - own.size(), result.components().size(), result.conflicts().size(),
                recorded ? (int) own.stream().filter(f -> Boolean.TRUE.equals(f.seenRunning())).count() : null);
    }

    private void findings(long id, ScanResult result) {
        List<Object[]> rows = new ArrayList<>();
        for (Finding f : result.findings()) {
            Component part = MapBuilder.owner(result.components(), f.location());
            rows.add(new Object[]{id, f.id(), rows.size(), f.algorithm().displayName(), f.algorithm().family(),
                    f.algorithm().primitive().cycloneDx(), f.algorithm().verdict().name(), f.evidence().name(), f.resolution().name(),
                    f.context().name(), part == null ? "" : part.name(), f.api(), f.rawValue(), f.location().path(), f.location().line(),
                    f.location().symbol(), f.reachable(), f.seenRunning()});
        }
        batches.batchUpdate("""
                insert into finding (scan_id, id, position, algorithm, family, primitive, verdict, evidence, resolution, context, part,
                    api, raw_value, path, line, symbol, reachable, seen_running)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", rows);
    }

    private void map(long id, CryptoMap map) {
        batches.batchUpdate("insert into map_node (scan_id, key, kind, label, detail, verdict, findings) values (?, ?, ?, ?, ?, ?, ?)",
                map.nodes(), 500, (st, n) -> {
                    st.setLong(1, id);
                    st.setString(2, n.key());
                    st.setString(3, n.kind().name());
                    st.setString(4, n.label());
                    st.setString(5, n.detail());
                    st.setString(6, n.verdict() == null ? null : n.verdict().name());
                    st.setArray(7, texts(st.getConnection(), n.findings()));
                });
        batches.batchUpdate("insert into map_edge (scan_id, source, target, link, findings) values (?, ?, ?, ?, ?)",
                map.edges(), 500, (st, e) -> {
                    st.setLong(1, id);
                    st.setString(2, e.from());
                    st.setString(3, e.to());
                    st.setString(4, e.link().name());
                    st.setArray(5, texts(st.getConnection(), e.findings()));
                });
    }

    private static java.sql.Array texts(Connection connection, List<String> values) throws SQLException {
        return connection.createArrayOf("text", values.toArray());
    }

    // ---------------------------------------------------------------- reading

    Scan get(long id) {
        return db.sql("select " + COLUMNS + " from scan where id = ?").param(id).query(this::scan).optional()
                .orElseThrow(() -> Problem.missing("scan"));
    }

    List<Scan> of(long applicationId) {
        return db.sql("select " + COLUMNS + " from scan where application_id = ? order by id desc limit 50").param(applicationId)
                .query(this::scan).list();
    }

    /** The newest finished scans, oldest first. */
    List<Scan> finished(long applicationId) {
        return db.sql("select " + COLUMNS + " from scan where application_id = ? and status = 'DONE' order by id desc limit 60").param(applicationId)
                .query(this::scan).list().reversed();
    }

    /** What a finished scan found in code that is not a test. */
    List<Use> uses(long id) {
        return db.sql("select id, algorithm, verdict, api, path, line, symbol from finding where scan_id = ? and context = 'PRODUCTION' order by position").param(id)
                .query((row, n) -> new Use(row.getString(1), row.getString(2), Verdict.valueOf(row.getString(3)), row.getString(4), row.getString(5),
                        row.getInt(6), row.getString(7))).list();
    }

    /** The newest finished scan of each application, or of one of them. */
    List<Scan> latest(Long applicationId) {
        return db.sql("select distinct on (application_id) " + COLUMNS + " from scan where status = 'DONE' "
                        + "and (?::bigint is null or application_id = ?::bigint) order by application_id, id desc")
                .params(applicationId, applicationId).query(this::scan).list();
    }

    ScanResult result(long id) {
        return db.sql("select result from scan_document where scan_id = ?").param(id)
                .query((row, n) -> json.readValue(row.getString(1), ScanResult.class)).optional()
                .orElseThrow(() -> Problem.missing("finished scan"));
    }

    JsonNode coverage(long id) {
        return db.sql("select jsonb_build_object('coverage', coverage, 'conflicts', conflicts) from scan where id = ? and status = 'DONE'")
                .param(id).query((row, n) -> json.readTree(row.getString(1))).optional().orElseThrow(() -> Problem.missing("finished scan"));
    }

    private Scan scan(ResultSet row, int number) throws SQLException {
        String counts = row.getString("counts");
        return new Scan(row.getLong("id"), row.getLong("application_id"), Status.valueOf(row.getString("status")),
                json.readValue(row.getString("options"), ScanOptions.class), row.getString("progress"), row.getString("problem"),
                row.getObject("requested_at", OffsetDateTime.class), row.getObject("started_at", OffsetDateTime.class),
                row.getObject("finished_at", OffsetDateTime.class), row.getString("tool_version"),
                counts == null ? null : json.readValue(counts, Counts.class));
    }
}
