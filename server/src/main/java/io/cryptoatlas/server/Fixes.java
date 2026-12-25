package io.cryptoatlas.server;

import io.cryptoatlas.collector.git.Git;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.fix.Draft;
import io.cryptoatlas.fix.FixLab;
import io.cryptoatlas.fix.FixLab.Offer;
import io.cryptoatlas.fix.FixReport;
import io.cryptoatlas.fix.Repository;
import io.cryptoatlas.fix.WrittenPlan;
import io.cryptoatlas.server.Applications.Application;
import io.cryptoatlas.server.Scans.Status;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Fixes, both as jobs waiting for a worker and as finished evidence. */
@org.springframework.stereotype.Repository
class Fixes {

    private static final int ATTEMPTS = 2;

    /**
     * @param recipe null when there is only a written plan
     * @param result what the six steps showed; null until the fix is done
     * @param branch the branch that was made from it, or null
     */
    record Fix(long id, long applicationId, String application, String findingId, String algorithm, String place, String recipe, String title,
               Status status, String progress, String problem, FixReport.Result result, String branch,
               OffsetDateTime requestedAt, OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }

    record Detail(Fix fix, FixReport report) {
    }

    /**
     * What can be done about one finding. A plan is given at once; a recipe has to be tried first.
     *
     * @param draft whether a language model may be asked for a change
     */
    record Advice(String recipe, String title, WrittenPlan plan, Fix latest, boolean draft) {
    }

    record Place(String findingId, String algorithm, String verdict, String place, Fix latest) {
    }

    record Group(String recipe, String title, List<Place> places) {
    }

    /** @param plans how many findings have only a written plan */
    record Fixable(Long scanId, List<Group> groups, int plans) {
    }

    /** Work for a worker. */
    record Job(long fixId, String folder, String findingId, String home, Draft draft) {
    }

    private static final String SELECT = "select f.id, f.application_id, a.name as application, f.finding_id, f.algorithm, f.place, f.recipe, f.title, f.status, "
            + "f.progress, f.problem, f.result, f.branch, f.requested_at, f.started_at, f.finished_at from fix f join application a on a.id = f.application_id ";

    private final JdbcClient db;
    private final JsonMapper json;
    private final Applications applications;
    private final Scans scans;
    private final Audit audit;
    private final Path home;

    Fixes(JdbcClient db, JsonMapper json, Applications applications, Scans scans, Audit audit, Settings settings) {
        this.db = db;
        this.json = json;
        this.applications = applications;
        this.scans = scans;
        this.audit = audit;
        this.home = settings.home().toAbsolutePath().normalize().resolve("fix");
    }

    // ---------------------------------------------------------------- what can be fixed

    Fixable fixable(long applicationId) {
        applications.get(applicationId);
        Scans.Scan scan = scans.latest(applicationId).stream().findFirst().orElse(null);
        if (scan == null) {
            return new Fixable(null, List.of(), 0);
        }
        Map<String, Fix> tried = new LinkedHashMap<>();
        of(applicationId).forEach(f -> tried.putIfAbsent(f.findingId, f));
        Map<String, Group> groups = new LinkedHashMap<>();
        int plans = 0;
        for (Finding f : scans.result(scan.id()).findings()) {
            Offer offer = FixLab.offer(f).orElse(null);
            if (offer == null) {
                continue;
            }
            if (offer.recipe() == null) {
                plans++;
            } else {
                groups.computeIfAbsent(offer.recipe(), r -> new Group(r, offer.title(), new ArrayList<>())).places
                        .add(new Place(f.id(), f.algorithm().displayName(), f.algorithm().verdict().name(), f.location().toString(), tried.get(f.id())));
            }
        }
        return new Fixable(scan.id(), List.copyOf(groups.values()), plans);
    }

