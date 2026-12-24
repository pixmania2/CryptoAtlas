package io.cryptoatlas.core.plan;

import io.cryptoatlas.core.risk.Assumptions;

import java.util.Map;
import java.util.Set;

/**
 * The questions a plan answers: what if Q-Day is earlier, the team is smaller, a part has to wait, or a part is switched off?
 *
 * @param daysPerMonth  working days that the team can give to the migration each month
 * @param monthsPerWave how long one wave of work is
 * @param waits         months that work on a part cannot start, by its key
 * @param dropped       keys of parts that will be switched off, so that they need no work and carry no risk
 * @param days          a better estimate of the days for a step, by the step's id
 */
public record Scenario(Assumptions assumptions, double daysPerMonth, int monthsPerWave, Map<String, Double> waits, Set<String> dropped,
                       Map<String, Double> days) {

    public Scenario {
        assumptions = assumptions == null ? Assumptions.START : assumptions;
        waits = waits == null ? Map.of() : Map.copyOf(waits);
        dropped = dropped == null ? Set.of() : Set.copyOf(dropped);
        days = days == null ? Map.of() : Map.copyOf(days);
        require(daysPerMonth >= 1 && daysPerMonth <= 10_000, "The team needs at least 1 working day a month.");
        require(monthsPerWave >= 1 && monthsPerWave <= 24, "A wave must be 1 to 24 months long.");
        require(waits.values().stream().allMatch(m -> m >= 0 && m <= 240), "A part can wait 0 to 240 months.");
        require(days.values().stream().allMatch(d -> d >= 0 && d <= 10_000), "A step must take 0 to 10,000 days.");
    }

    public static Scenario start() {
        return new Scenario(Assumptions.START, 20, 3, null, null, null);
    }

    /** Names a part, so that parts with the same name in two systems stay apart. */
    public static String part(String system, String part) {
        return system + "/" + part;
    }

    private static void require(boolean valid, String message) {
        if (!valid) {
            throw new IllegalArgumentException(message);
        }
    }
}
