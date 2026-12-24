package io.cryptoatlas.core.risk;

import io.cryptoatlas.core.Sample;
import io.cryptoatlas.core.model.Component.Facts;
import io.cryptoatlas.core.risk.Input.Origin;
import io.cryptoatlas.core.risk.RiskEngine.Score;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RiskEngineTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 1);
    private final RiskEngine engine = new RiskEngine(Assumptions.START, TODAY);

    /** The survey's own ranges, so that nobody can quietly bend the curve. */
    @Test
    void theChanceFitsTheSurveyItIsBasedOn() {
        assertEquals(0.5, QDay.chanceBefore(2038, 2038), 1e-6);
        assertBetween(0.28, 0.49, QDay.chanceBefore(2036, QDay.MIDDLE));
        assertBetween(0.51, 0.70, QDay.chanceBefore(2041, QDay.MIDDLE));
        assertBetween(0.45, 0.52, QDay.chanceBefore(2036, QDay.EARLY));
        assertBetween(0.26, 0.30, QDay.chanceBefore(2036, QDay.LATE));
        assertEquals(0, QDay.chanceBefore(2026, 2038));
        assertEquals(2038, QDay.yearOf(0.5, 2038), 0.01);
    }

    @Test
    void scoresTheThreeProblemsApart() {
        List<Subject> all = subjects(new Sample().part("pay").use(Sample.ECDH, "pay/A").use(Sample.RSA_SIGNATURE, "pay/B")
                .use(Sample.MD5, "pay/C").use(Sample.SHA256, "pay/D").test(Sample.MD5, "pay/T"), Map.of());

        assertEquals(List.of(List.of(Threat.READ_LATER), List.of(Threat.FORGED_LATER), List.of(Threat.WEAK_TODAY), List.of()),
                all.stream().map(Subject::threats).toList());
        Score read = engine.scores(all.getFirst()).getFirst();
        assertEquals(2027 + 5 + 10, read.until(), 1e-9);
        assertEquals(100 * QDay.chanceBefore(2042, 2038) * 0.5, read.value(), 1e-9);
        assertEquals(2027 + 5 + 1, engine.scores(all.get(1)).getFirst().until(), 1e-9);
        assertEquals(50, engine.scores(all.get(2)).getFirst().value(), 1e-9);
    }

    /** What the milestone promises: every score follows from the inputs that are shown with it, and from nothing else. */
    @Test
    void everyScoreCanBeWorkedOutAgainFromItsInputs() {
        Sample sample = new Sample().part("pay", new Facts(null, 0.9, 25.0, 3.0), List.of("tls://pay:443"), "ledger").part("ledger")
                .use(Sample.ECDH, "pay/A").use(Sample.RSA_SIGNATURE, "ledger/B").use(Sample.MD5, "ledger/C")
                .certificate("pay/pay.p12", Sample.KEY, LocalDate.of(2049, 1, 1)).certificate("pay/old.p12", Sample.KEY, null);
        for (Assumptions a : List.of(Assumptions.START, new Assumptions(2033, 2, 0.7, 0.2))) {
            RiskEngine other = new RiskEngine(a, TODAY);
            for (Subject s : subjects(sample, Map.of("ledger", new Facts(0.3, null, null, null)))) {
                for (Score score : other.scores(s)) {
                    assertEquals(again(score), score.value(), 1e-9, score.toString());
                    assertEquals(score.value(), other.value(s, score.threat(), a.migrationYears()), 1e-9);
                }
            }
        }
    }

    /** The formula once more, from the shown numbers only. */
    public static double again(Score score) {
        Map<String, Double> in = score.inputs().stream().collect(Collectors.toMap(Input::name, Input::value));
        double chance = 1;
        if (in.containsKey("Q")) {
            double until = Math.max(in.get("now") + in.get("Y") + in.getOrDefault("X", 0.0) + in.getOrDefault("T", 0.0), in.getOrDefault("end", 0.0));
            chance = QDay.chanceBefore(until, in.get("Q"));
        }
        return 100 * in.get("V") * chance * (in.get("wE") * in.get("E") + (1 - in.get("wE")) * in.get("C"));
    }

    @Test
    void aCertificateCountsUntilItsLastDay() {
        List<Subject> all = subjects(new Sample().part("pay").certificate("pay/long.p12", Sample.KEY, LocalDate.of(2049, 1, 1))
                .certificate("pay/short.p12", "ff", LocalDate.of(2027, 3, 1)), Map.of());
        assertEquals(2049, engine.scores(all.getFirst()).getFirst().until(), 1e-9);
        assertEquals(2032, engine.scores(all.get(1)).getFirst().until(), 1e-9); // it is renewed until the migration is done
    }

    @Test
    void factsSayWhereTheyComeFrom() {
        Sample sample = new Sample().part("pay", new Facts(null, 0.9, null, null), List.of("tls://pay:443"), "ledger")
                .part("ledger", "codec").part("codec").part("tool");
        Map<String, PartFacts> facts = PartFacts.of(sample.scan().components(), Map.of("tool", new Facts(0.1, null, null, null)));

        assertInput(1, Origin.EVIDENCE, facts.get("pay").exposure());
        assertInput(0.9, Origin.FILE, facts.get("pay").criticality());
        assertInput(1, Origin.INHERITED, facts.get("codec").exposure());
        assertInput(0.9, Origin.INHERITED, facts.get("codec").criticality());
        assertEquals("Taken from pay, which is built from codec", facts.get("codec").criticality().why());
        assertInput(0.1, Origin.OWNER, facts.get("tool").exposure());
        assertInput(10, Origin.DEFAULT, facts.get("tool").secretYears());
    }

    @Test
    void refusesAssumptionsThatMakeNoSense() {
        assertThrows(IllegalArgumentException.class, () -> new Assumptions(2020, 5, 0.4, 0.5));
        assertThrows(IllegalArgumentException.class, () -> new Assumptions(2038, Double.NaN, 0.4, 0.5));
        assertThrows(IllegalArgumentException.class, () -> new Assumptions(2038, 5, 1.1, 0.5));
    }

    private static List<Subject> subjects(Sample sample, Map<String, Facts> set) {
        return Subject.of("shop", sample.scan(), set);
    }

    private static void assertInput(double value, Origin origin, Input input) {
        assertEquals(value, input.value(), input.toString());
        assertEquals(origin, input.origin(), input.toString());
    }

    private static void assertBetween(double low, double high, double value) {
        assertTrue(value >= low && value <= high, value + " is not from " + low + " to " + high);
    }
}