    Optional<Advice> advice(long scanId, String findingId) {
        Finding f = finding(scanId, findingId);
        Fix latest = db.sql(SELECT + "where f.application_id = ? and f.finding_id = ? order by f.id desc limit 1")
                .params(scans.get(scanId).applicationId(), findingId).query(this::fix).optional().orElse(null);
        return FixLab.offer(f).map(o -> new Advice(o.recipe(), o.title(), o.recipe() == null ? FixLab.plan(f) : null, latest,
                SourceViewer.isCode(f.location().path()) && mayDraft(scans.get(scanId).applicationId(), f)));
    }

    Finding finding(long scanId, String findingId) {
        return scans.result(scanId).findings().stream().filter(x -> x.id().equals(findingId) && x.context() == CodeContext.PRODUCTION).findFirst()
                .orElseThrow(() -> Problem.missing("finding"));
    }

    // ---------------------------------------------------------------- asking for fixes

    @Transactional
    Fix request(long applicationId, String findingId) {
        Application application = applications.get(applicationId);
        Scans.Scan scan = scans.latest(applicationId).stream().findFirst().orElseThrow(() -> Problem.conflict("Scan " + application.name() + " first."));
        Finding f = finding(scan.id(), findingId);
        Offer offer = FixLab.offer(f).filter(o -> o.recipe() != null).orElseThrow(() -> Problem.invalid("There is no recipe for this finding, only a written plan."));
        return add(application, f, offer.recipe(), offer.title(), null);
    }

    /** Whether a language model may be asked: only where no recipe can do it. */
    boolean mayDraft(long applicationId, Finding f) {
        Offer offer = FixLab.offer(f).orElse(null);
        return offer != null && (offer.recipe() == null || of(applicationId).stream()
                .anyMatch(x -> x.findingId.equals(f.id()) && !Draft.RECIPE.equals(x.recipe) && x.result == FixReport.Result.PLAN));
    }

    @Transactional
    Fix request(long applicationId, Finding f, Draft draft) {
        return add(applications.get(applicationId), f, Draft.RECIPE, "Change drafted by " + draft.author(), draft);
    }

    private Fix add(Application application, Finding f, String recipe, String title, Draft draft) {
        try {
            long id = db.sql("insert into fix (application_id, finding_id, algorithm, place, recipe, title, draft, status) "
                            + "values (?, ?, ?, ?, ?, ?, ?::jsonb, 'QUEUED') returning id")
                    .params(application.id(), f.id(), f.algorithm().displayName(), f.location().toString(), recipe, title,
                            draft == null ? null : json.writeValueAsString(draft)).query(Long.class).single();
            audit.write("fix requested", application.name(), "fix " + id + ", " + recipe + " for " + f.algorithm().displayName() + " in " + f.location());
            return get(id);
        } catch (DuplicateKeyException e) {
            throw Problem.conflict("A fix for this finding is already being tested.");
        }
    }

    @Transactional
    Fix cancel(long id) {
        int changed = db.sql("update fix set status = 'CANCELLED', finished_at = now(), progress = '' where id = ? and status in ('QUEUED', 'RUNNING')").param(id).update();
        Fix fix = get(id);
        if (changed == 1) {
            audit.write("fix cancelled", fix.application, "fix " + id);
        }
        return fix;
    }

