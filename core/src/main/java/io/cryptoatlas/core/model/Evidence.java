package io.cryptoatlas.core.model;

/**
 * One reason to believe a finding. A finding that several collectors agree on has several.
 *
 * @param detail   what was seen, in words, such as "Flight Recorder saw SHA-1 here 12 times"
 * @param location where it was seen, which can differ from where the finding is
 */
public record Evidence(EvidenceLevel level, String detail, Location location) {
}
