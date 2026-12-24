package io.cryptoatlas.core.algorithm;

/** How an algorithm stands against ordinary computers today. */
public enum ClassicalStatus {
    OK,
    /** Still standing, but withdrawn or discouraged by current standards. */
    DEPRECATED,
    /** Practical attacks exist, or the key is too short. */
    BROKEN,
    UNKNOWN
}
