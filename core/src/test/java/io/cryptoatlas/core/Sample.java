package io.cryptoatlas.core;

import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.AlgorithmNames;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Component;
import io.cryptoatlas.core.model.Component.Facts;
import io.cryptoatlas.core.model.Coverage;
import io.cryptoatlas.core.model.Evidence;
import io.cryptoatlas.core.model.EvidenceLevel;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.Resolution;
import io.cryptoatlas.core.model.ScanResult;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Builds small scan results for tests. */
public final class Sample {

    public static final Algorithm MD5 = AlgorithmNames.digest("MD5");
    public static final Algorithm SHA256 = AlgorithmNames.digest("SHA-256");
    public static final Algorithm RSA_SIGNATURE = AlgorithmNames.signature("SHA256withRSA");
    public static final Algorithm ECDH = AlgorithmNames.keyAgreement("ECDH");
    public static final String KEY = "aa11bb22cc33dd44ee55";

    private final List<Component> parts = new ArrayList<>();
    private final List<Finding> findings = new ArrayList<>();

    public Sample part(String name, String... uses) {
        return part(name, Facts.NONE, List.of(), uses);
    }

    public Sample part(String name, Facts facts, List<String> endpoints, String... uses) {
        parts.add(new Component(name, Component.Kind.MODULE, List.of(name), endpoints, List.of(uses), facts));
        return this;
    }

    public Sample use(Algorithm algorithm, String path) {
        return add("call", "api", algorithm, path, "seen", CodeContext.PRODUCTION);
    }

    public Sample test(Algorithm algorithm, String path) {
        return add("call", "api", algorithm, path, "seen", CodeContext.TEST);
    }

    public Sample certificate(String path, String key, LocalDate until) {
        return add("key-file", "certificate CN=pay", RSA_SIGNATURE, path,
                Evidence.withPublicKey(Evidence.withValidUntil("a certificate", until), key), CodeContext.PRODUCTION);
    }

    private Sample add(String rule, String api, Algorithm algorithm, String path, String detail, CodeContext context) {
        Location at = new Location(path, findings.size() + 1, "x");
        findings.add(new Finding("CA-" + findings.size(), rule, api, algorithm, null, Resolution.RESOLVED, EvidenceLevel.CONFIGURED, context, at, true, List.of())
                .withProof(List.of(new Evidence(EvidenceLevel.CONFIGURED, detail, at))));
        return this;
    }

    public ScanResult scan() {
        return new ScanResult("shop", "test", Instant.EPOCH, 1, findings, new Coverage(1, List.of(), List.of(), Map.of()), List.of(), parts);
    }
}
