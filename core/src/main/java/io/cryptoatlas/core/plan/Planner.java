package io.cryptoatlas.core.plan;

import io.cryptoatlas.core.model.Component;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.plan.Plan.Need;
import io.cryptoatlas.core.plan.Plan.Point;
import io.cryptoatlas.core.plan.Plan.Step;
import io.cryptoatlas.core.risk.RiskEngine;
import io.cryptoatlas.core.risk.Subject;
import io.cryptoatlas.core.risk.Threat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Turns findings into ordered work.
 *
 * <ol>
 * <li>What must change together becomes one step: a certificate with its key wherever they are, or one kind of change in one part.
 * <li>A step waits for what it needs, such as the platform's support, or the shared module that it is built from.
 * <li>The next goal is always the step where waiting costs the most for each day of its work, with the days of everything it
 * still needs. What is weak today costs its score for each year it stays. Quantum risk costs what it grows by in that year,
 * and that stays for good, because what was recorded cannot be taken back.
 * </ol>
 */
public final class Planner {

    /** How many years the plan looks ahead: the length of the risk curve, unless the work takes longer. */
    private static final double HORIZON = 12;
    private static final int POINTS = 48;

    /**
     * A file with certificates of more keys than this is a list of authorities that someone trusts. A certificate with the
     * chain that signed it has fewer.
     */
    private static final int LONGEST_CHAIN = 5;

    private static final class Draft {
        private final String id;
        private final Change change;
        private final String system;
        private final Set<String> parts = new TreeSet<>();
        private final Set<String> names = new TreeSet<>();
        private final List<Subject> subjects = new ArrayList<>();
        private final Map<Draft, String> needs = new LinkedHashMap<>();
        private double days;
        private boolean estimated;
        private double before;
        private double waiting;
        private double free;
        private double end = -1;

        private Draft(String id, Change change, String system) {
            this.id = id;
            this.change = change;
            this.system = system;
        }
    }

    private final Scenario scenario;
    private final RiskEngine engine;
    private final Map<String, Draft> drafts = new LinkedHashMap<>();

    private Planner(Scenario scenario, LocalDate today) {
        this.scenario = scenario;
        this.engine = new RiskEngine(scenario.assumptions(), today);
    }

    /** @param subjects the findings of one or more systems; see {@link Subject#of} */
    public static Plan plan(Collection<Subject> subjects, Scenario scenario, LocalDate today) {
        return new Planner(scenario, today).plan(subjects.stream()
                .filter(s -> !scenario.dropped().contains(Scenario.part(s.system(), s.part().name()))).toList());
    }

    private Plan plan(List<Subject> subjects) {
        group(subjects);
        connect(subjects);
        for (Draft d : drafts.values()) {
            int places = (int) d.subjects.stream().map(s -> s.finding().location()).distinct().count();
            Double better = scenario.days().get(d.id);
            d.estimated = better == null;
            d.days = better != null ? better : d.change.days(places);
            d.before = risk(d.subjects, scenario.assumptions().migrationYears());
            d.free = d.parts.stream().mapToDouble(p -> scenario.waits().getOrDefault(p, 0.0)).max().orElse(0) / 12;
        }
        List<Step> steps = schedule();
        double days = steps.stream().mapToDouble(Step::days).sum();
        double years = steps.isEmpty() ? 0 : steps.getLast().end();
        return new Plan(steps, curve(years), days, years, (int) subjects.stream().filter(Subject::unknown).count());
    }

    // ---------------------------------------------------------------- 1. what changes together

