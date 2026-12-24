package io.cryptoatlas.server;

import io.cryptoatlas.core.model.Component.Facts;
import io.cryptoatlas.core.plan.Plan;
import io.cryptoatlas.core.plan.Planner;
import io.cryptoatlas.core.plan.Scenario;
import io.cryptoatlas.core.risk.Assumptions;
import io.cryptoatlas.core.risk.PartFacts;
import io.cryptoatlas.core.risk.QDay;
import io.cryptoatlas.core.risk.RiskEngine;
import io.cryptoatlas.core.risk.RiskEngine.Score;
import io.cryptoatlas.core.risk.Subject;
import io.cryptoatlas.core.risk.Threat;
import io.cryptoatlas.server.Scans.Scan;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Scores and plans. They are worked out from the newest scans each time, so a question can be tried without saving
 * anything: a request may carry its own assumptions.
 */
@RestController
@RequestMapping("/api")
class RiskApi {

    /** @param start the values to go back to */
    record Settings(Assumptions assumptions, Assumptions start, double early, double middle, double late, String source) {
    }

    /** @param chance chance of a quantum computer by this year, for the curve under the slider */
    record Chance(double year, double chance) {
    }

    /** @param totals points of each problem, which are the sums of the rows' points */
    record Exposure(double now, Assumptions assumptions, List<Chance> chances, Map<Threat, Double> totals, List<Case> cases,
                    List<Part> parts, List<Row> rows, int scored, int unknown) {
    }

    /** The same findings with another Q-Day. */
    record Case(double qDay, Map<Threat, Double> totals) {
    }

    record Part(String key, long application, String name, PartFacts facts, Facts set, Map<Threat, Double> totals) {
    }

    /**
     * One algorithm in one part.
     *
     * @param worst   the finding with the highest score
     * @param highest its score
     * @param until   the last year up to which one of them matters; null for what is weak today
     */
    record Row(String part, Threat threat, String algorithm, int findings, double points, double highest, Double until, double chance,
               long scan, String worst) {
    }

    record PartWish(String part, Double exposure, Double criticality, Double secretYears, Double trustYears) {
    }

    record PlanWish(String name, Scenario scenario) {
    }

    private final Risk risk;
    private final Plans plans;
    private final Scans scans;

    RiskApi(Risk risk, Plans plans, Scans scans) {
        this.risk = risk;
        this.plans = plans;
        this.scans = scans;
    }

    @GetMapping("/assumptions")
    Settings assumptions() {
        return new Settings(risk.assumptions(), Assumptions.START, QDay.EARLY, QDay.MIDDLE, QDay.LATE, QDay.SOURCE);
    }

    @PutMapping("/assumptions")
    Settings save(@RequestBody Assumptions wanted) {
        risk.save(wanted);
        return assumptions();
    }

    @PutMapping("/applications/{id}/facts")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void save(@PathVariable long id, @RequestBody PartWish wish) {
        risk.save(id, wish.part == null ? "" : wish.part, new Facts(wish.exposure, wish.criticality, wish.secretYears, wish.trustYears));
    }

