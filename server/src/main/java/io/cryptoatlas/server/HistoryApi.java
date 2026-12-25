package io.cryptoatlas.server;

import io.cryptoatlas.collector.git.GitProject;
import io.cryptoatlas.collector.git.Replay.Steps;
import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.drift.Comparison;
import io.cryptoatlas.core.drift.Gate;
import io.cryptoatlas.core.drift.Point;
import io.cryptoatlas.core.drift.Point.Arrival;
import io.cryptoatlas.core.drift.Policy;
import io.cryptoatlas.core.drift.Revision;
import io.cryptoatlas.core.drift.Use;
import io.cryptoatlas.server.Applications.Application;
import io.cryptoatlas.server.Scans.Scan;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** How a project changed: between any two scans, and through its past commits. */
@RestController
@RequestMapping("/api")
class HistoryApi {

    /** @param key what {@code compare} takes, such as {@code scan-12} or {@code commit-3-0} */
    record Moment(String key, OffsetDateTime at, String name, String detail, Map<Verdict, Integer> verdicts) {
    }

    /**
     * @param scans      finished scans, oldest first
     * @param commits    moments of the last replay, oldest first
     * @param replay     the newest replay, whatever became of it
     * @param noReplay   why the past cannot be replayed, or null
     * @param incomplete whether the repository has only its newest commits
     */
    record History(List<Moment> scans, List<Moment> commits, Replays.Replay replay, String noReplay, boolean incomplete, Rules.View rules) {
    }

    /**
     * @param by      the commit that brought it, when that is known
     * @param blocked whether the gate would stop it today
     * @param excused owner and reason of the exception that lets it pass
     */
    record Added(Use use, Revision by, boolean blocked, String excused) {
    }

    /** @param note why the two may differ for other reasons than the code, or null */
    record Change(List<Added> added, List<Use> removed, List<Comparison.Move> moved, int same, String note) {
    }

    record Wanted(Steps steps, Integer most) {
    }

    private final Applications applications;
    private final Scans scans;
    private final Replays replays;

    HistoryApi(Applications applications, Scans scans, Replays replays) {
        this.applications = applications;
        this.scans = scans;
        this.replays = replays;
    }

    @GetMapping("/applications/{id}/history")
    History history(@PathVariable long id) throws InterruptedException {
        Application application = applications.get(id);
        List<Scan> done = scans.finished(id);
        String problem = null;
        boolean shallow = false;
        try {
            shallow = GitProject.open(Path.of(application.folder())).isShallow();
        } catch (IOException e) {
            problem = e.getMessage();
        }
        List<Moment> commits = replays.shown(id).map(r -> replays.rows(r.id()).stream()
                .map(p -> new Moment("commit-" + r.id() + "-" + p.position(), p.at(), p.name(), p.subject(), p.verdicts())).toList()).orElse(List.of());
        List<Use> now = done.isEmpty() ? List.of() : scans.uses(done.getLast().id());
        return new History(done.stream().map(s -> new Moment("scan-" + s.id(), s.finishedAt(), "Scan " + s.id(), s.counts().findings() + " uses", s.counts().verdicts())).toList(),
                commits, replays.newest(id).orElse(null), problem, shallow, Rules.view(application, now));
    }

    @PostMapping("/applications/{id}/replays")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Replays.Replay replay(@PathVariable long id, @RequestBody Wanted wanted) {
        return replays.request(id, wanted.steps == null ? Steps.AUTO : wanted.steps, wanted.most == null ? 12 : wanted.most);
    }

    @PostMapping("/replays/{id}/cancel")
    Replays.Replay cancel(@PathVariable long id) {
        return replays.cancel(id);
    }

    /** @param from a moment, or nothing to see everything that was there at {@code to} */
    @GetMapping("/applications/{id}/compare")
    Change compare(@PathVariable long id, @RequestParam(required = false) String from, @RequestParam String to) {
        Application application = applications.get(id);
        long[] end = parse(to);
        long[] start = from == null || from.isBlank() ? null : parse(from);
        if (start != null && start.length != end.length) {
            throw Problem.invalid("A scan and a past commit cannot be compared, because a scan also reads compiled code and recordings.");
        }
        return end.length == 1 ? scans(application, start == null ? null : start[0], end[0]) : commits(application, start, end);
    }

