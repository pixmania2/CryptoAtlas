package io.cryptoatlas.core.drift;

import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.drift.Policy.Exemption;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * The answer to "may this change go in?". Only uses that the change adds can stop it; what was there before never does.
 *
 * @param blocked what stops the change
 * @param excused what would stop it without an exception
 * @param unclear new calls whose algorithm the scan could not tell; they do not stop it unless the policy says so
 * @param allowed other new uses
 * @param overdue exceptions that ran out while the use they were for is still there
 */
public record Gate(List<Use> blocked, List<Excused> excused, List<Use> unclear, List<Use> allowed, List<Exemption> overdue, Comparison comparison) {

    public record Excused(Use use, Exemption by) {
    }

    /** @param present every use after the change */
    public static Gate check(Comparison comparison, List<Use> present, Policy policy, LocalDate today) {
        List<Use> blocked = new ArrayList<>();
        List<Excused> excused = new ArrayList<>();
        List<Use> unclear = new ArrayList<>();
        List<Use> allowed = new ArrayList<>();
        for (Use use : comparison.added()) {
            if (!policy.blocks(use)) {
                (use.verdict() == Verdict.UNKNOWN ? unclear : allowed).add(use);
                continue;
            }
            Exemption by = policy.exceptions().stream().filter(e -> e.covers(use) && !e.expired(today)).findFirst().orElse(null);
            if (by == null) {
                blocked.add(use);
            } else {
                excused.add(new Excused(use, by));
            }
        }
        List<Exemption> overdue = policy.exceptions().stream()
                .filter(e -> e.expired(today) && present.stream().anyMatch(u -> policy.blocks(u) && e.covers(u))).toList();
        return new Gate(List.copyOf(blocked), List.copyOf(excused), List.copyOf(unclear), List.copyOf(allowed), overdue, comparison);
    }

    public boolean passes() {
        return blocked.isEmpty();
    }
}
