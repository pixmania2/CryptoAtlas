package io.cryptoatlas.core.model;

import java.time.Instant;
import java.util.List;

public record ScanResult(String target, String toolVersion, Instant startedAt, long durationMillis,
                         List<Finding> findings, Coverage coverage, List<Conflict> conflicts) {

    public ScanResult {
        findings = List.copyOf(findings);
        conflicts = List.copyOf(conflicts);
    }

    public ScanResult(String target, String toolVersion, Instant startedAt, long durationMillis,
                      List<Finding> findings, Coverage coverage) {
        this(target, toolVersion, startedAt, durationMillis, findings, coverage, List.of());
    }

    public ScanResult withFindings(List<Finding> replacement) {
        return new ScanResult(target, toolVersion, startedAt, durationMillis, replacement, coverage, conflicts);
    }
}
