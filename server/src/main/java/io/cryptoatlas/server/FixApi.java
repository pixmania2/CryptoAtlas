package io.cryptoatlas.server;

import io.cryptoatlas.fix.Evidence;
import io.cryptoatlas.fix.FixReport;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/** The fix lab: what can be fixed, and what happened when a fix was tried. */
@RestController
@RequestMapping("/api")
class FixApi {

    record Wanted(String findingId) {
    }

    private final Fixes fixes;

    FixApi(Fixes fixes) {
        this.fixes = fixes;
    }

    @GetMapping("/applications/{id}/fixable")
    Fixes.Fixable fixable(@PathVariable long id) {
        return fixes.fixable(id);
    }

    @GetMapping("/scans/{scan}/findings/{finding}/fix")
    ResponseEntity<Fixes.Advice> advice(@PathVariable long scan, @PathVariable String finding) {
        return fixes.advice(scan, finding).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/applications/{id}/fixes")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Fixes.Fix request(@PathVariable long id, @RequestBody Wanted wanted) {
        return fixes.request(id, wanted.findingId);
    }

    @GetMapping("/fixes/{id}")
    Fixes.Detail fix(@PathVariable long id) {
        return fixes.detail(id);
    }

    @PostMapping("/fixes/{id}/cancel")
    Fixes.Fix cancel(@PathVariable long id) {
        return fixes.cancel(id);
    }

    @PostMapping("/fixes/{id}/branch")
    Fixes.Fix branch(@PathVariable long id) {
        return fixes.branch(id);
    }

    @GetMapping("/fixes/{id}/evidence")
    ResponseEntity<byte[]> evidence(@PathVariable long id) {
        return file(id, ".md", Evidence.markdown(report(id)));
    }

    @GetMapping("/fixes/{id}/diff")
    ResponseEntity<byte[]> diff(@PathVariable long id) {
        return file(id, ".diff", report(id).diff());
    }

    private FixReport report(long id) {
        FixReport report = fixes.detail(id).report();
        if (report == null) {
            throw Problem.missing("finished fix");
        }
        return report;
    }

    private static ResponseEntity<byte[]> file(long id, String ending, String text) {
        return ResponseEntity.ok().contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("fix-" + id + ending).build().toString())
                .body(text.getBytes(StandardCharsets.UTF_8));
    }
}
