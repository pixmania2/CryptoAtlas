package io.cryptoatlas.server;

import io.cryptoatlas.collector.git.Replay.Steps;
import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.drift.Point;
import io.cryptoatlas.core.drift.Use;
import io.cryptoatlas.server.Applications.Application;
import io.cryptoatlas.server.Scans.Status;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Walks through the past of a project, both as jobs waiting for a worker and as finished evidence. */
@Repository
class Replays {

    private static final int ATTEMPTS = 2;

    record Replay(long id, long applicationId, Status status, Steps steps, int most, String progress, String problem,
                  OffsetDateTime requestedAt, OffsetDateTime finishedAt) {
    }

    /** Work for a worker. */
    record Job(long replayId, String folder, Steps steps, int most, String home) {
    }

    /** @param position place in the walk, from 0 */
    record Row(int position, OffsetDateTime at, String name, String hash, String subject, Map<Verdict, Integer> verdicts) {
    }

    private static final String COLUMNS = "id, application_id, status, steps, most, progress, problem, requested_at, finished_at";

    private final JdbcClient db;
    private final JsonMapper json;
    private final Applications applications;
    private final Audit audit;
    private final Path home;

    Replays(JdbcClient db, JsonMapper json, Applications applications, Audit audit, Settings settings) {
        this.db = db;
        this.json = json;
        this.applications = applications;
        this.audit = audit;
        this.home = settings.home().toAbsolutePath().normalize().resolve("replay");
    }

    // ---------------------------------------------------------------- asking for one

    @Transactional
    Replay request(long applicationId, Steps steps, int most) {
        Application application = applications.get(applicationId);
        if (most < 2 || most > 60) {
            throw Problem.invalid("Choose from 2 to 60 moments.");
        }
        try {
            Replay replay = db.sql("insert into replay (application_id, status, steps, most) values (?, 'QUEUED', ?, ?) returning " + COLUMNS)
                    .params(applicationId, steps.name(), most).query(this::replay).single();
            audit.write("replay requested", application.name(), "replay " + replay.id + ", at most " + most + " moments");
            return replay;
        } catch (DuplicateKeyException e) {
            throw Problem.conflict("The past of " + application.name() + " is already being replayed.");
        }
    }

    @Transactional
    Replay cancel(long id) {
        int changed = db.sql("update replay set status = 'CANCELLED', finished_at = now(), progress = '' where id = ? and status in ('QUEUED', 'RUNNING')").param(id).update();
        Replay replay = get(id);
        if (changed == 1) {
            audit.write("replay cancelled", applications.get(replay.applicationId).name(), "replay " + id);
        }
        return replay;
    }

    // ---------------------------------------------------------------- workers

    @Transactional
    Optional<Job> claim() {
        Optional<Job> job = db.sql("""
                update replay set status = 'RUNNING', attempts = attempts + 1, started_at = now(), heartbeat_at = now(), progress = 'Starting'
                from application a
                where replay.application_id = a.id
                  and replay.id = (select id from replay where status = 'QUEUED' order by id limit 1 for update skip locked)
                returning replay.id, a.folder, replay.steps, replay.most""")
                .query((row, n) -> new Job(row.getLong(1), row.getString(2), Steps.valueOf(row.getString(3)), row.getInt(4), home.toString())).optional();
        // A worker that stopped halfway left points behind, and the next one starts again.
        job.ifPresent(j -> db.sql("delete from replay_point where replay_id = ?").param(j.replayId).update());
        return job;
    }

    /** @return whether the worker should carry on */
    boolean progress(long id, String text) {
        return db.sql("update replay set heartbeat_at = now(), progress = ? where id = ? and status = 'RUNNING'").params(text, id).update() == 1;
    }