    /** One number for a scan, two for a moment of a replay. */
    private static long[] parse(String key) {
        if (!key.matches("scan-\\d{1,18}|commit-\\d{1,18}-\\d{1,4}")) {
            throw Problem.invalid("There is no moment named " + key + ".");
        }
        String[] parts = key.split("-");
        return parts.length == 2 ? new long[]{Long.parseLong(parts[1])} : new long[]{Long.parseLong(parts[1]), Long.parseLong(parts[2])};
    }

    private Change scans(Application application, Long from, long to) {
        Scan second = own(application, to);
        List<Use> now = scans.uses(to);
        String note = null;
        List<Use> before = List.of();
        if (from != null) {
            Scan first = own(application, from);
            before = scans.uses(from);
            if (!first.options().equals(second.options())) {
                note = "The two scans had different options, so a part of the difference may not come from the code.";
            } else if (!first.toolVersion().equals(second.toolVersion())) {
                note = "The two scans were made by different versions of Crypto Atlas, so a part of the difference may not come from the code.";
            }
        }
        return change(application, Comparison.between(before, now), now, Map.of(), note);
    }

    private Scan own(Application application, long id) {
        Scan scan = scans.get(id);
        if (scan.applicationId() != application.id() || scan.status() != Scans.Status.DONE) {
            throw Problem.missing("finished scan");
        }
        return scan;
    }

    private Change commits(Application application, long[] from, long[] to) {
        if (from != null && from[0] != to[0] || replays.get(to[0]).applicationId() != application.id()) {
            throw Problem.missing("moment");
        }
        int first = from == null ? -1 : (int) Math.min(from[1], to[1]);
        List<Point> points = replays.points(to[0], (int) (from == null ? to[1] : Math.max(from[1], to[1])));
        if (points.size() <= first + 1) {
            throw Problem.missing("moment");
        }
        Map<String, String> renamed = new HashMap<>();
        Map<String, Revision> brought = new HashMap<>();
        for (Point point : points.subList(first + 1, points.size())) {
            Set<String> known = new HashSet<>(renamed.values());
            renamed.replaceAll((old, path) -> point.renamed().getOrDefault(path, path));
            point.renamed().forEach((old, path) -> {
                if (!known.contains(old)) {
                    renamed.putIfAbsent(old, path);
                }
            });
            for (Arrival a : point.added()) {
                if (a.by() != null) {
                    brought.put(a.use().id() + a.use().algorithm(), a.by());
                    brought.put(alike(a.use()), a.by());
                }
            }
        }
        List<Use> now = points.getLast().uses();
        return change(application, Comparison.between(first < 0 ? List.of() : points.get(first).uses(), now, renamed), now, brought, null);
    }

    /** Finds the commit of a use that moved after it came. */
    private static String alike(Use u) {
        return u.symbol() + "|" + u.api() + "|" + u.algorithm();
    }

    private static Change change(Application application, Comparison c, List<Use> now, Map<String, Revision> brought, String note) {
        Policy policy;
        try {
            policy = Rules.read(application);
        } catch (IOException e) {
            policy = Policy.DEFAULT;
        }
        Gate gate = Gate.check(c, now, policy, LocalDate.now());
        Set<Use> blocked = new HashSet<>(gate.blocked());
        Map<Use, String> excused = new HashMap<>();
        gate.excused().forEach(e -> excused.put(e.use(), e.by().owner() + ", until " + e.by().until() + ": " + e.by().reason()));
        List<Added> added = new ArrayList<>();
        for (Use u : c.added()) {
            Revision by = brought.getOrDefault(u.id() + u.algorithm(), brought.get(alike(u)));
            added.add(new Added(u, by, blocked.contains(u), excused.get(u)));
        }
        return new Change(added, c.removed(), c.moved(), c.same(), note);
    }
}
