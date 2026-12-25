package io.cryptoatlas.benchmark;

import io.cryptoatlas.collector.bytecode.BytecodeCollector;
import io.cryptoatlas.collector.config.ConfigCollector;
import io.cryptoatlas.collector.java.JavaCollector;
import io.cryptoatlas.collector.java.LocalLibraries;
import io.cryptoatlas.collector.script.ScriptCollector;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Coverage;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.Resolution;
import io.cryptoatlas.core.model.ScanResult;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Scores the scanner against an answer key. Each expected item is one algorithm at one marked line, so a call that
 * three algorithms can reach counts three times, and finding only one of them is two misses.
 *
 * <p>Usage: {@code Benchmark FOLDER [--settings] [--without-libraries] [--fail-below PERCENT]}. The folder holds
 * {@code answer-key.yaml}.
 */
public final class Benchmark {

    private static final Pattern MARKER = Pattern.compile("(?://|#) (AK\\d+)");

    record Item(String id, String algorithm, boolean test) implements Comparable<Item> {
        @Override
        public int compareTo(Item o) {
            return toString().compareTo(o.toString());
        }

        @Override
        public String toString() {
            return id + " " + algorithm + (test ? " (test only)" : "");
        }
    }

    /** The result of one run. Percentages are of expected items (caught) and of reported items (correct). */
    record Score(int places, Set<Item> expected, Set<Item> found, List<String> wrongCertainty, ScanResult result) {

        Set<Item> missed() {
            Set<Item> missed = new TreeSet<>(expected);
            missed.removeAll(found);
            return missed;
        }

        Set<Item> extra() {
            Set<Item> extra = new TreeSet<>(found);
            extra.removeAll(expected);
            return extra;
        }

        int hits() {
            return expected.size() - missed().size();
        }

        double caught() {
            return 100.0 * hits() / expected.size();
        }

        double correct() {
            return found.isEmpty() ? 0 : 100.0 * hits() / found.size();
        }
    }

    public static void main(String[] args) throws IOException {
        List<String> options = List.of(args);
        Path folder = Path.of(args[0]);
        boolean libraries = !options.contains("--without-libraries");
        int limit = options.contains("--fail-below") ? Integer.parseInt(options.get(options.indexOf("--fail-below") + 1)) : 0;

        List<Path> jars = libraries
                ? LocalLibraries.find(folder, Path.of(System.getProperty("user.home"), ".m2", "repository")) : List.of();
        if (options.contains("--settings")) {
            print(scoreSettings(folder));
            return;
        }
        Score score = score(folder, jars);

        System.out.printf("%s, library types %s%n", folder.getFileName(), libraries ? "available (" + jars.size() + " jars)" : "missing");
        print(score);
        if (score.caught() < limit || score.correct() < limit) {
            System.err.println("Below the required " + limit + "%");
            System.exit(1);
        }
    }

    static void print(Score score) {
        System.out.printf("  expected %d items at %d places, reported %d%n", score.expected().size(), score.places(), score.found().size());
        System.out.printf("  caught   %.1f%% (%d of %d)%n", score.caught(), score.hits(), score.expected().size());
        System.out.printf("  correct  %.1f%% (%d of %d)%n", score.correct(), score.hits(), score.found().size());
        System.out.printf("  time     %.1f s%n", score.result().durationMillis() / 1000.0);
        score.missed().forEach(i -> System.out.println("  missed   " + i));
        score.extra().forEach(i -> System.out.println("  extra    " + i));
        score.wrongCertainty().forEach(i -> System.out.println("  certainty " + i));
        score.result().coverage().failedFiles().forEach(f -> System.out.println("  unreadable " + f));
    }

