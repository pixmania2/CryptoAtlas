package io.cryptoatlas.collector;

import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.drift.Policy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PolicyFileTest {

    @Test
    void readsThePolicyAndItsExceptions() throws Exception {
        Policy policy = PolicyFile.parse("""
                policy:
                  block: [weak, unknown]
                  allow: ["RSA-*"]
                exceptions:
                  - {algorithm: MD5, path: "legacy/*", owner: Ada, reason: Old files, until: 2027-06-30}
                  - {id: CA-1, owner: Grace, reason: Partner, until: "2027-01-01"}
                """);
        assertEquals(Set.of(Verdict.WEAK, Verdict.UNKNOWN), policy.block());
        assertEquals(List.of("RSA-*"), policy.allow());
        assertEquals(LocalDate.of(2027, 6, 30), policy.exceptions().get(0).until());
        assertEquals(LocalDate.of(2027, 1, 1), policy.exceptions().get(1).until());
        assertEquals("MD5 in legacy/*", policy.exceptions().get(0).subject());
    }

    @Test
    void aProjectWithoutAPolicyGetsTheUsualOne() throws Exception {
        assertEquals(Policy.DEFAULT, PolicyFile.parse(null));
        assertEquals(Policy.DEFAULT, PolicyFile.parse(""));
        assertEquals(Policy.DEFAULT, PolicyFile.parse("services: []"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "exceptions: [{algorithm: MD5, reason: x, until: 2027-06-30}]",
            "exceptions: [{algorithm: MD5, owner: x, until: 2027-06-30}]",
            "exceptions: [{algorithm: MD5, owner: x, reason: x}]",
            "exceptions: [{algorithm: MD5, owner: ' ', reason: x, until: 2027-06-30}]",
            "exceptions: [{owner: x, reason: x, until: 2027-06-30}]",
            "exceptions: [{algorithm: MD5, owner: x, reason: x, until: soon}]",
            "exceptions: [{algorithm: MD5, owner: x, reason: x, untill: 2027-06-30}]",
            "exceptions: MD5", "policy: {blocks: [weak]}", "policy: {block: [broken]}", "policy: {allow: RSA}", "policy: [", "policy: weak"})
    void aMistakeIsAnError(String yaml) {
        assertThrows(IOException.class, () -> PolicyFile.parse(yaml));
    }
}
