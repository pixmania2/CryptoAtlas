package io.cryptoatlas.server;

import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.export.CbomWriter;
import io.cryptoatlas.core.export.ReportWriter;
import io.cryptoatlas.core.export.SarifWriter;
import io.cryptoatlas.core.map.MapBuilder;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Component;
import io.cryptoatlas.core.model.Conflict;
import io.cryptoatlas.core.model.Evidence;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.ScanResult;
import io.cryptoatlas.server.Scans.Scan;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Function;

@RestController
@RequestMapping("/api/scans/{id}")
class ScanApi {

    /**
     * @param name      the algorithm's readable name
     * @param part      the part of the system that it belongs to
     * @param conflicts disagreements that this finding's evidence takes part in
     * @param others    other algorithms that can reach the same call
     */
    record Detail(Finding finding, String name, String verdict, String quantum, String classical, String primitive, String part,
                  List<Conflict> conflicts, List<Other> others, SourceViewer.Excerpt source) {
    }

    record Other(String id, String name, String verdict) {
    }

    private final Scans scans;
    private final Findings findings;
    private final Applications applications;
    private final SourceViewer source;

    ScanApi(Scans scans, Findings findings, Applications applications, SourceViewer source) {
        this.scans = scans;
        this.findings = findings;
        this.applications = applications;
        this.source = source;
    }

    @GetMapping
    Scan scan(@PathVariable long id) {
        return scans.get(id);
    }

    @PostMapping("/cancel")
    Scan cancel(@PathVariable long id) {
        return scans.cancel(id);
    }

    @GetMapping("/findings")
    Findings.Page search(@PathVariable long id, @RequestParam MultiValueMap<String, String> query,
                         @RequestParam(defaultValue = "") String text, @RequestParam(defaultValue = "verdict") String order,
                         @RequestParam(defaultValue = "false") boolean descending,
                         @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "100") int limit) {
        scans.get(id);
        MultiValueMap<String, String> filters = new org.springframework.util.LinkedMultiValueMap<>(query);
        filters.keySet().retainAll(Findings.filters());
        return findings.search(id, text, filters, order, descending, offset, limit);
    }

    @GetMapping("/findings/{finding}")
    Detail finding(@PathVariable long id, @PathVariable String finding) {
        Scan scan = scans.get(id);
        ScanResult result = scans.result(id);
        Finding f = result.findings().stream().filter(x -> x.id().equals(finding)).findFirst().orElseThrow(() -> Problem.missing("finding"));
        Component part = MapBuilder.owner(result.components(), f.location());
        Algorithm a = f.algorithm();
        List<Evidence> proof = f.proof();
        List<Conflict> conflicts = result.conflicts().stream().filter(c -> c.sides().stream().anyMatch(proof::contains)).toList();
        List<Other> others = f.location().line() == 0 ? List.of() : result.findings().stream()
                .filter(x -> x != f && x.location().equals(f.location()) && x.api().equals(f.api()))
                .map(x -> new Other(x.id(), x.algorithm().displayName(), x.algorithm().verdict().name())).toList();
        return new Detail(f, a.displayName(), a.verdict().name(), a.quantum().name(), a.classical().name(), a.primitive().cycloneDx(),
                part == null ? "" : part.name(), conflicts, others,
                source.around(applications.get(scan.applicationId()).folder(), f.location().path(), f.location().line(), scan.startedAt()));
    }

    /** What the scan could not see, and where kinds of evidence disagree. */
    @GetMapping("/coverage")
    JsonNode coverage(@PathVariable long id) {
        return scans.coverage(id);
    }

    @GetMapping("/export/{format}")
    ResponseEntity<byte[]> export(@PathVariable long id, @PathVariable String format) {
        return switch (format) {
            case "cbom" -> file(id, "cbom.json", CbomWriter::write);
            case "sarif" -> file(id, "findings.sarif", SarifWriter::write);
            case "report" -> file(id, "report.json", ReportWriter::write);
            default -> throw Problem.missing("export");
        };
    }

    /** The same file that the command line tool writes for this scan. */
    private ResponseEntity<byte[]> file(long id, String name, Function<ScanResult, String> writer) {
        ScanResult all = scans.result(id);
        String text = writer.apply(all.withFindings(all.findings().stream().filter(f -> f.context() == CodeContext.PRODUCTION).toList()));
        String application = applications.get(scans.get(id).applicationId()).name().replaceAll("[^\\w.-]+", "-");
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(application + "-" + name).build().toString())
                .body(text.getBytes(StandardCharsets.UTF_8));
    }
}