    static Score score(Path folder, List<Path> jars) throws IOException {
        ScanResult java = new JavaCollector(jars, message -> { }).scan(folder, "benchmark");
        ScriptCollector.Result scripts = new ScriptCollector(message -> { }).scan(folder);
        List<Finding> all = new ArrayList<>(java.findings());
        all.addAll(scripts.findings());
        ScanResult result = java.withFindings(all);
        Map<String, String> markers = markers(folder);
        Set<Item> expected = new TreeSet<>();
        Map<String, String> certainty = new HashMap<>();
        answerKey(folder.resolve("answer-key.yaml"), expected, certainty);

        Set<Item> found = new TreeSet<>();
        List<String> wrongCertainty = new ArrayList<>();
        for (Finding f : result.findings()) {
            String id = markers.getOrDefault(f.location().toString(), f.location().toString());
            boolean unresolved = f.resolution() == Resolution.UNRESOLVED;
            boolean test = f.context() == CodeContext.TEST;
            found.add(new Item(id, unresolved ? "unresolved" : f.algorithm().displayName(), test));
            String wanted = certainty.get(id);
            if (wanted != null && !test && !wanted.equalsIgnoreCase(f.resolution().name())) {
                wrongCertainty.add(id + ": expected " + wanted + ", got " + f.resolution().name().toLowerCase());
            }
        }
        return new Score(certainty.size(), expected, found, wrongCertainty, result);
    }

    /** Scores compiled classes against the same answer key as source. Compiled code points at source lines too. */
    static Score scoreCompiled(Path folder, List<Path> classes, List<Path> jars) throws IOException {
        long clock = System.nanoTime();
        JavaCollector java = new JavaCollector(jars, message -> { });
        java.scan(folder, "benchmark"); // for the settings files
        List<Finding> findings = new BytecodeCollector(java.rules(), java.settings()).scan(classes, jars).findings().stream()
                .filter(f -> !f.location().path().contains("!/")).toList();
        Set<Item> expected = new TreeSet<>();
        Map<String, String> certainty = new HashMap<>();
        answerKey(folder.resolve("answer-key.yaml"), expected, certainty);
        expected.removeIf(Item::test); // test classes are not part of an application
        Map<String, String> places = markers(folder);
        Set<String> scripts = places.entrySet().stream().filter(e -> !e.getKey().contains(".java:")).map(Map.Entry::getValue).collect(Collectors.toSet());
        expected.removeIf(i -> scripts.contains(i.id()));
        Map<String, String> markers = new HashMap<>();
        places.forEach((place, id) -> markers.put(place.replaceFirst("^.*?(src/)?(main|test)/java/", ""), id));
        Set<Item> found = new TreeSet<>();
        for (Finding f : findings) {
            // Compiled code gives a statement's first line for the constants on its later lines.
            Item item = new Item(marker(markers, f.location()), name(f), false);
            Item later = IntStream.rangeClosed(1, 3).mapToObj(i -> new Item(marker(markers, new Location(f.location().path(),
                    f.location().line() + i, f.location().symbol())), name(f), false)).filter(expected::contains).findFirst().orElse(item);
            found.add(expected.contains(item) ? item : later);
        }
        return new Score(certainty.size(), expected, found, List.of(), timed(findings, clock));
    }

    /** Scores settings and key files against the {@code settings} part of {@code evidence-key.yaml}. */
    static Score scoreSettings(Path folder) throws IOException {
        long clock = System.nanoTime();
        List<Finding> findings = new ConfigCollector().scan(folder).findings();
        Set<Item> expected = new TreeSet<>();
        Map<String, String> places = new HashMap<>();
        for (Map.Entry<String, List<Object>> entry : evidenceKey(folder, "settings").entrySet()) {
            String[] place = entry.getKey().split(" \\| ", 2);
            String at = place[0];
            if (place.length == 2) {
                List<String> lines = Files.readAllLines(folder.resolve(at));
                int line = IntStream.range(0, lines.size()).filter(i -> lines.get(i).contains(place[1])).findFirst()
                        .orElseThrow(() -> new IllegalStateException("The answer key names a line that is not there: " + entry.getKey()));
                at += ":" + (line + 1);
            }
            places.put(at, entry.getKey());
            entry.getValue().forEach(a -> expected.add(new Item(entry.getKey(), a.toString(), false)));
        }
        Set<Item> found = new TreeSet<>();
        for (Finding f : findings) {
            String line = f.location().path() + ":" + f.location().line();
            found.add(new Item(places.getOrDefault(line, places.getOrDefault(f.location().path(), line)), name(f), false));
        }
        return new Score(places.size(), expected, found, List.of(), timed(findings, clock));
    }

