package io.cryptoatlas.core.join;

import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.Primitive;
import io.cryptoatlas.core.algorithm.WireNames;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Conflict;
import io.cryptoatlas.core.model.Evidence;
import io.cryptoatlas.core.model.EvidenceLevel;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.Resolution;
import io.cryptoatlas.core.model.Step;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Joins what the collectors found into one list, so that one call seen in source, in compiled code and at run time is
 * one finding with three pieces of evidence. Evidence is only ever added; where two kinds disagree, both stay and the
 * disagreement is reported.
 */
public final class EvidenceJoiner {

    /** Compilers and parsers can put a call that spans several lines on different ones of them. */
    private static final int LINE_SLACK = 4;

    /**
     * One deployable part of the system.
     *
     * @param paths     folders that belong to it, relative to the scanned folder; an empty text means everything
     * @param endpoints network addresses it serves, such as {@code tls://localhost:8443}
     */
    public record Service(String name, List<String> paths, List<String> endpoints) {
        private boolean owns(Finding f) {
            return paths.stream().anyMatch(p -> p.isEmpty() || f.location().path().equals(p) || f.location().path().startsWith(p.endsWith("/") ? p : p + "/"));
        }
    }

    public record Joined(List<Finding> findings, List<Conflict> conflicts) {
    }

    private final Map<String, List<String>> sourceFiles = new HashMap<>();
    private final List<Finding> code = new ArrayList<>();
    private final List<Finding> others = new ArrayList<>();
    private final List<Conflict> conflicts = new ArrayList<>();

    /** @param sourcePaths every source file that was read, so that evidence from compiled code can point at it */
    public EvidenceJoiner(Collection<String> sourcePaths) {
        for (String path : sourcePaths) {
            sourceFiles.computeIfAbsent(path.substring(path.lastIndexOf('/') + 1), k -> new ArrayList<>()).add(path);
        }
    }

    public EvidenceJoiner source(List<Finding> findings) {
        findings.forEach(f -> code.add(f.withProof(List.of(
                new Evidence(EvidenceLevel.DECLARED, "source code calls " + f.api(), f.location())))));
        return this;
    }

    // ---------------------------------------------------------------- compiled code

    public EvidenceJoiner bytecode(List<Finding> findings) {
        for (List<Finding> site : bySite(findings)) {
            Finding any = site.getFirst();
            boolean reached = any.evidence() == EvidenceLevel.REACHABLE;
            boolean library = any.location().path().contains("!/");
            Evidence evidence = new Evidence(any.evidence(), !reached ? "compiled code calls " + any.api()
                    : library ? "the application can reach this call inside " + any.location().path().replaceAll("!/.*", "")
                    : "the application can reach this call", inSource(any.location()));
            List<Finding> known = library ? List.of() : at(any);
            if (known.isEmpty()) {
                site.forEach(f -> code.add(moved(f).withProof(List.of(evidence))));
                continue;
            }
            boolean unresolved = known.stream().allMatch(f -> f.resolution() == Resolution.UNRESOLVED);
            boolean named = site.stream().allMatch(f -> f.resolution() != Resolution.UNRESOLVED);
            if (unresolved && named) {
                settle(known.getFirst(), site, evidence);
            } else {
                known.forEach(f -> replace(f, plus(f, evidence).withReachable(any.reachable())));
            }
        }
        return this;
    }

    /** Gives an unresolved finding the algorithms that other evidence names. The first one keeps its identity. */
    private void settle(Finding open, List<Finding> named, Evidence... extra) {
        code.remove(open);
        boolean first = true;
        for (Finding n : named) {
            String id = first ? open.id() : Finding.identity(open.location(), open.api(), n.rawValue(), 1);
            Finding settled = open.withAlgorithm(id, n.algorithm(), n.rawValue(), n.evidence() == EvidenceLevel.OBSERVED
                    ? Resolution.PARTIAL : n.resolution()); // a recording shows what happened, not everything that can
            for (Evidence e : extra) {
                settled = plus(settled, e);
            }
            if (n.evidence() == EvidenceLevel.OBSERVED) {
                settled = plus(settled, moved(n).proof().getFirst()).withSeenRunning(true);
            } else {
                settled = settled.withReachable(n.reachable());
            }
            code.add(settled);
            first = false;
        }
    }