    private void group(List<Subject> subjects) {
        Map<String, String> prints = new HashMap<>(); // a recording knows a certificate's name, but not its key
        for (Subject s : subjects) {
            if (s.finding().publicKey() != null) {
                prints.putIfAbsent(s.system() + certificate(s.finding()), s.finding().publicKey());
            }
        }
        Set<String> certified = subjects.stream().filter(s -> Change.of(s.finding()) == Change.CERTIFICATE)
                .map(s -> s.finding().publicKey()).filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        Map<String, Set<String>> places = new HashMap<>();
        Map<String, Set<String>> keys = new HashMap<>();
        for (Subject s : subjects) {
            if (s.finding().publicKey() != null) {
                String place = s.system() + ":" + s.finding().location().path();
                places.computeIfAbsent(s.finding().publicKey(), k -> new HashSet<>()).add(place);
                keys.computeIfAbsent(place, k -> new HashSet<>()).add(s.finding().publicKey());
            }
        }
        for (Subject s : subjects) {
            if (s.threats().isEmpty()) {
                continue;
            }
            Finding f = s.finding();
            Change change = Change.of(f);
            String print = f.publicKey();
            if (print != null && certified.contains(print)) {
                change = Change.CERTIFICATE; // its private key, or the key of the server that shows it
            }
            String part = Scenario.part(s.system(), s.part().name());
            String path = f.location().path();
            if (change == Change.CERTIFICATE && print != null && places.get(print).size() == 1
                    && keys.get(s.system() + ":" + path).size() > LONGEST_CHAIN) {
                change = Change.TRUST;
            }
            String id = switch (change) {
                case CERTIFICATE -> {
                    String known = print != null ? print : prints.get(s.system() + certificate(f));
                    // The same key in two systems is one step, because both must change on the same day.
                    yield "CERTIFICATE:" + (known != null ? known.substring(0, 16) : s.system() + ":" + certificate(f));
                }
                case KEY -> "KEY:" + (print != null ? print.substring(0, 16) : s.system() + ":" + path);
                case TRUST -> "TRUST:" + s.system() + ":" + path;
                case LIBRARY -> "LIBRARY:" + s.system() + ":" + path.substring(0, path.indexOf("!/"));
                default -> change + ":" + part;
            };
            Change kind = change;
            Draft d = drafts.computeIfAbsent(id, k -> new Draft(k, kind, s.system()));
            d.subjects.add(s);
            d.parts.add(part);
            String name = switch (change) {
                case CERTIFICATE -> certificate(f).isEmpty() ? null : certificate(f);
                case KEY, TRUST -> path.substring(path.lastIndexOf('/') + 1);
                case LIBRARY -> path.substring(0, path.indexOf("!/"));
                default -> f.algorithm().displayName();
            };
            if (name != null) {
                d.names.add(name);
            }
        }
    }

    private static String certificate(Finding f) {
        String api = f.api().replaceFirst("^signature on ", "");
        return api.startsWith("certificate ") ? api.substring("certificate ".length()) : "";
    }

    // ---------------------------------------------------------------- 2. what needs what

    private void connect(List<Subject> subjects) {
        Map<String, Component> parts = new HashMap<>();
        subjects.forEach(s -> parts.put(Scenario.part(s.system(), s.part().name()), s.part()));
        for (Draft d : List.copyOf(drafts.values())) {
            boolean quantum = d.subjects.stream().anyMatch(s -> !s.threats().equals(List.of(Threat.WEAK_TODAY)));
            if (d.change.needsPlatform() && quantum) {
                for (String system : d.subjects.stream().map(Subject::system).collect(Collectors.toCollection(TreeSet::new))) {
                    need(d, drafts.computeIfAbsent("PLATFORM:" + system, k -> new Draft(k, Change.PLATFORM, system)),
                            "The new algorithms must be available first");
                }
            }
            for (String part : d.parts) {
                String system = part.substring(0, part.indexOf('/'));
                if (d.change == Change.CERTIFICATE) {
                    need(d, drafts.get("TLS:" + part), "TLS 1.3 comes first, because older versions cannot use the new certificates");
                } else if (d.id.equals(d.change + ":" + part) && parts.containsKey(part)) {
                    for (String used : parts.get(part).dependsOn()) {
                        need(d, drafts.get(d.change + ":" + Scenario.part(system, used)), name(part) + " is built from " + used);
                    }
                }
            }
        }
    }

    private static void need(Draft d, Draft first, String why) {
        if (first != null && first != d && !closure(first).contains(d)) { // two modules that need each other have no order
            d.needs.putIfAbsent(first, why);
        }
    }

    /** A step with everything it needs that is not done yet, first things first. */
    private static Set<Draft> closure(Draft d) {
        Set<Draft> all = new LinkedHashSet<>();
        collect(d, all, new HashSet<>());
        return all;
    }

    private static void collect(Draft d, Set<Draft> all, Set<Draft> visited) {
        if (d.end < 0 && visited.add(d)) {
            d.needs.keySet().forEach(n -> collect(n, all, visited));
            all.add(d);
        }
    }

    // ---------------------------------------------------------------- 3. what comes first

