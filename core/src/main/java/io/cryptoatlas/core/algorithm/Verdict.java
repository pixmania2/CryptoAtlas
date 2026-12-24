package io.cryptoatlas.core.algorithm;

/** What to think of an algorithm at a glance, worst first. Every screen, report and command uses these same groups. */
public enum Verdict {
    /** Broken with ordinary computers. */
    WEAK,
    /** Fine today, but a quantum computer breaks it. */
    QUANTUM,
    /** Withdrawn by current standards, though no practical attack is known for every use. */
    WITHDRAWN,
    /** The scan could not tell which algorithm it is. */
    UNKNOWN,
    OK;

    static Verdict of(Algorithm a) {
        if (a.classical() == ClassicalStatus.BROKEN) {
            return WEAK;
        }
        if (a.quantum() == QuantumStatus.VULNERABLE) {
            return QUANTUM;
        }
        if (a.classical() == ClassicalStatus.DEPRECATED) {
            return WITHDRAWN;
        }
        return a.quantum() == QuantumStatus.UNKNOWN ? UNKNOWN : OK;
    }
}