    // ---------------------------------------------------------------- running program

    /** @param complete whether the recordings can show {@code getInstance} calls, so that silence means something */
    public EvidenceJoiner runtime(List<Finding> findings, boolean complete) {
        for (List<Finding> site : bySite(findings)) {
            List<Finding> known = at(site.getFirst());
            List<Finding> unmatched = new ArrayList<>();
            for (Finding seen : site) {
                List<Finding> same = known.stream().filter(f -> agrees(f.algorithm(), seen.algorithm())).toList();
                if (same.isEmpty()) {
                    unmatched.add(seen);
                }
                same.forEach(f -> replace(f, plus(f, moved(seen).proof().getFirst()).withSeenRunning(true)));
            }
            if (unmatched.isEmpty()) {
                continue;
            }
            Finding open = known.stream().filter(f -> f.resolution() == Resolution.UNRESOLVED).findFirst().orElse(null);
            if (open != null) {
                settle(open, unmatched);
                continue;
            }
            unmatched.forEach(f -> code.add(moved(f)));
            if (!known.isEmpty() && known.stream().allMatch(f -> f.resolution() == Resolution.RESOLVED)) {
                Finding expected = known.getFirst();
                conflicts.add(new Conflict("The running program used an algorithm the source does not show",
                        "Source gives " + names(known) + " at " + expected.location() + ", but the recording shows " + names(unmatched) + ".",
                        List.of(expected.proof().getFirst(), unmatched.getFirst().proof().getFirst())));
            }
        }
        if (complete) {
            Set<String> observable = Set.of("java.security.", "javax.crypto.", "javax.net.ssl.");
            for (Finding f : List.copyOf(code)) {
                boolean visible = f.api().endsWith(".getInstance") && observable.stream().anyMatch(f.api()::startsWith);
                if (visible && f.seenRunning() == null) {
                    replace(f, f.withSeenRunning(false));
                }
            }
        }
        return this;
    }

    /** The JVM can report less detail than source shows, for example {@code AES} for {@code AES/GCM/NoPadding}. */
    private static boolean agrees(Algorithm expected, Algorithm seen) {
        boolean sameFamily = expected.family().equals(seen.family())
                || seen.family().equals("RSA") && expected.family().startsWith("RSAES-");
        return expected.primitive() != Primitive.UNKNOWN && sameFamily
                && (seen.mode() == null || seen.mode().equals(expected.mode()) || expected.mode() == null)
                && (seen.digest() == null || seen.digest().equals(expected.digest()))
                && (seen.keyBits() == null || expected.keyBits() == null || seen.keyBits().equals(expected.keyBits()))
                && (seen.curve() == null || expected.curve() == null || seen.curve().equals(expected.curve()));
    }

    // ---------------------------------------------------------------- settings and network

    /** A setting that a traced value came from supports that finding. Any other setting is a finding of its own. */
    public EvidenceJoiner config(List<Finding> findings) {
        for (Finding setting : findings) {
            List<Finding> users = code.stream().filter(f -> f.algorithm().family().equals(setting.algorithm().family())
                    && f.trail().stream().map(Step::location).anyMatch(l -> l.path().equals(setting.location().path())
                    && l.line() == setting.location().line())).toList();
            users.forEach(f -> replace(f, plus(f, setting.proof().getFirst())));
            if (users.isEmpty()) {
                others.add(setting);
            }
        }
        return this;
    }

    public EvidenceJoiner network(List<Finding> findings) {
        for (Finding served : findings) {
            String key = fingerprint(served);
            List<Finding> files = key == null ? List.of() : others.stream()
                    .filter(f -> key.equals(fingerprint(f)) && f.algorithm().equals(served.algorithm())).toList();
            Finding joined = served;
            for (Finding file : files) {
                joined = plus(joined, file.proof().getFirst());
            }
            others.removeAll(files);
            others.add(joined);
        }
        return this;
    }

