package io.cryptoatlas.fix;

import io.cryptoatlas.core.algorithm.QuantumStatus;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.fix.Change.CryptoCheck;
import io.cryptoatlas.fix.Change.Kept;
import io.cryptoatlas.fix.Change.Where;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.Space;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** TLS as Java programs set it, in code and in settings files. */
final class TlsRecipe implements Recipe {

    static final String HYBRID = "X25519MLKEM768";
    private static final Pattern GROUPS = Pattern.compile("(?i)(?<![\\w-])(?:x25519|x448|secp\\d+r1|ffdhe\\d+)(?:\\s*[,:]\\s*(?:x25519|x448|secp\\d+r1|ffdhe\\d+))*(?![\\w-])");
    private static final List<String> OLD_CLIENTS = List.of("A program that knows only TLS 1.0 or 1.1 can no longer connect. Java itself has refused both by default since 2021.");

    enum Kind {
        CONTEXT("tls-context", "Let a TLS connection use version 1.3"),
        PROTOCOLS("tls-protocols", "Offer TLS 1.3 and drop old versions"),
        SETTINGS("tls-settings", "Offer TLS 1.3 in a settings file"),
        GROUPS("tls-hybrid-groups", "Add a key exchange that a quantum computer cannot break");

        private final String id;
        private final String title;

        Kind(String id, String title) {
            this.id = id;
            this.title = title;
        }
    }

    private final Kind kind;

    TlsRecipe(Kind kind) {
        this.kind = kind;
    }

    @Override
    public String id() {
        return kind.id;
    }

    @Override
    public String title() {
        return kind.title;
    }

    @Override
    public boolean covers(Finding f) {
        boolean version = Set.of("TLS", "SSL").contains(f.algorithm().family()) && f.rawValue() != null && f.rawValue().matches(TlsVersions.NAME)
                && f.algorithm().quantum() == QuantumStatus.VULNERABLE;
        return switch (kind) {
            case CONTEXT -> version && f.api().equals("javax.net.ssl.SSLContext.getInstance");
            case PROTOCOLS -> version && f.api().matches("javax\\.net\\.ssl\\.\\w+\\.(setProtocols|setEnabledProtocols)");
            case SETTINGS -> version && f.location().path().matches(".*\\.(properties|ya?ml)") && f.api().matches("(?i).*protocols");
            case GROUPS -> f.algorithm().quantum() == QuantumStatus.VULNERABLE && f.api().matches("(?i).*(\\.setNamedGroups|namedGroups|named-groups)");
        };
    }

    @Override
    public Change change(Finding f, Workspace project) throws NotAutomatic {
        return switch (kind) {
            case CONTEXT -> context(f, project);
            case PROTOCOLS -> protocols(f, project);
            case SETTINGS -> settings(f, project);
            case GROUPS -> groups(f, project);
        };
    }

    private static Change context(Finding f, Workspace project) throws NotAutomatic {
        Map<String, String> files = Places.replaceValue(f, project, "TLS");
        return new Change("Asks for \"TLS\" instead of \"" + f.rawValue() + "\", so that connections made with it can use TLS 1.3 and still fall back to 1.2.", files, null, List.of(),
                List.of(check(Where.PROJECT, "context", "TLS", f.rawValue())), OLD_CLIENTS);
    }

    private static Change protocols(Finding f, Workspace project) throws NotAutomatic {
        Location origin = Places.origin(f);
        List<String> old = new ArrayList<>();
        String text = inArray(f, project, elements -> {
            for (Expression e : elements) {
                if (!(e instanceof J.Literal l) || !(l.getValue() instanceof String s)) {
                    throw new NotAutomatic("Part of the list of TLS versions at " + origin + " is calculated.");
                }
                old.add(s);
            }
            if (TlsVersions.isModern(old)) {
                throw new NotAutomatic("This already offers TLS 1.3. TLS 1.2 is only there for clients that are older, and can go once none of them is left.");
            }
            return TlsVersions.modern(old);
        });
        return versions(f, Places.files(origin.path(), text), old);
    }

    private static Change settings(Finding f, Workspace project) throws NotAutomatic {
        String path = f.location().path();
        String text = project.read(path);
        String line = Places.line(text, f.location().line());
        return versions(f, Places.files(path, Places.withLine(text, f.location().line(), TlsVersions.replaced(line, ","))), TlsVersions.on(line));
    }

