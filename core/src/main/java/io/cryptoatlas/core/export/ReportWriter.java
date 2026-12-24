package io.cryptoatlas.core.export;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.ScanResult;
import io.cryptoatlas.core.model.Step;

/** Writes everything the scan knows, including the value trail and the blind spots, as Crypto Atlas JSON. */
public final class ReportWriter {

    private ReportWriter() {
    }

    public static String write(ScanResult result) {
        ObjectNode root = Json.object();
        root.put("format", "crypto-atlas-report").put("formatVersion", 1);
        root.put("target", result.target());
        root.put("toolVersion", result.toolVersion());
        root.put("startedAt", result.startedAt().toString());
        root.put("durationMillis", result.durationMillis());
        root.set("coverage", Json.MAPPER.valueToTree(result.coverage()));
        ArrayNode findings = root.putArray("findings");
        for (Finding f : result.findings()) {
            ObjectNode node = findings.addObject();
            node.put("id", f.id()).put("rule", f.ruleId()).put("api", f.api());
            node.put("rawValue", f.rawValue());
            node.set("algorithm", algorithm(f.algorithm()));
            node.put("resolution", f.resolution().name());
            node.put("evidence", f.evidence().name());
            node.put("context", f.context().name());
            node.set("location", location(f.location()));
            node.put("typeConfidence", f.typeConfidence());
            ArrayNode trail = node.putArray("trail");
            for (Step step : f.trail()) {
                ObjectNode s = trail.addObject();
                s.put("description", step.description());
                s.set("location", location(step.location()));
            }
        }
        return Json.write(root);
    }

    private static ObjectNode algorithm(Algorithm a) {
        ObjectNode node = Json.object();
        node.put("name", a.displayName()).put("family", a.family()).put("primitive", a.primitive().cycloneDx());
        node.put("digest", a.digest()).put("keyBits", a.keyBits()).put("curve", a.curve());
        node.put("mode", a.mode()).put("padding", a.padding());
        node.put("quantum", a.quantum().name()).put("classical", a.classical().name());
        return node;
    }

    private static ObjectNode location(Location l) {
        return Json.object().put("path", l.path()).put("line", l.line()).put("symbol", l.symbol());
    }
}
