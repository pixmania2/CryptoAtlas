package io.cryptoatlas.server;

import io.cryptoatlas.core.plan.Plan;
import io.cryptoatlas.core.plan.Scenario;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.util.List;

/** Plans that were kept, so that one can be compared with another. */
@Repository
class Plans {

    private static final int LONGEST_NAME = 100;

    /** @param application null when it covers all of them */
    record Saved(long id, Long application, String name, OffsetDateTime createdAt, Scenario scenario, Plan plan) {
    }

    private final JdbcClient db;
    private final JsonMapper json;
    private final Audit audit;

    Plans(JdbcClient db, JsonMapper json, Audit audit) {
        this.db = db;
        this.json = json;
        this.audit = audit;
    }

    List<Saved> of(Long application) {
        return db.sql("select id, application_id, name, created_at, scenario, plan from saved_plan where application_id is not distinct from ?::bigint order by id")
                .param(application).query((row, n) -> new Saved(row.getLong(1), row.getObject(2, Long.class), row.getString(3),
                        row.getObject(4, OffsetDateTime.class), json.readValue(row.getString(5), Scenario.class), json.readValue(row.getString(6), Plan.class))).list();
    }

    @Transactional
    long save(Long application, String name, Scenario scenario, Plan plan) {
        String wanted = name == null ? "" : name.strip();
        if (wanted.isEmpty() || wanted.length() > LONGEST_NAME) {
            throw Problem.invalid("Give the plan a name of up to " + LONGEST_NAME + " characters.");
        }
        long id = db.sql("insert into saved_plan (application_id, name, scenario, plan) values (?::bigint, ?, ?::jsonb, ?::jsonb) returning id")
                .params(application, wanted, json.writeValueAsString(scenario), json.writeValueAsString(plan)).query(Long.class).single();
        audit.write("plan saved", wanted, plan.steps().size() + " steps, " + Math.round(plan.days()) + " days");
        return id;
    }

    @Transactional
    void remove(long id) {
        String name = db.sql("delete from saved_plan where id = ? returning name").param(id).query(String.class).optional()
                .orElseThrow(() -> Problem.missing("plan"));
        audit.write("plan removed", name, "");
    }
}