    @PostMapping("/exposure")
    Exposure exposure(@RequestParam(required = false) Long application, @RequestBody(required = false) Assumptions wanted) {
        Assumptions a = wanted == null ? risk.assumptions() : wanted;
        RiskEngine engine = engine(a);
        Map<String, Part> parts = new LinkedHashMap<>();
        Map<List<Object>, Row> rows = new LinkedHashMap<>();
        List<Subject> all = new ArrayList<>();
        for (Scan scan : scans.latest(application)) {
            Map<String, Facts> set = risk.facts(scan.applicationId());
            for (Subject s : risk.subjects(scan)) {
                all.add(s);
                String key = Scenario.part(s.system(), s.part().name());
                Part part = parts.computeIfAbsent(key, k -> new Part(k, scan.applicationId(), s.part().name(), s.facts(),
                        set.getOrDefault(s.part().name(), Facts.NONE), none()));
                for (Score score : engine.scores(s)) {
                    part.totals.merge(score.threat(), score.value(), Double::sum);
                    String algorithm = s.finding().algorithm().displayName();
                    Row row = new Row(key, score.threat(), algorithm, 1, score.value(), score.value(), score.until(), score.chance(), scan.id(), s.finding().id());
                    rows.merge(List.of(key, score.threat(), algorithm), row, RiskApi::add);
                }
            }
        }
        List<Row> sorted = rows.values().stream().sorted(Comparator.comparingDouble(Row::points).reversed()).toList();
        return new Exposure(engine.now(), a, chances(a), totals(all, a), List.of(at(all, a, QDay.EARLY), at(all, a, QDay.MIDDLE), at(all, a, QDay.LATE)),
                List.copyOf(parts.values()), sorted, (int) all.stream().filter(s -> !s.threats().isEmpty()).count(),
                (int) all.stream().filter(Subject::unknown).count());
    }

    private static Row add(Row a, Row b) {
        Row worse = b.highest > a.highest ? b : a;
        return new Row(a.part, a.threat, a.algorithm, a.findings + b.findings, a.points + b.points, worse.highest,
                a.until == null ? null : (Double) Math.max(a.until, b.until), Math.max(a.chance, b.chance), worse.scan, worse.worst);
    }

    private static List<Chance> chances(Assumptions a) {
        List<Chance> all = new ArrayList<>();
        for (int year = 2026; year <= 2070; year++) {
            all.add(new Chance(year, QDay.chanceBefore(year, a.qDay())));
        }
        return all;
    }

    private static Case at(List<Subject> all, Assumptions a, double qDay) {
        return new Case(qDay, totals(all, new Assumptions(qDay, a.migrationYears(), a.exposureWeight(), a.withdrawn())));
    }

    private static Map<Threat, Double> totals(List<Subject> all, Assumptions a) {
        RiskEngine engine = engine(a);
        Map<Threat, Double> totals = none();
        for (Subject s : all) {
            s.threats().forEach(t -> totals.merge(t, engine.value(s, t, a.migrationYears()), Double::sum));
        }
        return totals;
    }

    private static Map<Threat, Double> none() {
        Map<Threat, Double> totals = new EnumMap<>(Threat.class);
        for (Threat t : Threat.values()) {
            totals.put(t, 0.0);
        }
        return totals;
    }

    private static RiskEngine engine(Assumptions a) {
        return new RiskEngine(a, LocalDate.now());
    }

    /** Every score of one finding, with all the numbers it was worked out from. */
    @PostMapping("/scans/{scan}/findings/{finding}/scores")
    List<Score> scores(@PathVariable long scan, @PathVariable String finding, @RequestBody(required = false) Assumptions wanted) {
        Subject subject = risk.subjects(scans.get(scan)).stream().filter(s -> s.finding().id().equals(finding)).findFirst().orElse(null);
        return subject == null ? List.of() : engine(wanted == null ? risk.assumptions() : wanted).scores(subject);
    }

    @PostMapping("/plan")
    Plan plan(@RequestParam(required = false) Long application, @RequestBody Scenario wanted) {
        return Planner.plan(risk.subjects(application), wanted, LocalDate.now());
    }

    @GetMapping("/plans")
    List<Plans.Saved> plans(@RequestParam(required = false) Long application) {
        return plans.of(application);
    }

    @PostMapping("/plans")
    @ResponseStatus(HttpStatus.CREATED)
    List<Plans.Saved> save(@RequestParam(required = false) Long application, @RequestBody PlanWish wish) {
        if (wish.scenario == null) {
            throw Problem.invalid("A plan needs its scenario.");
        }
        plans.save(application, wish.name, wish.scenario, plan(application, wish.scenario));
        return plans.of(application);
    }

    @DeleteMapping("/plans/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable long id) {
        plans.remove(id);
    }
}
