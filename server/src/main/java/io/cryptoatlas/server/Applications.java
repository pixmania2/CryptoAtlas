package io.cryptoatlas.server;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;

/** The systems that are kept track of. */
@Repository
class Applications {

    record Application(long id, String name, String folder) {
    }

    private final JdbcClient db;
    private final Audit audit;

    Applications(JdbcClient db, Audit audit) {
        this.db = db;
        this.audit = audit;
    }

    List<Application> all() {
        return db.sql("select id, name, folder from application order by lower(name)").query(Application.class).list();
    }

    Application get(long id) {
        return db.sql("select id, name, folder from application where id = ?").param(id).query(Application.class).optional()
                .orElseThrow(() -> Problem.missing("application"));
    }

    @Transactional
    Application add(String name, String folder) {
        String cleanFolder = folder == null ? "" : folder.strip().replaceAll("^\"(.*)\"$", "$1"); // Windows copies paths in quotes
        Path path;
        try {
            path = Path.of(cleanFolder);
        } catch (InvalidPathException e) {
            throw Problem.invalid("That is not a valid folder path.");
        }
        if (cleanFolder.isEmpty() || !path.isAbsolute()) {
            throw Problem.invalid("Give the folder's full path, such as " + Path.of("projects", "shop").toAbsolutePath() + ".");
        }
        if (!Files.isDirectory(path)) {
            throw Problem.invalid("There is no folder at " + path + ".");
        }
        path = path.normalize();
        String cleanName = name == null || name.isBlank() ? String.valueOf(path.getFileName() == null ? path : path.getFileName()) : name.strip();
        try {
            Application added = db.sql("insert into application (name, folder) values (?, ?) returning id, name, folder")
                    .params(cleanName, path.toString()).query(Application.class).single();
            audit.write("application added", cleanName, path.toString());
            return added;
        } catch (DuplicateKeyException e) {
            throw Problem.conflict("There is already an application named " + cleanName + ".");
        }
    }

    @Transactional
    void remove(long id) {
        Application gone = get(id);
        db.sql("delete from application where id = ?").param(id).update();
        audit.write("application removed", gone.name, "with all of its scans; the folder itself was not touched");
    }
}
