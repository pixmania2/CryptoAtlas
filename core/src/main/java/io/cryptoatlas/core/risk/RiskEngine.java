package io.cryptoatlas.core.risk;

import io.cryptoatlas.core.algorithm.ClassicalStatus;
import io.cryptoatlas.core.risk.Input.Origin;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Works out scores from 0 to 100.
 *
 * <pre>
 * score = 100 x V x P x (wE x E + (1 - wE) x C)
 * </pre>
 *
 * V is how much the algorithm counts, P the chance that a quantum computer arrives while it still matters, E how exposed
 * the part is and C how critical it is. For what is weak today P is 1.
 */
public final class RiskEngine {

    /**
     * @param until  the year up to which it matters; null for what is weak today
     * @param inputs every number it was worked out from, in the order they are used
     */
    public record Score(Threat threat, double value, Double until, double chance, List<Input> inputs) {
    }

    private final Assumptions assumptions;
    private final double now;

    public RiskEngine(Assumptions assumptions, LocalDate today) {
        this.assumptions = assumptions;
        this.now = year(today);
    }

    public static double year(LocalDate day) {
        return day.getYear() + (day.getDayOfYear() - 1.0) / day.lengthOfYear();
    }

    public double now() {
        return now;
    }

    public List<Score> scores(Subject s) {
        return s.threats().stream().map(t -> explain(s, t)).toList();
    }

    /** The score with its full working. */
    public Score explain(Subject s, Threat threat) {
        return score(s, threat, assumptions.migrationYears(), new ArrayList<>());
    }

    /** Only the number, for a finding that is put right after {@code years}. */
    public double value(Subject s, Threat threat, double years) {
        return score(s, threat, years, null).value;
    }

    /** The number for a certificate that nobody trusts any more after {@code years}, whatever its last day is. */
    public double untrusted(Subject s, Threat threat, double years) {
        return threat != Threat.FORGED_LATER ? value(s, threat, years) : 100 * QDay.chanceBefore(now + years, assumptions.qDay()) * weight(s);
    }

    private double weight(Subject s) {
        return assumptions.exposureWeight() * s.facts().exposure().value() + (1 - assumptions.exposureWeight()) * s.facts().criticality().value();
    }

    private Score score(Subject s, Threat threat, double years, List<Input> inputs) {
        String algorithm = s.finding().algorithm().displayName();
        double v = 1;
        double chance = 1;
        Double until = null;
        if (threat == Threat.WEAK_TODAY) {
            boolean broken = s.finding().algorithm().classical() == ClassicalStatus.BROKEN;
            v = broken ? 1 : assumptions.withdrawn();
            note(inputs, "V", v, broken ? Origin.EVIDENCE : Origin.ASSUMPTION, algorithm + (broken ? " can be broken today" : " is withdrawn, but not broken"));
            note(inputs, "P", 1, Origin.EVIDENCE, "It needs no quantum computer");
        } else {
            note(inputs, "V", 1, Origin.EVIDENCE, "A quantum computer breaks " + algorithm);
            note(inputs, "now", now, Origin.EVIDENCE, "Today");
            note(inputs, "Y", years, Origin.ASSUMPTION, "Years until the migration is done");
            LocalDate lastDay = threat == Threat.FORGED_LATER ? s.finding().validUntil() : null;
            if (threat == Threat.READ_LATER) {
                until = now + years + s.facts().secretYears().value();
                note(inputs, s.facts().secretYears());
            } else if (s.signs()) { // a certificate is replaced by the migration, but the old one works until it ends
                until = lastDay == null ? now + years : Math.max(now + years, year(lastDay));
                if (lastDay != null) {
                    note(inputs, "end", year(lastDay), Origin.EVIDENCE, "The certificate is valid until " + lastDay);
                }
            } else {
                until = now + years + s.facts().trustYears().value();
                note(inputs, s.facts().trustYears());
            }
            chance = QDay.chanceBefore(until, assumptions.qDay());
            if (inputs != null) {
                note(inputs, "Q", assumptions.qDay(), Origin.ASSUMPTION, "The year by which a quantum computer is as likely as not");
                note(inputs, "P", chance, Origin.CALCULATED, String.format(Locale.ROOT, "Chance that a quantum computer arrives before %.1f", until));
            }
        }
        note(inputs, s.facts().exposure());
        note(inputs, s.facts().criticality());
        note(inputs, "wE", assumptions.exposureWeight(), Origin.ASSUMPTION, "How much exposure counts; how critical it is counts for the rest");
        return new Score(threat, 100 * v * chance * weight(s), until, chance,
                inputs == null ? List.of() : List.copyOf(inputs));
    }

    private static void note(List<Input> inputs, String name, double value, Origin origin, String why) {
        if (inputs != null) {
            inputs.add(new Input(name, value, origin, why));
        }
    }

    private static void note(List<Input> inputs, Input input) {
        if (inputs != null) {
            inputs.add(input);
        }
    }
}
