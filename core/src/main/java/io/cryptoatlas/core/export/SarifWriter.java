package io.cryptoatlas.core.export;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.cryptoatlas.core.algorithm.ClassicalStatus;
import io.cryptoatlas.core.algorithm.QuantumStatus;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.ScanResult;
import io.cryptoatlas.core.model.Step;

/**
 * Writes SARIF 2.1.0 for GitHub code scanning. SARIF is a list of problems, so safe algorithms are left out;
 * the CBOM is the full inventory.
 */
public final class SarifWriter {

    private enum Rule {
        BROKEN("weak-today", "Cryptography that is weak today", "error"),
        QUANTUM("quantum-vulnerable", "Cryptography a quantum computer can break", "warning"),
        DEPRECATED("deprecated", "Cryptography that standards have withdrawn", "warning"),
        UNRESOLVED("unresolved-algorithm", "Crypto call whose algorithm could not be determined", "note");

        final String id;
        final String title;
        final String level;

        Rule(String id, String title, String level) {
            this.id = id;
            this.title = title;
            this.level = level;
        }
    }

    private SarifWriter() {
    }

    public static String write(ScanResult result) {
        return write(result, "");
    }

    /** @param prefix folder of the project inside its repository, because code scanning wants paths from there */
    public static String write(ScanResult result, String prefix) {
        ObjectNode root = Json.object();
        root.put("$schema", "https://json.schemastore.org/sarif-2.1.0.json").put("version", "2.1.0");
        ObjectNode run = root.putArray("runs").addObject();
        ObjectNode driver = run.putObject("tool").putObject("driver");
        driver.put("name", "Crypto Atlas").put("version", result.toolVersion());
        ArrayNode rules = driver.putArray("rules");
        for (Rule rule : Rule.values()) {
            ObjectNode node = rules.addObject().put("id", rule.id).put("name", rule.id);
            node.putObject("shortDescription").put("text", rule.title);
            node.putObject("defaultConfiguration").put("level", rule.level);
        }
        ArrayNode results = run.putArray("results");
        for (Finding f : result.findings()) {
            Rule rule = rule(f);
            // Code scanning tools show files, so what a server negotiates or a library contains stays in the other reports.
            boolean inProject = !f.location().path().contains("://") && !f.location().path().contains("!/")
                    && !f.location().path().startsWith("certificate:");
            if (rule != null && inProject) {
                result(results.addObject(), f, rule, prefix.isEmpty() ? "" : prefix + "/");
            }
        }
        return Json.write(root);
    }

    private static Rule rule(Finding f) {
        if (f.algorithm().quantum() == QuantumStatus.UNKNOWN) {
            return Rule.UNRESOLVED;
        }
        if (f.algorithm().classical() == ClassicalStatus.BROKEN) {
            return Rule.BROKEN;
        }
        if (f.algorithm().quantum() == QuantumStatus.VULNERABLE) {
            return Rule.QUANTUM;
        }
        return f.algorithm().classical() == ClassicalStatus.DEPRECATED ? Rule.DEPRECATED : null;
    }

    private static void result(ObjectNode node, Finding f, Rule rule, String prefix) {
        node.put("ruleId", rule.id);
        node.put("level", f.context() == CodeContext.TEST ? "note" : rule.level);
        node.putObject("message").put("text", rule == Rule.UNRESOLVED
                ? "The algorithm of " + f.api() + " could not be determined."
                : rule.title + ": " + f.algorithm().displayName() + " through " + f.api() + ".");
        location(node.putArray("locations").addObject(), f.location(), prefix);
        node.putObject("partialFingerprints").put("cryptoAtlasId/v1", f.id());
        if (!f.trail().isEmpty()) {
            ArrayNode related = node.putArray("relatedLocations");
            for (Step step : f.trail().stream().filter(t -> !t.location().path().contains("!/")).toList()) {
                ObjectNode entry = related.addObject();
                location(entry, step.location(), prefix);
                entry.putObject("message").put("text", step.description());
            }
        }
    }

    private static void location(ObjectNode node, Location l, String prefix) {
        ObjectNode physical = node.putObject("physicalLocation");
        physical.putObject("artifactLocation").put("uri", prefix + l.path());
        physical.putObject("region").put("startLine", Math.max(1, l.line()));
    }
}
