package io.cryptoatlas.server;

import io.cryptoatlas.core.model.Component;
import io.cryptoatlas.core.model.Component.Facts;
import io.cryptoatlas.core.model.ScanResult;
import io.cryptoatlas.core.risk.Assumptions;
import io.cryptoatlas.core.risk.Subject;
import io.cryptoatlas.server.Scans.Scan;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What people have said about risk, and the findings it applies to. */
@Repository
class Risk {

    /** Moving a slider asks for the same scans again and again. A finished scan never changes, so it can be kept. */
    private static final int KEPT = 12;

    private final JdbcClient db;
    private final JsonMapper json;
    private final Scans scans;
    private final Applications applications;
    private final Audit audit;
    private final Map<Long, ScanResult> recent = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, ScanResult> eldest) {
            return size() > KEPT;
        }
    };

    Risk(JdbcClient db, JsonMapper json, Scans scans, Applications applications, Audit audit) {
        this.db = db;
        this.json = json;
        this.scans = scans;
        this.applications = applications;
        this.audit = audit;
    }

    Assumptions assumptions() {
        return db.sql("select value from assumptions").query((row, n) -> json.readValue(row.getString(1), Assumptions.class)).optional()
                .orElse(Assumptions.START);
    }

    @Transactional
    void save(Assumptions wanted) {
        Assumptions before = assumptions();
        db.sql("insert into assumptions (value) values (?::jsonb) on conflict (only_row) do update set value = excluded.value")
                .param(json.writeValueAsString(wanted)).update();
        if (!before.equals(wanted)) {
            audit.write("assumptions changed", "all applications", "from " + words(before) + " to " + words(wanted));
        }
    }

    private static String words(Assumptions a) {
        return "Q-Day " + a.qDay() + ", migration " + a.migrationYears() + " years, exposure weight " + a.exposureWeight() + ", withdrawn " + a.withdrawn();
    }

    Map<String, Facts> facts(long application) {
        Map<String, Facts> all = new LinkedHashMap<>();
        db.sql("select part, exposure, criticality, secret_years, trust_years from part_facts where application_id = ?").param(application)
                .query((row, n) -> all.put(row.getString(1), new Facts(row.getObject(2, Double.class), row.getObject(3, Double.class),
                        row.getObject(4, Double.class), row.getObject(5, Double.class)))).list();
        return all;
    }

    /** Sets what is known about a part. A value that is null goes back to what the scan or {@code atlas.yaml} says. */
    @Transactional
    void save(long application, String part, Facts facts) {
        String name = applications.get(application).name();
        check("Exposure", facts.exposure(), 1);
        check("Criticality", facts.criticality(), 1);
        check("The years that data stays secret", facts.secretYears(), 100);
        check("The years that signatures stay trusted", facts.trustYears(), 100);
        Scan latest = scans.latest(application).stream().findFirst().orElseThrow(() -> Problem.missing("finished scan"));
        if (result(latest.id()).components().stream().map(Component::name).noneMatch(part::equals)) {
            throw Problem.missing("part");
        }
        db.sql("delete from part_facts where application_id = ? and part = ?").params(application, part).update();
        if (!facts.equals(Facts.NONE)) {
            db.sql("insert into part_facts (application_id, part, exposure, criticality, secret_years, trust_years) values (?, ?, ?, ?, ?, ?)")
                    .params(application, part, facts.exposure(), facts.criticality(), facts.secretYears(), facts.trustYears()).update();
        }
        audit.write("facts changed", name, part + ": exposure " + word(facts.exposure()) + ", criticality " + word(facts.criticality())
                + ", secret for " + word(facts.secretYears()) + " years, trusted for " + word(facts.trustYears()) + " years");
    }

    private static String word(Double value) {
        return value == null ? "not set" : value.toString();
    }

    private static void check(String what, Double value, int highest) {
        if (value != null && !(value >= 0 && value <= highest)) {
            throw Problem.invalid(what + " must be from 0 to " + highest + ".");
        }
    }

    ScanResult result(long scan) {
        synchronized (recent) {
            ScanResult known = recent.get(scan);
            if (known != null) {
                return known;
            }
        }
        ScanResult read = scans.result(scan);
        synchronized (recent) {
            recent.put(scan, read);
        }
        return read;
    }

    /** The findings of a scan, ready to be scored. Its system is the application's number, which no renaming changes. */
    List<Subject> subjects(Scan scan) {
        return Subject.of(String.valueOf(scan.applicationId()), result(scan.id()), facts(scan.applicationId()));
    }

    /** The findings of the newest scan of one application, or of each. */
    List<Subject> subjects(Long application) {
        List<Subject> all = new ArrayList<>();
        scans.latest(application).forEach(s -> all.addAll(subjects(s)));
        return all;
    }
}
