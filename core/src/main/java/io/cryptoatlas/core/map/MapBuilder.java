package io.cryptoatlas.core.map;

import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.map.CryptoMap.Edge;
import io.cryptoatlas.core.map.CryptoMap.Kind;
import io.cryptoatlas.core.map.CryptoMap.Link;
import io.cryptoatlas.core.map.CryptoMap.Node;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Component;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.LibraryUse;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.ScanResult;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Draws the map of one scan. Test code is left out, because it says nothing about the running system. */
public final class MapBuilder {

    private static final String SIGNATURE = "signature on ";
    private static final String CERTIFICATE = "certificate ";

    private static final class Draft {
        private final Kind kind;
        private String label;
        private String detail;
        private Verdict verdict;
        private final Set<String> findings = new LinkedHashSet<>();

        private Draft(Kind kind, String label, String detail) {
            this.kind = kind;
            this.label = label;
            this.detail = detail;
        }
    }

    private final String scope;
    private final ScanResult result;
    private final Map<String, Draft> nodes = new LinkedHashMap<>();
    private final Map<List<Object>, Set<String>> edges = new LinkedHashMap<>();
    /** The key node for a certificate name in a file or on a server, so that its signature joins it. */
    private final Map<String, String> certificates = new HashMap<>();

    private MapBuilder(ScanResult result, String scope) {
        this.result = result;
        this.scope = scope;
    }

    /** @param scope names this scan, so that parts with the same name in two systems stay apart */
    public static CryptoMap build(ScanResult result, String scope) {
        return new MapBuilder(result, scope).build();
    }

    /** The part of the system that a finding belongs to: the one whose path claims it most closely. */
    public static Component owner(List<Component> components, Location at) {
        String path = at.path();
        for (Component c : components) {
            if (c.endpoints().contains(path)) {
                return c;
            }
        }
        boolean file = !path.contains("://") && !path.contains("!/") && !path.startsWith("certificate:");
        if (file) {
            return components.stream().max(Comparator.comparingInt((Component c) -> c.claim(path))
                    .thenComparing(c -> c.kind() == Component.Kind.SERVICE)).orElse(null);
        }
        // Libraries and recorded connections do not say which part they belong to, unless only one can run.
        List<Component> services = components.stream().filter(c -> c.kind() == Component.Kind.SERVICE).toList();
        return services.size() == 1 ? services.getFirst() : components.isEmpty() ? null : components.getFirst();
    }

    private CryptoMap build() {
        List<Component> parts = result.components();
        for (Component c : parts) {
            nodes.put(key(c), new Draft(Kind.valueOf(c.kind().name()), c.name(), String.join(", ", c.paths())));
            c.endpoints().forEach(e -> link(key(c), endpoint(e), Link.SERVES, null));
        }
        for (Component c : parts) {
            parts.stream().filter(other -> c.dependsOn().contains(other.name())).forEach(other -> link(key(c), key(other), Link.DEPENDS_ON, null));
        }
        for (LibraryUse l : result.coverage().libraries()) {
            Component user = owner(parts, new Location(l.library() + "!/", 0, ""));
            if (l.reached() > 0 && user != null) {
                String library = library(l.library());
                nodes.get(library).detail = l.reached() + " of " + l.calls() + " crypto calls reachable";
                link(key(user), library, Link.INCLUDES, null);
            }
        }
        List<Finding> findings = result.findings().stream().filter(f -> f.context() == CodeContext.PRODUCTION).toList();
        for (Finding f : findings) {
            if (isKey(f) && !f.api().startsWith(SIGNATURE)) {
                certificates.putIfAbsent(f.location().path() + "|" + f.api(), keyNode(f));
            }
        }
        findings.forEach(this::add);

        List<Node> all = new ArrayList<>();
        nodes.forEach((key, d) -> all.add(new Node(key, d.kind, d.label, d.detail, d.verdict, List.copyOf(d.findings))));
        List<Edge> links = new ArrayList<>();
        edges.forEach((e, ids) -> links.add(new Edge((String) e.get(0), (String) e.get(1), (Link) e.get(2), List.copyOf(ids))));
        return new CryptoMap(all, links);
    }