    private List<Step> schedule() {
        List<Step> steps = new ArrayList<>();
        double clock = 0;
        while (steps.size() < drafts.size()) {
            double now = clock;
            List<Draft> open = drafts.values().stream().filter(d -> d.end < 0).toList();
            open.forEach(d -> d.waiting = waiting(d, now));
            Draft goal = open.stream().filter(d -> closure(d).stream().allMatch(c -> c.free <= now))
                    .max(Comparator.comparingDouble(Planner::worth).thenComparing(d -> d.id, Comparator.reverseOrder())).orElse(null);
            if (goal == null) {
                // Everything that is left has to wait. A step that it all depends on may be free sooner than the goal itself.
                Draft ready = open.stream().filter(d -> d.free <= now && d.needs.keySet().stream().allMatch(n -> n.end >= 0))
                        .min(Comparator.comparing(d -> d.id)).orElse(null);
                if (ready == null) {
                    clock = open.stream().mapToDouble(d -> d.free).filter(f -> f > now).min().orElseThrow();
                    continue;
                }
                goal = ready;
            }
            Draft next = closure(goal).iterator().next();
            String reason = next != goal ? "Needed for: " + title(goal)
                    : next.before == 0 ? "Other steps need it"
                    : String.format(Locale.ROOT, "Waiting a year adds %s points, against %s of work", points(next.waiting), days(next.days));
            double start = clock;
            clock += next.days / scenario.daysPerMonth() / 12;
            next.end = clock;
            int wave = 1 + (int) (start * 12 / scenario.monthsPerWave() + 1e-9);
            steps.add(new Step(next.id, next.change, title(next), next.system, List.copyOf(next.parts),
                    next.subjects.stream().map(s -> s.system() + "/" + s.finding().id()).distinct().toList(),
                    next.needs.entrySet().stream().map(n -> new Need(n.getKey().id, n.getValue())).toList(),
                    next.days, next.estimated, wave, start, clock, next.before, done(next, clock), reason, next.change.advice()));
        }
        return steps;
    }

    /** What one more year of waiting adds to the risk, over all the years that the plan looks ahead. */
    private double waiting(Draft d, double now) {
        double weak = d.subjects.stream().filter(s -> s.threats().contains(Threat.WEAK_TODAY))
                .mapToDouble(s -> engine.value(s, Threat.WEAK_TODAY, now)).sum();
        return weak + HORIZON * (done(d, now + 1) - done(d, now));
    }

    /** What waiting costs for each day of work, for a step together with everything it still needs. */
    private static double worth(Draft d) {
        Set<Draft> all = closure(d);
        return all.stream().mapToDouble(c -> c.waiting).sum() / Math.max(0.1, all.stream().mapToDouble(c -> c.days).sum());
    }

    private static String days(double days) {
        return days == 1 ? "1 day" : (days == Math.rint(days) ? String.valueOf((long) days) : String.format(Locale.ROOT, "%.1f", days)) + " days";
    }

    private static String points(double points) {
        return String.format(Locale.ROOT, points < 10 ? "%.1f" : "%.0f", points);
    }

    private static String title(Draft d) {
        List<String> names = List.copyOf(d.names);
        String what = names.isEmpty() ? "that a server shows" : names.size() <= 3 ? String.join(", ", names)
                : String.join(", ", names.subList(0, 2)) + " and " + (names.size() - 2) + " more";
        return d.change.title(what);
    }

    private static String name(String part) {
        return part.substring(part.indexOf('/') + 1);
    }

    // ---------------------------------------------------------------- the risk

    private double risk(List<Subject> subjects, double years) {
        return subjects.stream().mapToDouble(s -> s.threats().stream().mapToDouble(t -> engine.value(s, t, years)).sum()).sum();
    }

    /** What is left of a step's risk once it is done. What was recorded before that stays recorded. */
    private double done(Draft d, double end) {
        return d.subjects.stream().mapToDouble(s -> s.threats().stream().filter(t -> t != Threat.WEAK_TODAY)
                .mapToDouble(t -> d.change == Change.TRUST ? engine.untrusted(s, t, end) : engine.value(s, t, end)).sum()).sum();
    }

    private List<Point> curve(double years) {
        double last = Math.max(HORIZON, Math.ceil(years));
        List<Point> points = new ArrayList<>();
        for (int i = 0; i <= POINTS; i++) {
            double t = last * i / POINTS;
            double planned = 0;
            double nothing = 0;
            for (Draft d : drafts.values()) {
                double open = risk(d.subjects, t);
                nothing += open;
                planned += d.end <= t ? done(d, d.end) : open;
            }
            points.add(new Point(t, planned, nothing));
        }
        return points;
    }
}
