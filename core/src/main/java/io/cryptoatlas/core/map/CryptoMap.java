package io.cryptoatlas.core.map;

import io.cryptoatlas.core.algorithm.Verdict;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** How the parts of one or more systems, their keys, their servers and their algorithms connect. */
public record CryptoMap(List<Node> nodes, List<Edge> edges) {

    public enum Kind {
        PROJECT, MODULE, SERVICE, ENDPOINT, KEY, LIBRARY, ALGORITHM
    }

    public enum Link {
        /** A part is built from another part. */
        DEPENDS_ON,
        /** A part contains a library that it can really reach cryptography in. */
        INCLUDES,
        /** A part answers at an address. */
        SERVES,
        /** A part's files hold a key or certificate. */
        HOLDS,
        /** A server shows a certificate to its clients. */
        PRESENTS,
        USES
    }

    /**
     * @param key      identity; the same key, server, library or algorithm has the same one in every scan
     * @param verdict  the worst of its findings; null when it has none
     * @param findings what was found there, written as {@code scope/finding}
     */
    public record Node(String key, Kind kind, String label, String detail, Verdict verdict, List<String> findings) {
        public Node {
            findings = List.copyOf(findings);
        }
    }

    /** @param findings the findings behind this link, written as {@code scope/finding}; empty when it comes from build files */
    public record Edge(String from, String to, Link link, List<String> findings) {
        public Edge {
            findings = List.copyOf(findings);
        }
    }

    public CryptoMap {
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
    }

    /** Joins the maps of several systems. What they share, such as a certificate or an algorithm, becomes one node. */
    public static CryptoMap merge(Collection<CryptoMap> maps) {
        Map<String, Node> nodes = new LinkedHashMap<>();
        Map<List<Object>, Edge> edges = new LinkedHashMap<>();
        for (CryptoMap map : maps) {
            map.nodes.forEach(n -> nodes.merge(n.key, n, (a, b) ->
                    new Node(a.key, a.kind, a.label, a.detail, worst(a.verdict, b.verdict), both(a.findings, b.findings))));
            map.edges.forEach(e -> edges.merge(List.of(e.from, e.to, e.link), e, (a, b) ->
                    new Edge(a.from, a.to, a.link, both(a.findings, b.findings))));
        }
        return new CryptoMap(List.copyOf(nodes.values()), List.copyOf(edges.values()));
    }

    static Verdict worst(Verdict a, Verdict b) {
        return a == null ? b : b == null || a.compareTo(b) <= 0 ? a : b;
    }

    private static List<String> both(List<String> a, List<String> b) {
        Set<String> all = new LinkedHashSet<>(a);
        all.addAll(b);
        return new ArrayList<>(all);
    }
}