    private void add(Finding f) {
        Component part = owner(result.components(), f.location());
        String path = f.location().path();
        String algorithm = "algorithm:" + f.algorithm().displayName();
        nodes.computeIfAbsent(algorithm, k -> new Draft(Kind.ALGORITHM, f.algorithm().displayName(), f.algorithm().primitive().cycloneDx()));

        String user = part == null ? null : key(part);
        if (path.contains("!/")) {
            String library = library(path.substring(0, path.indexOf("!/")));
            if (user != null) {
                link(user, library, Link.INCLUDES, f);
            }
            user = library;
        } else if (path.contains("://") && !path.equals(Location.INCOMING)) {
            String server = endpoint(path);
            if (part != null && part.endpoints().contains(path)) {
                link(user, server, Link.SERVES, f);
            }
            user = server;
        }
        if (isKey(f)) {
            String key = keyNode(f);
            if (user != null) {
                link(user, key, nodes.get(user).kind == Kind.ENDPOINT ? Link.PRESENTS : Link.HOLDS, f);
            }
            mark(user, f);
            user = key;
        }
        if (user != null) {
            link(user, algorithm, Link.USES, f);
        }
        mark(user, f);
        mark(algorithm, f);
        if (part != null) {
            mark(key(part), f);
        }
    }

    /** Whether a finding is about a key, a key store or a certificate, and not about code that uses one. */
    public static boolean isKey(Finding f) {
        return f.ruleId().equals("key-file") || isCertificate(f);
    }

    public static boolean isCertificate(Finding f) {
        return f.api().startsWith(CERTIFICATE) || f.api().startsWith(SIGNATURE + CERTIFICATE) || f.location().path().startsWith("certificate:");
    }

    private String keyNode(Finding f) {
        String what = f.api().startsWith(SIGNATURE) ? f.api().substring(SIGNATURE.length()) : f.api();
        String path = f.location().path();
        String known = certificates.get(path + "|" + what);
        String print = f.publicKey();
        String key = known != null ? known : "key:" + (print != null ? print : scope + ":" + path + ":" + what);
        boolean named = what.startsWith(CERTIFICATE);
        String label = named ? what.substring(CERTIFICATE.length()) : path.startsWith("certificate:") ? f.location().symbol()
                : path.substring(path.lastIndexOf('/') + 1);
        Draft draft = nodes.computeIfAbsent(key, k -> new Draft(Kind.KEY, label, named ? "certificate" : what));
        if (named && !draft.detail.equals("certificate")) { // a certificate's name says more than its key file's
            draft.label = label;
            draft.detail = "certificate";
        }
        return key;
    }

    private String endpoint(String address) {
        String key = "endpoint:" + address;
        nodes.computeIfAbsent(key, k -> new Draft(Kind.ENDPOINT, address.replaceFirst("^\\w+://", ""), address.startsWith("ssh") ? "SSH" : "TLS"));
        return key;
    }

    private String library(String jar) {
        String key = "library:" + jar;
        nodes.computeIfAbsent(key, k -> new Draft(Kind.LIBRARY, jar, "library"));
        return key;
    }

    private String key(Component c) {
        return "part:" + scope + ":" + c.name();
    }

    private void link(String from, String to, Link link, Finding because) {
        Set<String> ids = edges.computeIfAbsent(List.of(from, to, link), k -> new LinkedHashSet<>());
        if (because != null) {
            ids.add(scope + "/" + because.id());
        }
    }

    private void mark(String key, Finding f) {
        if (key != null) {
            Draft draft = nodes.get(key);
            draft.verdict = CryptoMap.worst(draft.verdict, f.algorithm().verdict());
            draft.findings.add(scope + "/" + f.id());
        }
    }
}
