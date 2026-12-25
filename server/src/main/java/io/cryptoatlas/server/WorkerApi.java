package io.cryptoatlas.server;

import io.cryptoatlas.core.drift.Point;
import io.cryptoatlas.core.model.ScanResult;
import io.cryptoatlas.fix.FixReport;
import io.cryptoatlas.server.Scans.Job;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Where workers fetch scans, fixes and replays and hand in results. Workers read untrusted projects, so they get this narrow door and
 * never the database.
 */
@RestController
@RequestMapping("/worker")
class WorkerApi {

    static final String TOKEN = "X-Atlas-Worker";

    record Text(String text) {
    }

    record Walked(int position, Point point) {
    }

    record Answer(boolean carryOn) {
    }

    private final Scans scans;
    private final Fixes fixes;
    private final Replays replays;
    private final WorkerToken token;

    WorkerApi(Scans scans, Fixes fixes, Replays replays, WorkerToken token) {
        this.scans = scans;
        this.fixes = fixes;
        this.replays = replays;
        this.token = token;
    }

    @PostMapping("/claim")
    ResponseEntity<Job> claim(@RequestHeader(name = TOKEN, defaultValue = "") String shown) {
        check(shown);
        return scans.claim().map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/scans/{id}/progress")
    Answer progress(@RequestHeader(name = TOKEN, defaultValue = "") String shown, @PathVariable long id, @RequestBody Text progress) {
        check(shown);
        return new Answer(scans.progress(id, progress.text));
    }

    @PostMapping("/scans/{id}/result")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void result(@RequestHeader(name = TOKEN, defaultValue = "") String shown, @PathVariable long id, @RequestBody ScanResult result) {
        check(shown);
        scans.finish(id, result);
    }

    @PostMapping("/scans/{id}/failure")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void failure(@RequestHeader(name = TOKEN, defaultValue = "") String shown, @PathVariable long id, @RequestBody Text problem) {
        check(shown);
        scans.fail(id, problem.text);
    }

    @PostMapping("/fixes/claim")
    ResponseEntity<Fixes.Job> claimFix(@RequestHeader(name = TOKEN, defaultValue = "") String shown) {
        check(shown);
        return fixes.claim().map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/fixes/{id}/progress")
    Answer fixProgress(@RequestHeader(name = TOKEN, defaultValue = "") String shown, @PathVariable long id, @RequestBody Text progress) {
        check(shown);
        return new Answer(fixes.progress(id, progress.text));
    }

    @PostMapping("/fixes/{id}/result")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void fixResult(@RequestHeader(name = TOKEN, defaultValue = "") String shown, @PathVariable long id, @RequestBody FixReport report) {
        check(shown);
        fixes.finish(id, report);
    }

    @PostMapping("/fixes/{id}/failure")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void fixFailure(@RequestHeader(name = TOKEN, defaultValue = "") String shown, @PathVariable long id, @RequestBody Text problem) {
        check(shown);
        fixes.fail(id, problem.text);
    }

    @PostMapping("/replays/claim")
    ResponseEntity<Replays.Job> claimReplay(@RequestHeader(name = TOKEN, defaultValue = "") String shown) {
        check(shown);
        return replays.claim().map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/replays/{id}/progress")
    Answer replayProgress(@RequestHeader(name = TOKEN, defaultValue = "") String shown, @PathVariable long id, @RequestBody Text progress) {
        check(shown);
        return new Answer(replays.progress(id, progress.text));
    }

    @PostMapping("/replays/{id}/points")
    Answer replayPoint(@RequestHeader(name = TOKEN, defaultValue = "") String shown, @PathVariable long id, @RequestBody Walked walked) {
        check(shown);
        return new Answer(replays.add(id, walked.position, walked.point));
    }

    @PostMapping("/replays/{id}/result")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void replayResult(@RequestHeader(name = TOKEN, defaultValue = "") String shown, @PathVariable long id) {
        check(shown);
        replays.finish(id);
    }

    @PostMapping("/replays/{id}/failure")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void replayFailure(@RequestHeader(name = TOKEN, defaultValue = "") String shown, @PathVariable long id, @RequestBody Text problem) {
        check(shown);
        replays.fail(id, problem.text);
    }

    private void check(String shown) {
        if (!MessageDigest.isEqual(shown.getBytes(StandardCharsets.UTF_8), token.value().getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }
}
