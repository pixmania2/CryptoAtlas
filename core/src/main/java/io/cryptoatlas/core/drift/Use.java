package io.cryptoatlas.core.drift;

import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.ScanResult;

import java.util.List;

/** The part of a finding that a comparison needs. It is small, so that many states of a project can be kept. */
public record Use(String id, String algorithm, Verdict verdict, String api, String path, int line, String symbol) {

    public static Use of(Finding f) {
        return new Use(f.id(), f.algorithm().displayName(), f.algorithm().verdict(), f.api(), f.location().path(), f.location().line(), f.location().symbol());
    }

    /** Every use in code that is not a test. */
    public static List<Use> of(ScanResult result) {
        return result.findings().stream().filter(f -> f.context() == CodeContext.PRODUCTION).map(Use::of).toList();
    }

    public String place() {
        return line == 0 ? path : path + ":" + line;
    }
}
