package io.cryptoatlas.server;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/** Who may sign in and what each of them may do. */
@Repository
class Accounts {

    /** Each role may do what the ones before it may. */
    enum Role {
        /** Looks at everything. */
        VIEWER,
        /** Also scans, tests fixes, creates branches and changes what is known about risk. */
        EDITOR,
        /** Also adds and removes applications and accounts. */
        ADMIN
    }

    record Account(long id, String name, Role role, OffsetDateTime createdAt) {
    }

    /** @param stamp changes with the password, so that a new password ends every session that the old one opened */
    record Known(long id, String name, Role role, String stamp) {
    }

    record Token(long id, String name, OffsetDateTime createdAt, OffsetDateTime usedAt) {
    }

    private record Secret(long id, String name, Role role, String password) {
    }

    /** @param count wrong passwords in a row */
    private record Tries(int count, Instant last) {
    }

    private static final Pattern NAME = Pattern.compile("\\P{C}{1,60}");
    private static final int SHORTEST = 12;
    private static final int LONGEST = 200;
    private static final int FREE_TRIES = 5;
    private static final Duration PAUSE = Duration.ofMinutes(1);
    private static final int REMEMBERED = 10_000;
    private static final String TOKEN_START = "atlas_";

    private final JdbcClient db;
    private final Audit audit;
    private final Pbkdf2PasswordEncoder encoder = new Pbkdf2PasswordEncoder("", 16, 600_000, SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
    /** Compared with when a name does not exist, so that the answer takes as long as it does for one that does. */
    private final String nobody = encoder.encode("nobody");
    private final Map<String, Tries> tries = new HashMap<>();

    Accounts(JdbcClient db, Audit audit, Settings settings) {
        this.db = db;
        this.audit = audit;
        if (settings.team().reset()) {
            reset();
        }
    }

    /** Whoever can restart the server can read its database too, so this opens nothing that was closed to them. */
    void reset() {
        if (db.sql("delete from account").update() > 0) {
            audit.write("all accounts removed", "", "with atlas.team.reset at the start");
        }
    }

    boolean any() {
        return db.sql("select exists (select 1 from account)").query(Boolean.class).single();
    }

    List<Account> all() {
        return db.sql("select id, name, role, created_at from account order by lower(name)").query(Account.class).list();
    }

    Optional<Known> known(long id) {
        return db.sql("select id, name, role, password from account where id = ?").param(id).query(Secret.class).optional().map(Accounts::known);
    }

    private static Known known(Secret s) {
        return new Known(s.id, s.name, s.role, digest(s.password));
    }

    /** Checks a password. After five wrong ones in a row, a name has to wait a minute between tries. */
    Known signIn(String name, String password) {
        String clean = name == null ? "" : name.strip();
        String key = clean.toLowerCase(Locale.ROOT);
        synchronized (tries) {
            Tries t = tries.get(key);
            if (t != null && t.count >= FREE_TRIES && t.last.plus(PAUSE).isAfter(Instant.now())) {
                throw Problem.slowDown("Too many wrong passwords for this name. Wait a minute and try again.");
            }
            // Counted before the check, so that many tries at the same moment do not all get through.
            tries.values().removeIf(old -> old.last.plus(PAUSE).isBefore(Instant.now()) && old.count < FREE_TRIES);
            if (tries.size() < REMEMBERED || t != null) {
                tries.put(key, new Tries(t == null ? 1 : t.count + 1, Instant.now()));
            }
        }
        Optional<Secret> found = db.sql("select id, name, role, password from account where lower(name) = lower(?)").param(clean).query(Secret.class).optional();
        boolean right = encoder.matches(password == null || password.length() > LONGEST ? "" : password, found.map(Secret::password).orElse(nobody));
        if (found.isEmpty() || !right) {
            audit.write("sign-in refused", "", "for " + (found.isPresent() ? found.get().name : "a name that has no account"));
            throw Problem.unauthorized("That name and password do not belong together.");
        }
        synchronized (tries) {
            tries.remove(key);
        }
        return known(found.get());
    }

    @Transactional
    Account add(String name, String password, Role role) {
        db.sql("lock table account in share row exclusive mode").update();
        String clean = name == null ? "" : name.strip();
        if (!NAME.matcher(clean).matches()) {
            throw Problem.invalid("Give a name of 1 to 60 characters.");
        }
        check(password);
        if (role == null) {
            throw Problem.invalid("Choose a role.");
        }
        if (role != Role.ADMIN && !any()) {
            throw Problem.invalid("The first account must be an administrator, or nobody could add the others.");
        }
        try {
            Account added = db.sql("insert into account (name, password, role) values (?, ?, ?) returning id, name, role, created_at")
                    .params(clean, encoder.encode(password), role.name()).query(Account.class).single();
            audit.write("account added", "", clean + ", " + word(role));
            return added;
        } catch (DuplicateKeyException e) {
            throw Problem.conflict("There is already an account named " + clean + ".");
        }
    }

    @Transactional
    void change(long id, Role role, String password) {
        db.sql("lock table account in share row exclusive mode").update();
        Account account = get(id);
        if (role != null && role != account.role) {
            if (account.role == Role.ADMIN && admins() == 1) {
                throw Problem.conflict(account.name + " is the only administrator. Make somebody else one first.");
            }
            db.sql("update account set role = ? where id = ?").params(role.name(), id).update();
            audit.write("role changed", "", account.name + ", from " + word(account.role) + " to " + word(role));
        }
        if (password != null) {
            check(password);
            db.sql("update account set password = ? where id = ?").params(encoder.encode(password), id).update();
            db.sql("delete from access_token where account_id = ?").param(id).update();
            audit.write("password changed", "", account.name + ". Open sessions and access tokens of this account have ended");
        }
    }

    /** Removing the last account turns the login off again, which only an administrator can do. */
    @Transactional
    void remove(long id) {
        db.sql("lock table account in share row exclusive mode").update();
        Account account = get(id);
        if (account.role == Role.ADMIN && admins() == 1 && all().size() > 1) {
            throw Problem.conflict(account.name + " is the only administrator. Make somebody else one first.");
        }
        db.sql("delete from account where id = ?").param(id).update();
        audit.write("account removed", "", account.name + (any() ? "" : ". It was the last one, so nobody has to sign in any more"));
    }

    private Account get(long id) {
        return db.sql("select id, name, role, created_at from account where id = ?").param(id).query(Account.class).optional()
                .orElseThrow(() -> Problem.missing("account"));
    }

    private int admins() {
        return db.sql("select count(*) from account where role = 'ADMIN'").query(Integer.class).single();
    }

    private static void check(String password) {
        if (password == null || password.length() < SHORTEST || password.length() > LONGEST) {
            throw Problem.invalid("A password needs at least " + SHORTEST + " characters. A few words in a row are easy to remember.");
        }
    }

    private static String word(Role role) {
        return switch (role) {
            case VIEWER -> "viewer";
            case EDITOR -> "editor";
            case ADMIN -> "administrator";
        };
    }

    // ---------------------------------------------------------------- tokens

    List<Token> tokens(long account) {
        return db.sql("select id, name, created_at, used_at from access_token where account_id = ? order by id desc").param(account).query(Token.class).list();
    }

    /** Makes a token and returns it. This is the only time it can be seen. */
    @Transactional
    String addToken(long account, String name) {
        String clean = name == null ? "" : name.strip();
        if (!NAME.matcher(clean).matches()) {
            throw Problem.invalid("Say in 1 to 60 characters what the token is for.");
        }
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        String token = TOKEN_START + HexFormat.of().formatHex(random);
        db.sql("insert into access_token (account_id, name, digest) values (?, ?, ?)").params(account, clean, digest(token)).update();
        audit.write("access token made", "", clean);
        return token;
    }

    @Transactional
    void removeToken(long account, long id) {
        String name = db.sql("delete from access_token where account_id = ? and id = ? returning name").params(account, id).query(String.class).optional()
                .orElseThrow(() -> Problem.missing("access token"));
        audit.write("access token removed", "", name);
    }

    Optional<Known> byToken(String token) {
        if (!token.startsWith(TOKEN_START)) {
            return Optional.empty();
        }
        // The token is random and long, so a plain digest is enough and the lookup by digest gives nothing away.
        return db.sql("""
                update access_token t set used_at = now() from account a where a.id = t.account_id and t.digest = ?
                returning a.id, a.name, a.role, a.password""").param(digest(token)).query(Secret.class).optional().map(Accounts::known);
    }

    private static String digest(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
