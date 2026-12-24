package io.cryptoatlas.core.join;

import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.AlgorithmNames;
import io.cryptoatlas.core.model.Component;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Evidence;
import io.cryptoatlas.core.model.EvidenceLevel;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.Resolution;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvidenceJoinerTest {

    private static final String DIGEST = "java.security.MessageDigest.getInstance";
    private static final String CIPHER = "javax.crypto.Cipher.getInstance";
    private static final String SOURCE = "app/src/main/java/com/acme/Pay.java";
    private static final String COMPILED = "com/acme/Pay.java";

    private static Finding finding(EvidenceLevel level, String api, Algorithm algorithm, String path, int line) {
        boolean unknown = algorithm.family().equals(AlgorithmNames.unknown(null).family());
        Location at = new Location(path, line, "Pay#run");
        return new Finding(Finding.identity(at, api, algorithm.displayName(), 1), "rule", api, algorithm, algorithm.displayName(),
                unknown ? Resolution.UNRESOLVED : Resolution.RESOLVED, level, CodeContext.PRODUCTION, at, true, List.of())
                .withProof(List.of(new Evidence(level, "seen by " + level, at)));
    }

    private static Finding source(Algorithm a, int line) {
        return finding(EvidenceLevel.DECLARED, DIGEST, a, SOURCE, line);
    }

    private static Finding running(Algorithm a, int line) {
        return finding(EvidenceLevel.OBSERVED, DIGEST, a, COMPILED, line).withSeenRunning(true);
    }

    private static EvidenceJoiner joiner() {
        return new EvidenceJoiner(List.of(SOURCE));
    }

    @Test
    void oneCallSeenThreeWaysIsOneFinding() {
        Finding declared = source(AlgorithmNames.digest("SHA-256"), 10);
        List<Finding> all = joiner().source(List.of(declared))
                .bytecode(List.of(finding(EvidenceLevel.REACHABLE, DIGEST, AlgorithmNames.digest("SHA-256"), COMPILED, 10).withReachable(true)))
                .runtime(List.of(running(AlgorithmNames.digest("SHA-256"), 10)), true).result().findings();

        assertEquals(1, all.size());
        Finding f = all.getFirst();
        assertEquals(declared.id(), f.id());
        assertEquals(List.of(EvidenceLevel.DECLARED, EvidenceLevel.REACHABLE, EvidenceLevel.OBSERVED), f.proof().stream().map(Evidence::level).toList());
        assertEquals(true, f.reachable());
        assertEquals(true, f.seenRunning());
        assertTrue(f.proof().stream().allMatch(e -> e.location().path().equals(SOURCE)), "evidence points at the project's file");
    }

    @Test
    void aRecordingNamesWhatSourceCannot() {
        Finding open = source(AlgorithmNames.unknown(null), 10);
        List<Finding> all = joiner().source(List.of(open))
                .runtime(List.of(running(AlgorithmNames.digest("MD5"), 10), running(AlgorithmNames.digest("SHA-1"), 10)), true).result().findings();

        assertEquals(List.of("MD5", "SHA-1"), all.stream().map(f -> f.algorithm().displayName()).toList());
        assertTrue(all.stream().allMatch(f -> f.resolution() == Resolution.PARTIAL), "other values may appear another day");
        assertTrue(all.stream().anyMatch(f -> f.id().equals(open.id())), "decisions about the finding stay attached to it");
    }

    @Test
    void silenceMeansNotSeenOnlyWhenTheRecordingCouldShowIt() {
        Finding f = source(AlgorithmNames.digest("MD5"), 10);

        assertEquals(false, joiner().source(List.of(f)).runtime(List.of(), true).result().findings().getFirst().seenRunning());
        assertNull(joiner().source(List.of(f)).runtime(List.of(), false).result().findings().getFirst().seenRunning());
        Finding library = finding(EvidenceLevel.DECLARED, "com.google.common.hash.Hashing.sha1", AlgorithmNames.digest("SHA-1"), SOURCE, 12);
        assertNull(joiner().source(List.of(library)).runtime(List.of(), true).result().findings().getFirst().seenRunning());
    }

    @Test
    void reportsAnAlgorithmThatSourceRulesOut() {
        EvidenceJoiner.Joined joined = joiner().source(List.of(source(AlgorithmNames.digest("SHA-256"), 10)))
                .runtime(List.of(running(AlgorithmNames.digest("MD5"), 10)), true).result();

        assertEquals(2, joined.findings().size());
        assertEquals("The running program used an algorithm the source does not show", joined.conflicts().getFirst().title());
    }

    @Test
    void aCipherNamedWithoutItsModeAgreesWithSource() {
        Finding gcm = finding(EvidenceLevel.DECLARED, CIPHER, AlgorithmNames.cipher("AES/GCM/NoPadding"), SOURCE, 10);
        Finding seen = finding(EvidenceLevel.OBSERVED, CIPHER, AlgorithmNames.cipher("AES").withMode(null, null), COMPILED, 10);

        EvidenceJoiner.Joined joined = joiner().source(List.of(gcm)).runtime(List.of(seen), true).result();

        assertEquals(List.of(), joined.conflicts());
        assertEquals(List.of("AES-GCM"), joined.findings().stream().map(f -> f.algorithm().displayName()).toList());
    }

    @Test
    void aServerThatFollowsItsSettingsIsNoConflict() {
        Finding setting = setting("setting-protocol", AlgorithmNames.protocol("TLSv1.3"), "TLSv1.3");
        Finding same = served("TLS version", AlgorithmNames.protocol("TLSv1.3"));
        Finding older = served("TLS version", AlgorithmNames.protocol("TLSv1.2"));
        Component pay = new Component("pay", Component.Kind.SERVICE, List.of("app"), List.of("tls://pay:443"), List.of());
        Component other = new Component("other", Component.Kind.SERVICE, List.of("elsewhere"), List.of("tls://pay:443"), List.of());

        assertEquals(0, joiner().config(List.of(setting)).network(List.of(same)).compare(List.of(pay)).result().conflicts().size());
        assertEquals(1, joiner().config(List.of(setting)).network(List.of(same, older)).compare(List.of(pay)).result().conflicts().size());
        assertEquals(0, joiner().config(List.of(setting)).network(List.of(older)).compare(List.of(other)).result().conflicts().size(),
                "settings of another service say nothing about this server");
    }

    private static Finding setting(String rule, Algorithm a, String raw) {
        Location at = new Location("app/application.yml", 3, "server.ssl.enabled-protocols");
        return new Finding("CA-1", rule, "server.ssl.enabled-protocols", a, raw, Resolution.RESOLVED, EvidenceLevel.CONFIGURED,
                CodeContext.PRODUCTION, at, true, List.of()).withProof(List.of(new Evidence(EvidenceLevel.CONFIGURED, "set to " + raw, at)));
    }

    private static Finding served(String api, Algorithm a) {
        Location at = new Location("tls://pay:443", 0, api);
        return new Finding(Finding.identity(at, api, a.displayName(), 1), "network", api, a, a.displayName(), Resolution.RESOLVED,
                EvidenceLevel.NEGOTIATED, CodeContext.PRODUCTION, at, true, List.of())
                .withProof(List.of(new Evidence(EvidenceLevel.NEGOTIATED, "the server accepts " + a.displayName(), at)));
    }
}
