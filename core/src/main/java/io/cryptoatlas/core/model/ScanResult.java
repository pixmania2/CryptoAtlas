package io.cryptoatlas.core.model;

import java.time.Instant;
import java.util.List;

public record ScanResult(String target, String toolVersion, Instant startedAt, long durationMillis,
                         List<Finding> findings, Coverage coverage) {

    public ScanResult {
        findings = List.copyOf(findings);
    }

    public ScanResult withFindings(List<Finding> replacement) {
        return new ScanResult(target, toolVersion, startedAt, durationMillis, replacement, coverage);
    }
}
