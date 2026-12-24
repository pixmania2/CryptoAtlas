package io.cryptoatlas.core.model;

/** The kind of proof behind a finding, from weakest to strongest. */
public enum EvidenceLevel {
    DECLARED,
    REACHABLE,
    CONFIGURED,
    OBSERVED,
    NEGOTIATED
}