    private static String fingerprint(Finding f) {
        for (Evidence e : f.proof()) {
            int at = e.detail().indexOf("public key SHA-256 ");
            if (at >= 0) {
                return e.detail().substring(at + 19);
            }
        }
        return null;
    }

    /** Compares what each service's settings promise with what its endpoints really do. */
    public EvidenceJoiner compare(List<Service> services) {
        for (Service service : services) {
            List<Finding> settings = others.stream().filter(f -> f.context() == CodeContext.PRODUCTION && service.owns(f)).toList();
            List<Finding> served = others.stream().filter(f -> service.endpoints().contains(f.location().path())).toList();
            if (served.isEmpty()) {
                continue;
            }
            List<Finding> promised = settings.stream().filter(f -> f.ruleId().equals("setting-protocol") && f.algorithm().mode() != null).toList();
            List<Finding> accepted = served.stream().filter(f -> f.api().equals("TLS version")).toList();
            if (!promised.isEmpty() && !accepted.isEmpty()) {
                versions(service, promised, accepted);
            }
            groups(service, settings, served);
            certificates(service, settings, served);
        }
        return this;
    }

    private void versions(Service service, List<Finding> promised, List<Finding> accepted) {
        List<Finding> missing = promised.stream().filter(p -> accepted.stream().noneMatch(a -> a.algorithm().equals(p.algorithm()))).toList();
        List<Finding> extra = accepted.stream().filter(a -> promised.stream().noneMatch(p -> p.algorithm().equals(a.algorithm()))).toList();
        if (missing.isEmpty() && extra.isEmpty()) {
            return;
        }
        String detail = "The settings of " + service.name() + " allow " + names(promised) + ", but the server accepts " + names(accepted) + ".";
        List<Evidence> sides = new ArrayList<>();
        (missing.isEmpty() ? promised : missing).stream().map(f -> f.proof().getFirst()).forEach(sides::add);
        (extra.isEmpty() ? accepted : extra).stream().map(f -> f.proof().getFirst()).forEach(sides::add);
        conflicts.add(new Conflict("The server does not follow its TLS version settings", detail, sides));
    }

    private void groups(Service service, List<Finding> settings, List<Finding> served) {
        List<Finding> hybrid = settings.stream().filter(f -> f.ruleId().equals("setting-group") && WireNames.isHybrid(f.rawValue())).toList();
        List<Finding> exchanges = served.stream().filter(f -> f.api().contains("key exchange") && !f.api().startsWith("SSH")).toList();
        if (!hybrid.isEmpty() && !exchanges.isEmpty() && exchanges.stream().noneMatch(f -> f.algorithm().family().equals("ML-KEM"))) {
            conflicts.add(new Conflict("Post-quantum key exchange is switched on in the settings but the server refuses it",
                    "The settings of " + service.name() + " list " + hybrid.getFirst().rawValue() + ", but the server accepts only " + names(exchanges) + ".",
                    List.of(hybrid.getFirst().proof().getFirst(), exchanges.getFirst().proof().getFirst())));
        }
    }

    private void certificates(Service service, List<Finding> settings, List<Finding> served) {
        for (Finding shown : served) {
            if (!shown.api().startsWith("certificate ")) {
                continue;
            }
            settings.stream().filter(f -> f.api().equals(shown.api()) && !java.util.Objects.equals(fingerprint(f), fingerprint(shown))).findFirst()
                    .ifPresent(file -> conflicts.add(new Conflict("The server presents a different certificate from the one in the project",
                            "Both are for " + shown.api().substring(12) + " in " + service.name() + ", but their keys differ: "
                                    + file.algorithm().displayName() + " in the file and " + shown.algorithm().displayName() + " from the server.",
                            List.of(file.proof().getFirst(), shown.proof().getLast()))));
        }
    }

