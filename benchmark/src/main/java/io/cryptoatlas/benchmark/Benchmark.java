package io.cryptoatlas.benchmark;

import io.cryptoatlas.collector.java.JavaCollector;
import io.cryptoatlas.collector.java.LocalLibraries;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Resolution;
import io.cryptoatlas.core.model.ScanResult;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Scores the scanner against an answer key. Each expected item is one algorithm at one marked line, so a call that
 * three algorithms can reach counts three times, and finding only one of them is two misses.
 *
 * <p>Usage: {@code Benchmark FOLDER [--without-libraries] [--fail-below PERCENT]}. The folder holds
 * {@code answer-key.yaml}.
 */
public final class Benchmark {

    private static final Pattern MARKER = Pattern.compile("// (AK\\d+)");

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
        Score score = score(folder, jars);

        System.out.printf("%s, library types %s%n", folder.getFileName(), libraries ? "available (" + jars.size() + " jars)" : "missing");
        System.out.printf("  expected %d items at %d places, reported %d%n", score.expected().size(), score.places(), score.found().size());
        System.out.printf("  caught   %.1f%% (%d of %d)%n", score.caught(), score.hits(), score.expected().size());
        System.out.printf("  correct  %.1f%% (%d of %d)%n", score.correct(), score.hits(), score.found().size());
        System.out.printf("  time     %.1f s%n", score.result().durationMillis() / 1000.0);
        score.missed().forEach(i -> System.out.println("  missed   " + i));
        score.extra().forEach(i -> System.out.println("  extra    " + i));
        score.wrongCertainty().forEach(i -> System.out.println("  certainty " + i));
        score.result().coverage().failedFiles().forEach(f -> System.out.println("  unreadable " + f));
        if (score.caught() < limit || score.correct() < limit) {
            System.err.println("Below the required " + limit + "%");
            System.exit(1);
        }
    }

    static Score score(Path folder, List<Path> jars) throws IOException {
        ScanResult result = new JavaCollector(jars, message -> { }).scan(folder, "benchmark");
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

    private static Map<String, String> markers(Path folder) throws IOException {
        Map<String, String> markers = new HashMap<>();
        List<Path> files;
        try (Stream<Path> all = Files.walk(folder)) {
            files = all.filter(p -> p.toString().endsWith(".java")).toList();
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
