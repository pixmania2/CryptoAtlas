package io.cryptoatlas.server;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Help from a language model, when one is chosen. A question is shown first, and sent only with its digest. */
@RestController
@RequestMapping("/api")
class AssistantApi {

    record Seen(String digest) {
    }

    private final Assistant assistant;

    AssistantApi(Assistant assistant) {
        this.assistant = assistant;
    }

    @GetMapping("/ai")
    Assistant.About about() {
        return assistant.about();
    }

    @GetMapping("/scans/{scan}/findings/{finding}/ai")
    Assistant.Question question(@PathVariable long scan, @PathVariable String finding, @RequestParam Assistant.Kind kind) {
        return assistant.question(kind, scan, finding);
    }

    @PostMapping("/scans/{scan}/findings/{finding}/ai/explain")
    Assistant.Answer explain(@PathVariable long scan, @PathVariable String finding, @RequestBody Seen seen) {
        return assistant.explain(scan, finding, seen.digest);
    }

    @PostMapping("/scans/{scan}/findings/{finding}/ai/draft")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Fixes.Fix draft(@PathVariable long scan, @PathVariable String finding, @RequestBody Seen seen) {
        return assistant.draft(scan, finding, seen.digest);
    }
}