    // ---------------------------------------------------------------- result

    public Joined result() {
        List<Finding> all = new ArrayList<>(code);
        all.addAll(others);
        all.sort(Comparator.comparing((Finding f) -> f.location().path()).thenComparingInt(f -> f.location().line()));
        return new Joined(all, conflicts);
    }

    private static String names(List<Finding> findings) {
        return findings.stream().map(f -> f.algorithm().displayName()).collect(Collectors.toCollection(TreeSet::new))
                .stream().collect(Collectors.joining(", "));
    }

    private static Finding plus(Finding f, Evidence e) {
        List<Evidence> all = new ArrayList<>(f.proof());
        all.add(e);
        return f.withProof(all);
    }

    private void replace(Finding before, Finding after) {
        for (int i = 0; i < code.size(); i++) {
            if (code.get(i) == before) {
                code.set(i, after);
                return;
            }
        }
        // It was already changed by earlier evidence at the same site, so find it by identity.
        for (int i = 0; i < code.size(); i++) {
            if (code.get(i).id().equals(before.id())) {
                Finding current = code.get(i);
                List<Evidence> merged = new ArrayList<>(new LinkedHashSet<>(current.proof()));
                merged.addAll(after.proof().stream().filter(e -> !current.proof().contains(e)).toList());
                Finding joined = current.withProof(merged);
                joined = after.reachable() == null ? joined : joined.withReachable(after.reachable());
                code.set(i, after.seenRunning() == null ? joined : joined.withSeenRunning(after.seenRunning()));
                return;
            }
        }
    }

    private static List<List<Finding>> bySite(List<Finding> findings) {
        Map<String, List<Finding>> sites = new java.util.LinkedHashMap<>();
        findings.forEach(f -> sites.computeIfAbsent(f.location() + "|" + f.location().symbol() + "|" + f.api(), k -> new ArrayList<>()).add(f));
        return List.copyOf(sites.values());
    }

    /** Findings already known for the same call: same file and API, on the same line or close to it in the same method. */
    private List<Finding> at(Finding f) {
        String path = inSource(f.location()).path();
        Predicate<Finding> sameCall = k -> k.api().equals(f.api())
                && (k.location().path().equals(path) || k.location().path().endsWith("!/" + path));
        List<Finding> exact = code.stream().filter(sameCall).filter(k -> k.location().line() == f.location().line()).toList();
        if (!exact.isEmpty()) {
            return exact;
        }
        Set<Integer> near = new HashSet<>();
        code.stream().filter(sameCall).filter(k -> k.location().symbol().equals(f.location().symbol()))
                .map(k -> k.location().line()).filter(l -> Math.abs(l - f.location().line()) <= LINE_SLACK).forEach(near::add);
        return near.size() != 1 ? List.of() : code.stream().filter(sameCall)
                .filter(k -> near.contains(k.location().line()) && k.location().symbol().equals(f.location().symbol())).toList();
    }

    private Finding moved(Finding f) {
        Location at = inSource(f.location());
        return new Finding(f.id(), f.ruleId(), f.api(), f.algorithm(), f.rawValue(), f.resolution(), f.evidence(), f.context(), at,
                f.typeConfidence(), f.trail(), f.proof().stream().map(e -> new Evidence(e.level(), e.detail(), inSource(e.location()))).toList(), f.reachable(), f.seenRunning());
    }

    /** Points a location in compiled code, such as {@code com/acme/Pay.java}, at the project's own file. */
    private Location inSource(Location l) {
        if (l.path().contains("!/")) {
            return l;
        }
        List<String> sameName = sourceFiles.getOrDefault(l.path().substring(l.path().lastIndexOf('/') + 1), List.of());
        List<String> matches = sameName.stream().filter(p -> p.endsWith("/" + l.path()) || p.equals(l.path())).toList();
        return matches.size() == 1 ? new Location(matches.getFirst(), l.line(), l.symbol()) : l;
    }
}