    /** Scores findings from a running program against one part of {@code evidence-key.yaml}. */
    static Score scoreObserved(Path folder, String part, List<Finding> findings) throws IOException {
        Map<String, List<Object>> key = evidenceKey(folder, part);
        Map<String, String> markers = new HashMap<>();
        markers(folder).forEach((place, id) -> markers.put(place.replaceFirst("^.*?(src/)?(main|test)/java/", ""), id));
        Set<Item> expected = new TreeSet<>();
        key.forEach((id, names) -> names.forEach(a -> expected.add(new Item(id, a.toString(), false))));
        Set<Item> found = new TreeSet<>();
        for (Finding f : findings) {
            String path = f.location().path();
            String id = key.containsKey(f.api()) ? f.api() : path.contains("://") ? path : marker(markers, f.location());
            String file = path.substring(path.lastIndexOf('/') + 1);
            found.add(new Item(key.containsKey(file) ? file : id, name(f), false));
        }
        return new Score(key.size(), expected, found, List.of(), timed(findings, System.nanoTime()));
    }

    private static ScanResult timed(List<Finding> findings, long clock) {
        return new ScanResult("benchmark", "benchmark", Instant.now(), (System.nanoTime() - clock) / 1_000_000, findings,
                new Coverage(0, List.of(), List.of(), Map.of()));
    }

    private static String name(Finding f) {
        return f.resolution() == Resolution.UNRESOLVED ? "unresolved" : f.algorithm().displayName();
    }

    private static String marker(Map<String, String> markers, Location at) {
        return markers.getOrDefault(at.path() + ":" + at.line(), at.toString());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, List<Object>> evidenceKey(Path folder, String part) throws IOException {
        return ((Map<String, Map<String, List<Object>>>) new Yaml().load(Files.readString(folder.resolve("evidence-key.yaml")))).get(part);
    }

    private static Map<String, String> markers(Path folder) throws IOException {
        Map<String, String> markers = new HashMap<>();
        List<Path> files;
        try (Stream<Path> all = Files.walk(folder)) {
            files = all.filter(p -> p.toString().matches(".*\\.(java|py|[mc]?[jt]sx?)")).toList();
        }
        for (Path file : files) {
            List<String> lines = Files.readAllLines(file);
            for (int i = 0; i < lines.size(); i++) {
                Matcher m = MARKER.matcher(lines.get(i));
                if (m.find()) {
                    markers.put(folder.relativize(file).toString().replace('\\', '/') + ":" + (i + 1), m.group(1));
                }
            }
        }
        return markers;
    }

    @SuppressWarnings("unchecked")
    private static void answerKey(Path file, Set<Item> expected, Map<String, String> certainty) throws IOException {
        Map<String, Map<String, Object>> key = new Yaml().load(Files.readString(file));
        key.forEach((id, entry) -> {
            String wanted = (String) entry.getOrDefault("certainty", "resolved");
            certainty.put(id, wanted);
            ((List<Object>) entry.getOrDefault("algorithms", List.of())).forEach(a -> expected.add(new Item(id, a.toString(), false)));
            ((List<Object>) entry.getOrDefault("test", List.of())).forEach(a -> expected.add(new Item(id, a.toString(), true)));
            if (wanted.equals("unresolved")) {
                expected.add(new Item(id, "unresolved", false));
            }
        });
    }
}
