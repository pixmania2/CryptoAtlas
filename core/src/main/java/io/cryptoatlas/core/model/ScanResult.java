package io.cryptoatlas.core.model;

import java.time.Instant;
import java.util.List;

/** @param components the parts of the scanned system; the first one is the scanned folder itself */
public record ScanResult(String target, String toolVersion, Instant startedAt, long durationMillis,
                         List<Finding> findings, Coverage coverage, List<Conflict> conflicts,
                         List<Component> components) {

    public ScanResult {
        findings = List.copyOf(findings);
        conflicts = List.copyOf(conflicts);
        components = List.copyOf(components);
    }

    public ScanResult(String target, String toolVersion, Instant startedAt, long durationMillis,
                      List<Finding> findings, Coverage coverage) {
        this(target, toolVersion, startedAt, durationMillis, findings, coverage, List.of(), List.of());
    }

    public ScanResult withFindings(List<Finding> replacement) {
        return new ScanResult(target, toolVersion, startedAt, durationMillis, replacement, coverage, conflicts, components);
    }
}