    /** Adds a branch with the change to the person's repository. Only for a fix that passed every step. */
    @Transactional
    Fix branch(long id) {
        db.sql("select id from fix where id = ? for update").param(id).query(Long.class).optional();
        Detail detail = detail(id);
        if (detail.fix.result != FixReport.Result.PASSED) {
            throw Problem.conflict("Only a fix that passed all six steps can become a branch.");
        }
        if (detail.fix.branch != null) {
            throw Problem.conflict("This fix already has the branch " + detail.fix.branch + ".");
        }
        try {
            Path work = Files.createTempDirectory(Files.createDirectories(home.resolve("branches")), "fix");
            try {
                String branch = Repository.createBranch(Path.of(applications.get(detail.fix.applicationId).folder()), detail.report, work.resolve("copy"));
                db.sql("update fix set branch = ? where id = ?").params(branch, id).update();
                audit.write("branch created", detail.fix.application, branch + " from fix " + id);
            } finally {
                Git.delete(work);
            }
        } catch (IOException e) {
            throw Problem.conflict(e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw Problem.conflict("The server is stopping.");
        }
        return get(id);
    }

    // ---------------------------------------------------------------- workers

    @Transactional
    Optional<Job> claim() {
        return db.sql("""
                update fix set status = 'RUNNING', attempts = attempts + 1, started_at = now(), heartbeat_at = now(), progress = 'Starting'
                from application a
                where fix.application_id = a.id
                  and fix.id = (select id from fix where status = 'QUEUED' order by id limit 1 for update skip locked)
                returning fix.id, a.folder, fix.finding_id, fix.draft::text""")
                .query((row, n) -> new Job(row.getLong(1), row.getString(2), row.getString(3), home.toString(),
                        row.getString(4) == null ? null : json.readValue(row.getString(4), Draft.class))).optional();
    }

    /** @return whether the worker should carry on */
    boolean progress(long id, String text) {
        return db.sql("update fix set heartbeat_at = now(), progress = ? where id = ? and status = 'RUNNING'").params(text, id).update() == 1;
    }

    @Transactional
    void fail(long id, String problem) {
        if (db.sql("update fix set status = 'FAILED', problem = ?, finished_at = now(), progress = '' where id = ? and status = 'RUNNING'")
                .params(problem, id).update() == 1) {
            audit.write("fix could not be tested", get(id).application, "fix " + id + ": " + problem);
        }
    }

    @Transactional
    void finish(long id, FixReport report) {
        if (db.sql("update fix set status = 'DONE', finished_at = now(), progress = '', result = ?, report = ?::jsonb where id = ? and status = 'RUNNING'")
                .params(report.result().name(), json.writeValueAsString(report), id).update() == 1) {
            audit.write("fix tested", get(id).application, "fix " + id + ": " + switch (report.result()) {
                case PASSED -> "all six steps passed";
                case FAILED -> "a step failed";
                case INCOMPLETE -> "not proven";
                case PLAN -> "a person has to do it";
            });
        }
    }

    @Transactional
    void recover(Duration lease) {
        List<Long> silent = db.sql("select id from fix where status = 'RUNNING' and heartbeat_at < now() - make_interval(secs => ?) for update skip locked")
                .param((double) lease.toSeconds()).query(Long.class).list();
        for (long id : silent) {
            if (db.sql("update fix set status = 'QUEUED', progress = 'Waiting for another try' where id = ? and attempts < ?").params(id, ATTEMPTS).update() == 0) {
                fail(id, "The worker stopped " + ATTEMPTS + " times during this fix.");
            }
        }
    }

    // ---------------------------------------------------------------- reading

    Fix get(long id) {
        return db.sql(SELECT + "where f.id = ?").param(id).query(this::fix).optional().orElseThrow(() -> Problem.missing("fix"));
    }

    List<Fix> of(long applicationId) {
        return db.sql(SELECT + "where f.application_id = ? order by f.id desc limit 500").param(applicationId).query(this::fix).list();
    }

    Detail detail(long id) {
        Fix fix = get(id);
        String report = db.sql("select report::text from fix where id = ? and report is not null").param(id).query(String.class).optional().orElse(null);
        return new Detail(fix, report == null ? null : json.readValue(report, FixReport.class));
    }

    private Fix fix(ResultSet row, int number) throws SQLException {
        String result = row.getString("result");
        return new Fix(row.getLong("id"), row.getLong("application_id"), row.getString("application"), row.getString("finding_id"), row.getString("algorithm"),
                row.getString("place"), row.getString("recipe"), row.getString("title"), Status.valueOf(row.getString("status")), row.getString("progress"),
                row.getString("problem"), result == null ? null : FixReport.Result.valueOf(result), row.getString("branch"),
                row.getObject("requested_at", OffsetDateTime.class), row.getObject("started_at", OffsetDateTime.class), row.getObject("finished_at", OffsetDateTime.class));
    }
}
