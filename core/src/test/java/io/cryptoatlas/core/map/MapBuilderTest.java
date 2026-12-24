package io.cryptoatlas.core.map;

import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.AlgorithmNames;
import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.map.CryptoMap.Edge;
import io.cryptoatlas.core.map.CryptoMap.Link;
import io.cryptoatlas.core.map.CryptoMap.Node;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Component;
import io.cryptoatlas.core.model.Coverage;
import io.cryptoatlas.core.model.Evidence;
import io.cryptoatlas.core.model.EvidenceLevel;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.LibraryUse;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.Resolution;
import io.cryptoatlas.core.model.ScanResult;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapBuilderTest {

    private static final Algorithm MD5 = AlgorithmNames.digest("MD5");
    private static final Algorithm SHA256 = AlgorithmNames.digest("SHA-256");
    private static final Algorithm RSA = AlgorithmNames.signature("SHA256withRSA");
    private int next;

    @Test
    void linksAServerAndItsKeyStoreThroughTheCertificateTheyShare() {
        CryptoMap map = MapBuilder.build(scan(List.of(
                key("certificate CN=pay", "app/pay.p12", "aa11"),
                key("signature on certificate CN=pay", "app/pay.p12", null),
                key("certificate CN=pay", "tls://pay:443", "aa11"))), "s1");

        List<Node> keys = map.nodes().stream().filter(n -> n.kind() == CryptoMap.Kind.KEY).toList();
        assertEquals(1, keys.size());
        assertEquals("CN=pay", keys.getFirst().label());
        assertEquals(3, keys.getFirst().findings().size());
        assertTrue(linked(map, "pay", "CN=pay", Link.HOLDS));
        assertTrue(linked(map, "pay:443", "CN=pay", Link.PRESENTS));
        assertTrue(linked(map, "pay", "pay:443", Link.SERVES));
    }

    @Test
    void givesEachFindingToTheClosestPartAndShowsTheWorstVerdict() {
        CryptoMap map = MapBuilder.build(scan(List.of(
                use(MD5, "ledger/src/A.java", CodeContext.PRODUCTION),
                use(SHA256, "ledger/src/B.java", CodeContext.PRODUCTION),
                use(SHA256, "deploy/x.conf", CodeContext.PRODUCTION),
                use(MD5, "app/src/test/T.java", CodeContext.TEST),
                use(MD5, "codec.jar!/org/D.java", CodeContext.PRODUCTION))), "s1");

        assertEquals(Verdict.WEAK, node(map, "ledger").verdict());
        assertEquals(2, node(map, "ledger").findings().size());
        assertEquals(Verdict.OK, node(map, "shop").verdict());
        assertTrue(linked(map, "pay", "ledger", Link.DEPENDS_ON));
        assertTrue(linked(map, "pay", "codec.jar", Link.INCLUDES));
        assertTrue(linked(map, "codec.jar", "MD5", Link.USES));
        assertEquals("1 of 5 crypto calls reachable", node(map, "codec.jar").detail());
        assertTrue(map.edges().stream().noneMatch(e -> e.from().equals("part:s1:pay") && e.to().equals("algorithm:MD5"))); // only its test does
    }

    @Test
    void mergesWhatTwoSystemsShareAndKeepsTheirPartsApart() {
        CryptoMap one = MapBuilder.build(scan(List.of(key("certificate CN=root", "app/ca.pem", "ff"))), "s1");
        CryptoMap two = MapBuilder.build(scan(List.of(key("certificate CN=root", "app/ca.pem", "ff"))), "s2");

        CryptoMap map = CryptoMap.merge(List.of(one, two));

        assertEquals(1, map.nodes().stream().filter(n -> n.kind() == CryptoMap.Kind.KEY).count());
        assertEquals(2, node(map, "CN=root").findings().size());
        assertEquals(2, map.nodes().stream().filter(n -> n.label().equals("pay")).count());
        assertEquals(2, map.edges().stream().filter(e -> e.link() == Link.HOLDS).count());
    }

    private ScanResult scan(List<Finding> findings) {
        Coverage coverage = new Coverage(1, List.of(), List.of(), Map.of())
                .with(1, List.of(new LibraryUse("codec.jar", 5, 1), new LibraryUse("unused.jar", 9, 0)), List.of());
        List<Component> parts = List.of(
                new Component("shop", Component.Kind.PROJECT, List.of(""), List.of(), List.of()),
                new Component("pay", Component.Kind.SERVICE, List.of("app"), List.of("tls://pay:443"), List.of("ledger")),
                new Component("ledger", Component.Kind.MODULE, List.of("ledger"), List.of(), List.of()));
        return new ScanResult("shop", "test", Instant.EPOCH, 1, findings, coverage, List.of(), parts);
    }

    private Finding key(String api, String path, String print) {
        Finding f = finding(path.contains("://") ? "network" : "key-file", api, RSA, path, CodeContext.PRODUCTION);
        return f.withProof(List.of(new Evidence(f.evidence(), Evidence.withPublicKey(api, print), f.location())));
    }

    private Finding use(Algorithm algorithm, String path, CodeContext context) {
        return finding("digest", "java.security.MessageDigest.getInstance", algorithm, path, context);
    }

    private Finding finding(String rule, String api, Algorithm algorithm, String path, CodeContext context) {
        return new Finding("CA-" + next++, rule, api, algorithm, "x", Resolution.RESOLVED, EvidenceLevel.CONFIGURED, context,
                new Location(path, 0, api), true, List.of());
    }

    private static Node node(CryptoMap map, String label) {
        return map.nodes().stream().filter(n -> n.label().equals(label)).findFirst().orElseThrow();
    }

    private static boolean linked(CryptoMap map, String from, String to, Link link) {
        for (Edge e : map.edges()) {
            if (e.link() == link && e.from().equals(node(map, from).key()) && e.to().equals(node(map, to).key())) {
                return true;
            }
        }
        return false;
    }
}
