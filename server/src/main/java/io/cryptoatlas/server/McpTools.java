package io.cryptoatlas.server;

import io.cryptoatlas.core.plan.Plan;
import io.cryptoatlas.core.plan.Planner;
import io.cryptoatlas.core.plan.Scenario;
import io.cryptoatlas.core.risk.Assumptions;
import io.cryptoatlas.server.Applications.Application;
import io.cryptoatlas.server.Scans.Scan;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The questions that an AI assistant can ask. Each answers from the newest finished scan and changes nothing. */
@Component
class McpTools {

    /** @param inputSchema a JSON Schema */
    record Tool(String name, String title, String description, Map<String, Object> inputSchema, Map<String, Object> annotations) {
    }

    private static final int MOST = 100;
    private static final Map<String, Object> READS = Map.of("readOnlyHint", true, "destructiveHint", false, "idempotentHint", true, "openWorldHint", false);
    private static final Map<String, Object> APPLICATION = Map.of("type", "integer", "description", "The application's id, from list_applications");

    private static final List<Tool> TOOLS = List.of(
            tool("list_applications", "List applications", "Every project that Crypto Atlas knows, with the totals of its newest scan.", Map.of()),
            tool("search_findings", "Search the inventory", "Finds uses of cryptography in one application, worst first. A verdict is WEAK "
                            + "(broken today), QUANTUM (a quantum computer would break it), WITHDRAWN (no longer approved by current standards), "
                            + "UNKNOWN (the algorithm could not be worked out) or OK.",
                    Map.of("application", APPLICATION,
                            "text", text("Words that must all appear in the algorithm, call, file, method or part"),
                            "verdict", Map.of("type", "string", "enum", List.of("WEAK", "QUANTUM", "WITHDRAWN", "UNKNOWN", "OK")),
                            "tests", Map.of("type", "boolean", "description", "Also list uses in test code. Default: false"),
                            "offset", Map.of("type", "integer", "minimum", 0),
                            "limit", Map.of("type", "integer", "minimum", 1, "maximum", MOST, "description", "Default: 25")), "application"),
            tool("get_finding", "Explain one finding", "One use of cryptography with its evidence, the way its value took to the call, "
                            + "other algorithms that can reach the same call, contradictions between kinds of evidence, and the lines of code around it.",
                    Map.of("application", APPLICATION, "finding", text("The finding's id, such as CA-1a2b3c4d5e6f")), "application", "finding"),
            tool("get_coverage", "What the scan could not see", "Files that were not read, notes, and places where kinds of evidence disagree. "
                    + "Ask this before saying that something is absent.", Map.of("application", APPLICATION), "application"),
            tool("get_exposure", "Risk by algorithm", "Risk points for each algorithm in each part, highest first, under the saved assumptions "
                            + "about when a quantum computer arrives. Leave the application out to compare all of them.",
                    Map.of("application", APPLICATION, "qDay", Map.of("type", "number", "description", "Try another year for the quantum computer, such as 2032"))),
            tool("get_plan", "Migration plan", "The order in which to replace what is at risk, with what each step needs first, its estimated working days "
                            + "and the risk it removes.",
                    Map.of("application", APPLICATION, "daysPerMonth", Map.of("type", "number", "description", "Working days the team has each month. Default: 20"))),
            tool("get_changes", "What changed since the scan before", "Uses of cryptography that came, went or moved between the last two finished scans.",
                    Map.of("application", APPLICATION), "application"));

    private final Applications applications;
    private final Scans scans;
    private final Findings findings;
    private final ScanApi details;
    private final RiskApi risks;
    private final Risk risk;
    private final HistoryApi history;

    McpTools(Applications applications, Scans scans, Findings findings, ScanApi details, RiskApi risks, Risk risk, HistoryApi history) {
        this.applications = applications;
        this.scans = scans;
        this.findings = findings;
        this.details = details;
        this.risks = risks;
        this.risk = risk;
        this.history = history;
    }

    List<Tool> all() {
        return TOOLS;
    }

    Object call(String name, JsonNode given) {
        return switch (name) {
            case "list_applications" -> Map.of("applications", applications.all().stream().map(this::application).toList());
            case "search_findings" -> search(given);
            case "get_finding" -> {
                Scan scan = latest(given);
                yield seen(scan, details.finding(scan.id(), required(given, "finding")));
            }
            case "get_coverage" -> {
                Scan scan = latest(given);
                yield seen(scan, scans.coverage(scan.id()));
            }
            case "get_exposure" -> exposure(given);
            case "get_plan" -> plan(given);
            case "get_changes" -> changes(given);
            default -> throw new IllegalArgumentException("There is no tool named " + name);
        };
    }

