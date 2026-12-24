package io.cryptoatlas.core.risk;

import io.cryptoatlas.core.model.Component;
import io.cryptoatlas.core.model.Component.Facts;
import io.cryptoatlas.core.risk.Input.Origin;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** The facts about one part of a system that its scores use, each with where it comes from. */
public record PartFacts(Input exposure, Input criticality, Input secretYears, Input trustYears) {

    static final double DEFAULT_EXPOSURE = 0.5;
    static final double DEFAULT_CRITICALITY = 0.5;
    static final double DEFAULT_SECRET_YEARS = 10;
    static final double DEFAULT_TRUST_YEARS = 1;

    /**
     * Works out the facts of every part. What someone set in the app wins over {@code atlas.yaml}, and that wins over what the
     * scan saw. A part about which nothing is known takes the highest value of the parts that are built from it, because
     * it handles their data.
     *
     * @param set what was set in the app, by the part's name
     */
    public static Map<String, PartFacts> of(List<Component> parts, Map<String, Facts> set) {
        Map<String, PartFacts> all = new LinkedHashMap<>();
        for (Component c : parts) {
            all.put(c.name(), new PartFacts(
                    fact("E", c, parts, set, Facts::exposure, DEFAULT_EXPOSURE),
                    fact("C", c, parts, set, Facts::criticality, DEFAULT_CRITICALITY),
                    fact("X", c, parts, set, Facts::secretYears, DEFAULT_SECRET_YEARS),
                    fact("T", c, parts, set, Facts::trustYears, DEFAULT_TRUST_YEARS)));
        }
        return all;
    }

    private static Input fact(String name, Component c, List<Component> parts, Map<String, Facts> set, Function<Facts, Double> read, double start) {
        Input own = known(name, c, set, read);
        if (own != null) {
            return own;
        }
        Input highest = null;
        for (Component user : users(c, parts)) {
            Input theirs = known(name, user, set, read);
            if (theirs != null && (highest == null || theirs.value() > highest.value())) {
                highest = new Input(name, theirs.value(), Origin.INHERITED, "Taken from " + user.name() + ", which is built from " + c.name());
            }
        }
        return highest != null ? highest : new Input(name, start, Origin.DEFAULT, "Nobody has set this for " + c.name() + " yet");
    }

    private static Input known(String name, Component c, Map<String, Facts> set, Function<Facts, Double> read) {
        Double owner = read.apply(set.getOrDefault(c.name(), Facts.NONE));
        if (owner != null) {
            return new Input(name, owner, Origin.OWNER, "Set for " + c.name() + " in Crypto Atlas");
        }
        Double file = read.apply(c.facts());
        if (file != null) {
            return new Input(name, file, Origin.FILE, "Set for " + c.name() + " in atlas.yaml");
        }
        return name.equals("E") && !c.endpoints().isEmpty()
                ? new Input(name, 1, Origin.EVIDENCE, c.name() + " answers at " + String.join(", ", c.endpoints())) : null;
    }

    /** Every part that is built from this one, directly or through another. */
    private static Set<Component> users(Component c, List<Component> parts) {
        Map<String, Component> names = new HashMap<>();
        parts.forEach(p -> names.put(p.name(), p));
        Set<Component> found = new LinkedHashSet<>(Set.of(c));
        boolean more = true;
        while (more) {
            more = found.addAll(parts.stream().filter(p -> p.dependsOn().stream().map(names::get).anyMatch(found::contains)).toList());
        }
        found.remove(c);
        return found;
    }
}
