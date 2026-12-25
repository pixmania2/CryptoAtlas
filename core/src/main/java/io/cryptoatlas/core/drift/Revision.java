package io.cryptoatlas.core.drift;

import java.time.Instant;

/**
 * One commit.
 *
 * @param label   its tag, or null
 * @param subject the first line of its message
 */
public record Revision(String hash, Instant at, String label, String subject) {

    public String shortHash() {
        return hash.substring(0, Math.min(10, hash.length()));
    }

    /** What people call it: its tag, or the start of its hash. */
    public String name() {
        return label != null ? label : shortHash();
    }
}