    /** @return whether the worker should carry on */
    @Transactional
    boolean add(long id, int position, Point point) {
        if (db.sql("select id from replay where id = ? and status = 'RUNNING' for update").param(id).query(Long.class).optional().isEmpty()) {
            return false;
        }
        Map<Verdict, Integer> verdicts = new EnumMap<>(Verdict.class);
        for (Verdict v : Verdict.values()) {
            verdicts.put(v, 0);
        }
        for (Use use : point.uses()) {
            verdicts.merge(use.verdict(), 1, Integer::sum);
        }
        db.sql("insert into replay_point (replay_id, position, hash, at, name, subject, counts, point) values (?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb)")
                .params(id, position, point.revision().hash(), point.revision().at().atOffset(ZoneOffset.UTC), point.revision().name(),
                        point.revision().subject(), json.writeValueAsString(verdicts), json.writeValueAsString(point)).update();
        return true;
    }

    @Transactional
    void fail(long id, String problem) {
        if (db.sql("update replay set status = 'FAILED', problem = ?, finished_at = now(), progress = '' where id = ? and status = 'RUNNING'").params(problem, id).update() == 1) {
            audit.write("replay failed", applications.get(get(id).applicationId).name(), "replay " + id + ": " + problem);
        }
    }

    @Transactional
    void finish(long id) {
        if (db.sql("update replay set status = 'DONE', finished_at = now(), progress = '' where id = ? and status = 'RUNNING'").param(id).update() == 1) {
            audit.write("replay finished", applications.get(get(id).applicationId).name(), "replay " + id + ", " + rows(id).size() + " moments");
        }
    }

    @Transactional
    void recover(Duration lease) {
        List<Long> silent = db.sql("select id from replay where status = 'RUNNING' and heartbeat_at < now() - make_interval(secs => ?) for update skip locked")
                .param((double) lease.toSeconds()).query(Long.class).list();
        for (long id : silent) {
            if (db.sql("update replay set status = 'QUEUED', progress = 'Waiting for another try' where id = ? and attempts < ?").params(id, ATTEMPTS).update() == 0) {
                fail(id, "The worker stopped " + ATTEMPTS + " times during this replay.");
            }
        }
    }

    // ---------------------------------------------------------------- reading

    Replay get(long id) {
        return db.sql("select " + COLUMNS + " from replay where id = ?").param(id).query(this::replay).optional().orElseThrow(() -> Problem.missing("replay"));
    }

    Optional<Replay> newest(long applicationId) {
        return db.sql("select " + COLUMNS + " from replay where application_id = ? order by id desc limit 1").param(applicationId).query(this::replay).optional();
    }

    /** The one whose points are shown: a running one, or else the newest that finished. */
    Optional<Replay> shown(long applicationId) {
        return db.sql("select " + COLUMNS + " from replay where application_id = ? and status in ('RUNNING', 'DONE') order by id desc limit 1")
                .param(applicationId).query(this::replay).optional();
    }

    List<Row> rows(long id) {
        return db.sql("select position, at, name, hash, subject, counts from replay_point where replay_id = ? order by position").param(id)
                .query((row, n) -> new Row(row.getInt(1), row.getObject(2, OffsetDateTime.class), row.getString(3), row.getString(4), row.getString(5),
                        json.readValue(row.getString(6), json.getTypeFactory().constructMapType(EnumMap.class, Verdict.class, Integer.class)))).list();
    }

    /** The points of a walk up to and including one of them. */
    List<Point> points(long id, int last) {
        return db.sql("select point from replay_point where replay_id = ? and position <= ? order by position").params(id, last)
                .query((row, n) -> json.readValue(row.getString(1), Point.class)).list();
    }

    private Replay replay(ResultSet row, int number) throws SQLException {
        return new Replay(row.getLong("id"), row.getLong("application_id"), Status.valueOf(row.getString("status")), Steps.valueOf(row.getString("steps")),
                row.getInt("most"), row.getString("progress"), row.getString("problem"), row.getObject("requested_at", OffsetDateTime.class),
                row.getObject("finished_at", OffsetDateTime.class));
    }
}
