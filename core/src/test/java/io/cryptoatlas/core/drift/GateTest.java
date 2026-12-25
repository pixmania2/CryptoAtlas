package io.cryptoatlas.core.drift;

import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.drift.Policy.Exemption;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GateTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 15);

    private static Use use(String algorithm, Verdict verdict, String path, String symbol) {
        return new Use("CA-" + Integer.toHexString((algorithm.replaceAll("\\d+$", "") + path + symbol).hashCode()), algorithm, verdict, "KeyPairGenerator.getInstance", path, 7, symbol);
    }

    private static Use rsa(String path, String symbol) {
        return use("RSA-2048", Verdict.QUANTUM, path, symbol);
    }

    private static Exemption exemption(String algorithm, String path, String until) {
        return new Exemption(null, algorithm, path, "Ada", "The partner moves in spring", LocalDate.parse(until));
    }

    private static Gate gate(List<Use> before, List<Use> after, Policy policy) {
        return Gate.check(Comparison.between(before, after), after, policy, TODAY);
    }

    @Test
    void onlyWhatIsNewStopsAChange() {
        Use old = rsa("a/Old.java", "Old#make");
        Use added = rsa("a/New.java", "New#make");
        assertTrue(gate(List.of(old), List.of(old), Policy.DEFAULT).passes());
        assertEquals(List.of(added), gate(List.of(old), List.of(old, added), Policy.DEFAULT).blocked());
        assertTrue(gate(List.of(old), List.of(old, use("ML-KEM-768", Verdict.OK, "a/New.java", "New#x")), Policy.DEFAULT).passes());
    }

    @Test
    void movedCodeIsNotNewButACopyIs() {
        Use old = rsa("a/Keys.java", "Keys#make");
        Use otherMethod = rsa("a/Keys.java", "Keys#create");
        Use otherFolder = rsa("b/Keys.java", "Keys#make");
        Use renamed = rsa("a/KeyFactory.java", "KeyFactory#make");
        assertEquals(1, Comparison.between(List.of(old), List.of(otherMethod)).moved().size());
        assertEquals(1, Comparison.between(List.of(old), List.of(otherFolder)).moved().size());
        assertEquals(1, Comparison.between(List.of(old), List.of(renamed), Map.of("a/Keys.java", "a/KeyFactory.java")).moved().size());
        assertEquals(List.of(renamed), Comparison.between(List.of(old), List.of(renamed)).added(), "nothing says that these belong together");
        assertEquals(List.of(otherFolder), Comparison.between(List.of(old), List.of(old, otherFolder)).added());
    }

    @Test
    void settingsWithoutAMethodAreNotMatchedAcrossFiles() {
        assertEquals(1, Comparison.between(List.of(rsa("a.yaml", "")), List.of(rsa("b.yaml", ""))).added().size());
    }

    @Test
    void aSmallerKeyInTheSameCallIsNew() {
        Use before = use("RSA-4096", Verdict.QUANTUM, "a/Keys.java", "Keys#make");
        Use after = use("RSA-1024", Verdict.WEAK, "a/Keys.java", "Keys#make");
        assertEquals(before.id(), after.id());
        assertEquals(List.of(after), gate(List.of(before), List.of(after), Policy.DEFAULT).blocked());
    }

    @Test
    void anExceptionCountsUntilItsLastDay() {
        Use added = rsa("partner/Keys.java", "Keys#make");
        Policy today = Policy.DEFAULT.withExceptions(List.of(exemption("RSA-*", "partner/*", "2027-01-15")));
        Policy yesterday = Policy.DEFAULT.withExceptions(List.of(exemption("RSA-*", "partner/*", "2027-01-14")));
        assertTrue(gate(List.of(), List.of(added), today).passes());
        assertEquals(1, gate(List.of(), List.of(added), today).excused().size());
        assertFalse(gate(List.of(), List.of(added), yesterday).passes());
        assertTrue(gate(List.of(added), List.of(added), yesterday).passes(), "old problems do not block work");
        assertEquals(1, gate(List.of(added), List.of(added), yesterday).overdue().size());
        assertEquals(0, gate(List.of(added), List.of(), yesterday).overdue().size());
        assertFalse(gate(List.of(), List.of(rsa("shop/Keys.java", "Keys#make")), today).passes());
    }

    @Test
    void thePolicyDecidesWhatCounts() {
        Use ecdh = use("ECDH-X25519", Verdict.QUANTUM, "a.conf", "");
        Use unknown = use("unresolved", Verdict.UNKNOWN, "a/A.java", "A#b");
        assertTrue(gate(List.of(), List.of(ecdh), new Policy(Policy.DEFAULT.block(), List.of("ecdh-*"), List.of())).passes());
        assertEquals(List.of(unknown), gate(List.of(), List.of(unknown), Policy.DEFAULT).unclear());
        assertFalse(gate(List.of(), List.of(unknown), new Policy(Set.of(Verdict.UNKNOWN), List.of(), List.of())).passes());
        assertFalse(Policy.matches("RSA.1024", "RSA-1024"));
        assertFalse(Policy.matches("RSA-1024", "RSA-10240"));
    }
}