    private Object application(Application a) {
        Map<String, Object> all = new LinkedHashMap<>(Map.of("id", a.id(), "name", a.name()));
        Scan scan = scans.latest(a.id()).stream().findFirst().orElse(null);
        all.put("scanned", scan == null ? "never" : scan.finishedAt());
        if (scan != null) {
            all.put("counts", scan.counts());
        }
        return all;
    }

    private Object search(JsonNode given) {
        Scan scan = latest(given);
        Map<String, List<String>> filters = new LinkedHashMap<>();
        if (!given.path("tests").asBoolean(false)) {
            filters.put("context", List.of("PRODUCTION"));
        }
        if (given.path("verdict").isString()) {
            filters.put("verdict", List.of(given.get("verdict").asString()));
        }
        Findings.Page page = findings.search(scan.id(), given.path("text").asString(""), filters, "verdict", false,
                given.path("offset").asInt(0), Math.clamp(given.path("limit").asInt(25), 1, MOST));
        return seen(scan, Map.of("total", page.total(), "findings", page.rows()));
    }

    private Object exposure(JsonNode given) {
        Assumptions a = risk.assumptions();
        if (given.path("qDay").isNumber()) {
            a = new Assumptions(given.get("qDay").asDouble(), a.migrationYears(), a.exposureWeight(), a.withdrawn());
        }
        RiskApi.Exposure e = risks.exposure(optional(given), a);
        return Map.of("assumptions", e.assumptions(), "totals", e.totals(), "rows", e.rows().stream().limit(MOST).toList(),
                "moreRows", Math.max(0, e.rows().size() - MOST), "algorithmsNotKnown", e.unknown());
    }

    private Object plan(JsonNode given) {
        Scenario start = Scenario.start();
        Scenario wanted = new Scenario(risk.assumptions(), given.path("daysPerMonth").asDouble(start.daysPerMonth()), start.monthsPerWave(), null, null, null);
        Plan plan = Planner.plan(risk.subjects(optional(given)), wanted, LocalDate.now());
        return Map.of("days", plan.days(), "years", plan.years(), "steps", plan.steps().stream().limit(MOST).toList(),
                "moreSteps", Math.max(0, plan.steps().size() - MOST), "algorithmsNotKnown", plan.unknown());
    }

    private Object changes(JsonNode given) {
        long id = required(given);
        applications.get(id);
        List<Scan> done = scans.finished(id);
        if (done.size() < 2) {
            throw new IllegalArgumentException("This application has fewer than two finished scans, so there is nothing to compare.");
        }
        Scan to = done.getLast();
        Scan from = done.get(done.size() - 2);
        HistoryApi.Change c = history.compare(id, "scan-" + from.id(), "scan-" + to.id());
        Map<String, Object> all = new LinkedHashMap<>();
        all.put("from", from.finishedAt());
        all.put("to", to.finishedAt());
        all.put("totals", Map.of("added", c.added().size(), "removed", c.removed().size(), "moved", c.moved().size(), "same", c.same()));
        all.put("added", c.added().stream().limit(MOST).toList());
        all.put("removed", c.removed().stream().limit(MOST).toList());
        if (c.note() != null) {
            all.put("note", c.note());
        }
        return all;
    }

    private Scan latest(JsonNode given) {
        Application a = applications.get(required(given));
        return scans.latest(a.id()).stream().findFirst()
                .orElseThrow(() -> new IllegalArgumentException(a.name() + " has not been scanned yet."));
    }

    private static Object seen(Scan scan, Object answer) {
        return Map.of("scanned", scan.finishedAt(), "answer", answer);
    }

    private static long required(JsonNode given) {
        if (!given.path("application").isIntegralNumber()) {
            throw new IllegalArgumentException("Give the application's id, from list_applications.");
        }
        return given.get("application").asLong();
    }

    private static String required(JsonNode given, String name) {
        if (!given.path(name).isString()) {
            throw new IllegalArgumentException("Give the " + name + "'s id.");
        }
        return given.get(name).asString();
    }

    private static Long optional(JsonNode given) {
        return given.path("application").isIntegralNumber() ? given.get("application").asLong() : null;
    }

    private static Map<String, Object> text(String description) {
        return Map.of("type", "string", "description", description);
    }

    private static Tool tool(String name, String title, String description, Map<String, Object> properties, String... required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", new TreeMap<>(properties)); // always in the same order, so that clients can keep the list
        schema.put("required", Arrays.asList(required));
        schema.put("additionalProperties", false);
        return new Tool(name, title, description, schema, READS);
    }
}
