package io.cryptoatlas.collector.git;

import io.cryptoatlas.collector.Estate;
import io.cryptoatlas.core.drift.Comparison;
import io.cryptoatlas.core.drift.Point;
import io.cryptoatlas.core.drift.Point.Arrival;
import io.cryptoatlas.core.drift.Revision;
import io.cryptoatlas.core.drift.Use;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Scans the past of a project, one commit after the other, and works out what came and what went between them. */
public final class Replay {

    /** Which commits to look at. */
    public enum Steps {
        /** Releases when the project has at least two tags, or else commits. */
        AUTO, RELEASES, COMMITS
    }

    @FunctionalInterface
    public interface Listener {
        /** @return false to stop */
        boolean arrived(Point point, int number, int total) throws IOException;
    }

    private final GitProject project;
    private final Path mavenRepository;
    private final Path temporary;

    /** @param temporary where the copy is made, or null for the computer's usual place */
    public Replay(GitProject project, Path mavenRepository, Path temporary) {
        this.project = project;
        this.mavenRepository = mavenRepository;
        this.temporary = temporary;
    }

    /** At most {@code most} commits, evenly spread, oldest first. The first and the newest are always among them. */
    public List<Revision> choose(Steps steps, int most) throws IOException, InterruptedException {
        Revision now = project.find("HEAD").orElseThrow();
        List<Revision> all = steps == Steps.COMMITS ? List.of() : project.releases(now);
        if (steps == Steps.COMMITS || steps == Steps.AUTO && all.size() < 2) {
            all = project.history(now);
        } else if (all.isEmpty()) {
            throw new IOException("This project has no tags that lead to its current commit. Look at its commits instead.");
        } else if (!all.getLast().hash().equals(now.hash())) {
            all = new ArrayList<>(all);
            all.add(now);
        }
        return spread(all, Math.max(2, most));
    }

    static <T> List<T> spread(List<T> all, int most) {
        if (all.size() <= most) {
            return List.copyOf(all);
        }
        List<T> some = new ArrayList<>();
        for (int i = 0; i < most; i++) {
            some.add(all.get((int) Math.round(i * (all.size() - 1.0) / (most - 1))));
        }
        return some;
    }

    /** Every commit is scanned with the {@code atlas.yaml} of today, so that the numbers can be compared. */
    public void run(List<Revision> revisions, Listener listener) throws IOException, InterruptedException {
        Path file = project.folder().resolve(Estate.FILE);
        String estate = Files.isRegularFile(file) ? Files.readString(file) : null;
        try (PastScans scans = new PastScans(project, mavenRepository, temporary)) {
            Revision last = null;
            List<Use> before = List.of();
            for (int i = 0; i < revisions.size(); i++) {
                Revision at = revisions.get(i);
                List<Use> uses = Use.of(scans.scan(at, estate));
                Map<String, String> renamed = last == null ? Map.of() : project.renames(last, at);
                Comparison c = Comparison.between(before, uses, renamed);
                if (last != null) {
                    c = project.carriedOver(c, last, at);
                }
                Point point = new Point(at, uses, arrivals(c.added(), last, at), c.removed(), c.moved().size(), renamed);
                if (!listener.arrived(point, i + 1, revisions.size())) {
                    return;
                }
                last = at;
                before = uses;
            }
        }
    }

    private List<Arrival> arrivals(List<Use> added, Revision last, Revision at) throws IOException, InterruptedException {
        Map<String, Map<Integer, Revision>> authors = new HashMap<>();
        Map<String, Set<Integer>> lines = added.stream().collect(Collectors.groupingBy(Use::path, Collectors.mapping(Use::line, Collectors.toCollection(TreeSet::new))));
        for (Map.Entry<String, Set<Integer>> e : lines.entrySet()) {
            authors.put(e.getKey(), project.authors(at, e.getKey(), e.getValue()));
        }
        Map<String, Boolean> between = new HashMap<>();
        List<Arrival> arrivals = new ArrayList<>();
        for (Use use : added) {
            Revision by = authors.get(use.path()).get(use.line());
            // A line can be older than the use on it, for example when a constant elsewhere changed its value.
            if (by != null && last != null) {
                if (!between.containsKey(by.hash())) {
                    between.put(by.hash(), project.isBetween(by, last, at));
                }
                by = between.get(by.hash()) ? by : null;
            }
            arrivals.add(new Arrival(use, by));
        }
        return arrivals;
    }
}
