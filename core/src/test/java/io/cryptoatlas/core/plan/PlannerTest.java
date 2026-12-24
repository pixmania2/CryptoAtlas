package io.cryptoatlas.core.plan;

import io.cryptoatlas.core.Sample;
import io.cryptoatlas.core.model.Component.Facts;
import io.cryptoatlas.core.plan.Plan.Point;
import io.cryptoatlas.core.plan.Plan.Step;
import io.cryptoatlas.core.risk.Assumptions;
import io.cryptoatlas.core.risk.Subject;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlannerTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 1);
    private static final LocalDate END = LocalDate.of(2028, 1, 1);

    @Test
    void whatSharesAKeyChangesTogether() {
        Plan plan = plan(new Sample().part("pay").part("ledger").certificate("pay/pay.p12", Sample.KEY, END)
                .certificate("tls://pay:443", Sample.KEY, END).certificate("ledger/trust.p12", Sample.KEY, END), Scenario.start());

        Step certificate = plan.steps().getLast();
        assertEquals(Change.CERTIFICATE, certificate.change());
        assertEquals(3, certificate.findings().size());
        assertEquals("Replace the certificate CN=pay", certificate.title());
        assertEquals(List.of(Change.PLATFORM, Change.CERTIFICATE), plan.steps().stream().map(Step::change).toList());
    }

    @Test
    void aLongListOfAuthoritiesIsOneStep() {
        Sample sample = new Sample().part("pay").certificate("pay/pay.p12", Sample.KEY, END).certificate("pay/bundle.pem", Sample.KEY, END);
        for (int i = 0; i < 100; i++) {
            sample.certificate("pay/bundle.pem", "00112233445566778899" + i, LocalDate.of(2100, 1, 1));
        }
        Plan plan = plan(sample, Scenario.start());
        assertEquals(Set.of("PLATFORM:shop", "CERTIFICATE:" + Sample.KEY.substring(0, 16), "TRUST:shop:pay/bundle.pem"), Set.copyOf(ids(plan)));
        Step trust = plan.steps().stream().filter(s -> s.change() == Change.TRUST).findFirst().orElseThrow();
        assertEquals("Update the trusted certificates in bundle.pem", trust.title());
        assertEquals(100, trust.findings().size());
        assertTrue(trust.after() < trust.before() / 10, trust.toString());
    }

    @Test
    void whatIsWeakTodayComesFirstAndSignaturesComeLast() {
        Plan plan = plan(new Sample().part("pay").use(Sample.RSA_SIGNATURE, "pay/A").use(Sample.ECDH, "pay/B").use(Sample.MD5, "pay/C"), Scenario.start());
        assertEquals(List.of(Change.HASH, Change.PLATFORM, Change.KEY_EXCHANGE, Change.SIGNATURE), plan.steps().stream().map(Step::change).toList());
        assertEquals("Needed for: Replace ECDH with ML-KEM-768", plan.steps().get(1).reason());
    }

    @Test
    void aSharedModuleComesBeforeThePartsBuiltFromIt() {
        Sample sample = new Sample().part("pay", new Facts(1.0, 1.0, null, null), List.of(), "ledger").part("ledger", new Facts(0.0, 0.1, null, null), List.of())
                .use(Sample.MD5, "pay/A").use(Sample.MD5, "pay/B").use(Sample.MD5, "ledger/C");
        assertEquals(List.of("HASH:shop/ledger", "HASH:shop/pay"), ids(plan(sample, Scenario.start())));
    }

    @Test
    void partsThatNeedEachOtherStillGetAnOrder() {
        Sample sample = new Sample().part("a", "b").part("b", "a").use(Sample.MD5, "a/A").use(Sample.MD5, "b/B");
        assertEquals(2, plan(sample, Scenario.start()).steps().size());
    }

    @Test
    void whatIfAPartWaitsOrGoesAway() {
        Sample sample = new Sample().part("a").part("b").use(Sample.MD5, "a/A").use(Sample.MD5, "a/B").use(Sample.MD5, "b/B");
        assertEquals("HASH:shop/a", ids(plan(sample, Scenario.start())).getFirst());

        Plan later = plan(sample, scenario(Map.of("shop/a", 6.0), Set.of(), Map.of()));
        assertEquals(List.of("HASH:shop/b", "HASH:shop/a"), ids(later));
        assertEquals(0.5, later.steps().getLast().start(), 1e-9);
        assertEquals(3, later.steps().getLast().wave());

        Plan gone = plan(sample, scenario(Map.of(), Set.of("shop/a"), Map.of()));
        assertEquals(List.of("HASH:shop/b"), ids(gone));
        assertTrue(gone.curve().getFirst().nothing() < later.curve().getFirst().nothing());
    }

    @Test
    void aBetterEstimateReplacesTheGuess() {
        Plan plan = plan(new Sample().part("a").use(Sample.MD5, "a/A"), scenario(Map.of(), Set.of(), Map.of("HASH:shop/a", 40.0)));
        assertEquals(40, plan.days());
        assertFalse(plan.steps().getFirst().estimated());
        assertEquals(40.0 / 20 / 12, plan.years(), 1e-9);
    }

    @Test
    void aRiskAlreadyRecordedStaysInTheCurve() {
        Plan plan = plan(new Sample().part("a").use(Sample.ECDH, "a/A").use(Sample.MD5, "a/B"), Scenario.start());
        Point first = plan.curve().getFirst();
        Point last = plan.curve().getLast();
        assertEquals(first.nothing(), first.planned(), 1e-9);
        assertTrue(last.nothing() > first.nothing());
        assertTrue(last.planned() > 0 && last.planned() < last.nothing() / 2, last.toString());
        assertEquals(plan.steps().stream().mapToDouble(Step::after).sum(), last.planned(), 1e-9);
    }

    @Test
    void anEarlierQDayMakesWaitingWorse() {
        Sample sample = new Sample().part("a").use(Sample.ECDH, "a/A");
        double late = plan(sample, Scenario.start()).curve().getLast().planned();
        double early = plan(sample, new Scenario(new Assumptions(2032, 5, 0.4, 0.5), 20, 3, null, null, null)).curve().getLast().planned();
        assertTrue(early > late);
    }

    /** Whatever the input: each step once, never before what it needs, one after the other, and no risk lost. */
    @Test
    void everyPlanKeepsItsPromises() {
        Random random = new Random(4);
        for (int round = 0; round < 200; round++) {
            Sample sample = new Sample();
            int parts = 1 + random.nextInt(6);
            Map<String, Double> waits = new HashMap<>();
            for (int i = 0; i < parts; i++) {
                List<String> uses = new ArrayList<>();
                for (int j = 0; j < parts; j++) {
                    if (random.nextInt(4) == 0) {
                        uses.add("p" + j);
                    }
                }
                sample.part("p" + i, new Facts(random.nextDouble(), random.nextDouble(), null, null), List.of(), uses.toArray(String[]::new));
                if (random.nextInt(3) == 0) {
                    waits.put("shop/p" + i, (double) random.nextInt(24));
                }
            }
            for (int i = 0; i < 30; i++) {
                String path = "p" + random.nextInt(parts) + "/F" + i;
                switch (random.nextInt(4)) {
                    case 0 -> sample.use(Sample.MD5, path);
                    case 1 -> sample.use(Sample.ECDH, path);
                    case 2 -> sample.use(Sample.RSA_SIGNATURE, path);
                    default -> sample.certificate(path, "00112233445566778" + random.nextInt(4), END);
                }
            }
            Scenario scenario = scenario(waits, Set.of(), Map.of());
            Plan plan = plan(sample, scenario);
            Map<String, Step> done = new HashMap<>();
            double clock = 0;
            for (Step s : plan.steps()) {
                assertTrue(s.start() >= clock - 1e-9);
                clock = s.end();
                s.needs().forEach(n -> assertTrue(done.containsKey(n.step()), s + " came before " + n));
                s.parts().forEach(p -> assertTrue(s.start() >= waits.getOrDefault(p, 0.0) / 12 - 1e-9, s + " did not wait"));
                assertEquals(null, done.put(s.id(), s));
            }
            assertEquals(30, plan.steps().stream().mapToInt(s -> s.findings().size()).sum());
            assertEquals(plan, plan(sample, scenario), "the same question must get the same answer");
        }
    }

    @Test
    void twoSystemsShareAKeyButNotTheirParts() {
        List<Subject> all = new ArrayList<>(Subject.of("shop", new Sample().part("a").use(Sample.MD5, "a/A").certificate("a/k", Sample.KEY, END).scan(), Map.of()));
        all.addAll(Subject.of("bank", new Sample().part("a").use(Sample.MD5, "a/A").certificate("a/k", Sample.KEY, END).scan(), Map.of()));
        Plan plan = Planner.plan(all, Scenario.start(), TODAY);
        assertEquals(Set.of("HASH:shop/a", "HASH:bank/a", "PLATFORM:shop", "PLATFORM:bank", "CERTIFICATE:" + Sample.KEY.substring(0, 16)), Set.copyOf(ids(plan)));
        assertNotEquals("HASH:shop/a", plan.steps().getLast().id());
        assertEquals(2, plan.steps().getLast().needs().size());
    }

    private static Scenario scenario(Map<String, Double> waits, Set<String> dropped, Map<String, Double> days) {
        return new Scenario(Assumptions.START, 20, 3, waits, dropped, days);
    }

    private static Plan plan(Sample sample, Scenario scenario) {
        return Planner.plan(Subject.of("shop", sample.scan(), Map.of()), scenario, TODAY);
    }

    private static List<String> ids(Plan plan) {
        return plan.steps().stream().map(Step::id).toList();
    }
}
