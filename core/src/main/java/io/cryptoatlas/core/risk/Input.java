package io.cryptoatlas.core.risk;

/**
 * One number that a score was worked out from, and where it comes from.
 *
 * @param why the reason in words, such as "pay answers at localhost:8443"
 */
public record Input(String name, double value, Origin origin, String why) {

    public enum Origin {
        /** Someone set it in the web app. */
        OWNER,
        /** It is in {@code atlas.yaml}. */
        FILE,
        /** The scan saw it. */
        EVIDENCE,
        /** It is taken over from a part that is built from this one. */
        INHERITED,
        /** An assumption that applies to everything. */
        ASSUMPTION,
        /** Nobody said, so this is the starting value. */
        DEFAULT,
        /** It was calculated from the inputs above it. */
        CALCULATED
    }
}
