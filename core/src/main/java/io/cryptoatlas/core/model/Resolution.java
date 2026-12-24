package io.cryptoatlas.core.model;

/** How sure the scanner is about which algorithm a call uses. */
public enum Resolution {
    /** Every value that can reach the call is known. */
    RESOLVED,
    /** At least one value is known, but others may exist, such as a default that can be overridden. */
    PARTIAL,
    /** The call is certain; the algorithm is not. Runtime evidence can settle it later. */
    UNRESOLVED
}
