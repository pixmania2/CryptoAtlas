package io.cryptoatlas.server;

import io.cryptoatlas.core.map.CryptoMap;
import io.cryptoatlas.server.Applications.Application;
import io.cryptoatlas.server.Scans.Scan;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
class ApplicationApi {

    /** @param latest the newest finished scan; {@code current} is the newest of any kind */
    record Overview(long id, String name, String folder, Scan latest, Scan current) {
    }

    record NewApplication(String name, String folder) {
    }

    private final Applications applications;
    private final Scans scans;
    private final Maps maps;
    private final Audit audit;

    ApplicationApi(Applications applications, Scans scans, Maps maps, Audit audit) {
        this.applications = applications;
        this.scans = scans;
        this.maps = maps;
        this.audit = audit;
    }

    @GetMapping("/applications")
    List<Overview> all() {
        return applications.all().stream().map(this::overview).toList();
    }

    @GetMapping("/applications/{id}")
    Overview one(@PathVariable long id) {
        return overview(applications.get(id));
    }

    private Overview overview(Application a) {
        List<Scan> own = scans.of(a.id());
        Scan latest = scans.latest(a.id()).stream().findFirst().orElse(null);
        return new Overview(a.id(), a.name(), a.folder(), latest, own.isEmpty() ? null : own.getFirst());
    }

    @PostMapping("/applications")
    @ResponseStatus(HttpStatus.CREATED)
    Application add(@RequestBody NewApplication wanted) {
        return applications.add(wanted.name, wanted.folder);
    }

    @DeleteMapping("/applications/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable long id) {
        applications.remove(id);
    }

    @GetMapping("/applications/{id}/scans")
    List<Scan> scans(@PathVariable long id) {
        applications.get(id);
        return scans.of(id);
    }

    @PostMapping("/applications/{id}/scans")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Scan scan(@PathVariable long id, @RequestBody ScanOptions options) {
        return scans.request(id, options);
    }

    /** The map of one application, or of all of them together, from their newest finished scans. */
    @GetMapping("/map")
    CryptoMap map(@RequestParam(required = false) Long application) {
        return maps.of(scans.latest(application).stream().map(Scan::id).toList());
    }

    @GetMapping("/audit")
    List<Audit.Entry> audit() {
        return audit.latest();
    }
}
