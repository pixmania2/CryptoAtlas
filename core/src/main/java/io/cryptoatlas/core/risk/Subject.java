package io.cryptoatlas.core.risk;

import io.cryptoatlas.core.algorithm.ClassicalStatus;
import io.cryptoatlas.core.algorithm.Primitive;
import io.cryptoatlas.core.algorithm.QuantumStatus;
import io.cryptoatlas.core.map.MapBuilder;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Component;
import io.cryptoatlas.core.model.Component.Facts;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.ScanResult;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One finding with what a score needs to know about the part it is in.
 *
 * @param system   the application that was scanned
 * @param signs    whether its key is known to be used for signing, because a certificate has the same key
 */
public record Subject(String system, Finding finding, Component part, PartFacts facts, boolean signs) {

    /**
     * Every finding of a scan, without test code.
     *
     * @param set what was set in the app about each part
     */
    public static List<Subject> of(String system, ScanResult result, Map<String, Facts> set) {
        List<Component> parts = result.components().isEmpty()
                ? List.of(new Component(system, Component.Kind.PROJECT, List.of(""), List.of(), List.of())) : result.components();
        Map<String, PartFacts> facts = PartFacts.of(parts, set);
        Set<String> certified = new HashSet<>();
        result.findings().stream().filter(MapBuilder::isCertificate).map(Finding::publicKey).forEach(certified::add);
        certified.remove(null);
        List<Subject> all = new ArrayList<>();
        for (Finding f : result.findings()) {
            if (f.context() == CodeContext.PRODUCTION) {
                Component part = MapBuilder.owner(parts, f.location());
                all.add(new Subject(system, f, part, facts.get(part.name()), MapBuilder.isCertificate(f) || certified.contains(f.publicKey())));
            }
        }
        return all;
    }

    /** What is wrong with it; empty when nothing is, or when its algorithm is not known. */
    public List<Threat> threats() {
        List<Threat> threats = new ArrayList<>();
        if (finding.algorithm().quantum() == QuantumStatus.VULNERABLE) {
            // A key pair does not say what it is for. Reading is the more urgent of the two, so it counts as that.
            threats.add(signs || finding.algorithm().primitive() == Primitive.SIGNATURE ? Threat.FORGED_LATER : Threat.READ_LATER);
        }
        ClassicalStatus today = finding.algorithm().classical();
        if (today == ClassicalStatus.BROKEN || today == ClassicalStatus.DEPRECATED) {
            threats.add(Threat.WEAK_TODAY);
        }
        return threats;
    }

    public boolean unknown() {
        return finding.algorithm().primitive() == Primitive.UNKNOWN;
    }
}
