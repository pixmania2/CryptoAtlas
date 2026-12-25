package io.cryptoatlas.server;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

/** What was done, by whom and when. Entries are only ever added. */
@Repository
class Audit {

    record Entry(OffsetDateTime at, String who, String action, String subject, String detail) {
    }

    private final JdbcClient db;

    Audit(JdbcClient db) {
        this.db = db;
    }

    void write(String action, String subject, String detail) {
        db.sql("insert into audit_entry (who, action, subject, detail) values (?, ?, ?, ?)").params(SignedIn.who(), action, subject, detail).update();
    }

    List<Entry> latest() {
        return db.sql("select at, who, action, subject, detail from audit_entry order by id desc limit 200").query(Entry.class).list();
    }
}