    private static Change versions(Finding f, Map<String, String> files, List<String> old) {
        boolean stays = f.rawValue().equals("TLSv1.2");
        String path = files.keySet().iterator().next();
        return new Change("Offers TLS 1.3 and 1.2 instead of " + String.join(" and ", old) + ".", files, stays ? "TLS-1.3" : null,
                List.of(new Kept(path, "TLS-1.2", "Clients that do not know TLS 1.3 yet need it.")),
                List.of(check(Where.PROJECT, "protocols", String.join(",", TlsVersions.modern(old)), String.join(",", old))), OLD_CLIENTS);
    }

    private static Change groups(Finding f, Workspace project) throws NotAutomatic {
        Location origin = Places.origin(f);
        List<String> old = new ArrayList<>();
        String text;
        if (origin.path().endsWith(".java")) {
            text = inArray(f, project, elements -> {
                for (Expression e : elements) {
                    if (!(e instanceof J.Literal l) || !(l.getValue() instanceof String s)) {
                        throw new NotAutomatic("Part of the list of groups at " + origin + " is calculated.");
                    }
                    old.add(s);
                }
                known(old);
                return with(old);
            });
        } else {
            String all = project.read(origin.path());
            String line = Places.line(all, origin.line());
            known(List.of(line));
            Matcher m = GROUPS.matcher(line);
            if (!m.find()) {
                throw new NotAutomatic("The list of groups is not written on " + origin + ".");
            }
            old.addAll(List.of(m.group().split("\\s*[,:]\\s*")));
            text = Places.withLine(all, origin.line(), line.substring(0, m.start()) + HYBRID + (m.group().contains(":") ? ":" : ",") + line.substring(m.start()));
        }
        List<Kept> kept = new ArrayList<>();
        for (Finding other : project.findings()) {
            if (other.location().path().equals(f.location().path()) && other.api().equals(f.api())) {
                kept.add(new Kept(f.location().path(), other.algorithm().displayName(), "Programs that do not know the new key exchange yet need it."));
            }
        }
        String after = String.join(",", with(old));
        return new Change("Puts " + HYBRID + " first, which combines the key exchange of today with one that a quantum computer cannot break.",
                Places.files(origin.path(), text), "ML-KEM-768", kept.stream().distinct().toList(),
                List.of(check(Where.PROJECT, "groups", after, String.join(",", old)), check(Where.NEW_JAVA, "groups", after, String.join(",", old))),
                List.of("It takes effect on Java 27, or on an update of an older version that has the new group. Other versions ignore the name and connect as before.",
                        "The first message of a connection grows by about 1,200 bytes. Some old firewalls and load balancers do not expect that, so try it on one server first."));
    }

    private static void known(List<String> old) throws NotAutomatic {
        if (old.stream().anyMatch(g -> g.toUpperCase().contains("MLKEM"))) {
            throw new NotAutomatic("The new key exchange is already offered here. This entry is only there for programs that do not know it, and can go once none of them is left.");
        }
    }

    private static List<String> with(List<String> old) {
        List<String> all = new ArrayList<>(List.of(HYBRID));
        all.addAll(old);
        return all;
    }

    private static CryptoCheck check(Where where, String... arguments) {
        return new CryptoCheck(where, "TlsCheck.java", null, List.of(arguments), Map.of());
    }

    private interface Elements {
        List<String> change(List<Expression> old) throws NotAutomatic;
    }

    /** Changes the array of names that a finding's value is written in. */
    private static String inArray(Finding f, Workspace project, Elements change) throws NotAutomatic {
        Location origin = Places.origin(f);
        if (!origin.path().endsWith(".java")) {
            throw new NotAutomatic("The value comes from " + origin + ", not from a list in Java.");
        }
        JavaSource java = JavaSource.read(project, origin.path());
        List<J.NewArray> arrays = Places.near(java, origin.line(), java.find(J.NewArray.class,
                a -> a.getInitializer() != null && a.getInitializer().stream().anyMatch(e -> JavaSource.isText(e, f.rawValue()))));
        if (arrays.size() != 1) {
            throw new NotAutomatic("The value at " + origin + " is not written in a list of its own.");
        }
        List<Expression> old = arrays.getFirst().getInitializer();
        List<String> names = change.change(old);
        List<Expression> elements = new ArrayList<>();
        for (String name : names) {
            Space prefix = elements.isEmpty() ? old.getFirst().getPrefix() : old.size() > 1 ? old.get(1).getPrefix() : Space.SINGLE_SPACE;
            elements.add(JavaSource.text(name).withPrefix(prefix));
        }
        return java.with(arrays, n -> ((J.NewArray) n).withInitializer(elements));
    }
}
