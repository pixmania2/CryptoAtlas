package io.cryptoatlas.benchmark;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.cryptoatlas.collector.java.JavaCollector;
import io.cryptoatlas.collector.java.LocalLibraries;
import io.cryptoatlas.collector.script.ScriptCollector;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Resolution;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Scores several tools on the same source files with the same rules. A tool gets a hit when it names the right
 * {@link Family} of algorithm in the right file within three lines. A tool may also point at the line that chooses the
 * algorithm instead of the call that uses it, so a finding elsewhere in the same file counts when no other use explains
 * it, and one in another file is not a mistake when the algorithm is used somewhere. Only source files count, not settings.
 *
 * <p>Usage: {@code Comparison KEY FOLDER NAME=FORMAT:FILE... [--list]}, see docs/comparison.md.
 */
public final class Comparison {

    private static final int NEAR = 3;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<String, String> LANGUAGES = Map.of("java", "Java", "py", "Python", "js", "JavaScript", "mjs", "JavaScript",
            "cjs", "JavaScript", "jsx", "JavaScript", "ts", "JavaScript", "tsx", "JavaScript", "mts", "JavaScript", "cts", "JavaScript");

    /** One algorithm at one line. Line 0 stands for the whole file. Without a family, only the place is known. */
    record Use(String file, int line, Family family) {

        boolean near(Use other) {
            return file.equals(other.file) && (line == 0 || other.line == 0 || Math.abs(line - other.line) <= NEAR);
        }

        String language() {
            return LANGUAGES.get(file.substring(file.lastIndexOf('.') + 1).toLowerCase());
        }

        @Override
        public String toString() {
            return file + ":" + line + " " + (family == null ? "(no name)" : family.name());
        }
    }

    /**
     * What a key says. In {@code open} places the key gives no single answer, so nothing reported there is wrong.
     * {@code publicKeyOnly} keys say nothing about ciphers and hashes.
     */
    record Key(Set<Use> expected, Set<Use> open, Set<String> files, boolean publicKeyOnly) {
    }

    record Score(int expected, int places, int named, int judged, int right, List<Use> missed, List<Use> wrong) {
    }

    public static void main(String[] args) throws IOException {
        Path folder = Path.of(args[1]);
        Map<String, Set<Use>> tools = new LinkedHashMap<>();
        tools.put("Crypto Atlas", ours(folder));
        for (int i = 2; i < args.length; i++) {
            if (!args[i].equals("--list")) {
                String[] parts = args[i].split("[=:]", 3);
                tools.put(parts[0], read(parts[1], Path.of(parts[2]), folder));
            }
        }
        boolean list = List.of(args).contains("--list");
        if (args[0].equals("none")) {
            overlap(tools, list);
            return;
        }
        Key key = key(args[0], folder);
        System.out.println(folder);
        for (String language : new String[]{"Java", "Python", "JavaScript", "all"}) {
            Predicate<Use> in = u -> language.equals("all") || language.equals(u.language());
            if (key.expected().stream().noneMatch(in)) {
                continue;
            }
            tools.forEach((name, uses) -> {
                print(language, name, "", score(key, uses, in));
                Score publicKey = score(key, uses, in.and(u -> u.family() != null && u.family().publicKey()));
                if (!key.publicKeyOnly() && publicKey.expected() > 0) {
                    print(language, name, "public-key only", publicKey);
                }
                if (list && language.equals("all")) {
                    Score score = score(key, uses, in);
                    score.missed().forEach(u -> System.out.println("      missed " + u));
                    score.wrong().forEach(u -> System.out.println("      wrong  " + u));
                }
            });
        }
    }

    private static void print(String language, String tool, String part, Score s) {
        System.out.printf("  %-10s %-20s %-16s place %3d of %3d  named %3d of %3d = %5.1f%%   correct %3d of %3d = %5.1f%%%n", language, tool, part,
                s.places(), s.expected(), s.named(), s.expected(), 100.0 * s.named() / s.expected(), s.right(), s.judged(),
                s.judged() == 0 ? 0 : 100.0 * s.right() / s.judged());
    }

    static Score score(Key key, Set<Use> reported, Predicate<Use> in) {
        List<Use> expected = key.expected().stream().filter(in).toList();
        List<Use> missed = new ArrayList<>();
        int places = 0;
        for (Use e : expected) {
            List<Use> near = reported.stream().filter(e::near).toList();
            places += near.isEmpty() ? 0 : 1;
            Predicate<Use> same = r -> r.family() != null && e.family().sameAs(r.family());
            if (near.stream().noneMatch(same) && reported.stream().noneMatch(same.and(r -> r.file().equals(e.file()))
                    .and(r -> key.expected().stream().noneMatch(o -> o.near(r) && o.family().sameAs(r.family()))))) {
                missed.add(e);
            }
        }
        int right = 0;
        List<Use> wrong = new ArrayList<>();
        for (Use r : reported) {
            if (!in.test(r) || !key.files().contains(r.file()) || r.family() == null
                    || key.publicKeyOnly() && !r.family().publicKey()) {
                continue;
            }
            List<Use> near = key.expected().stream().filter(r::near).toList();
            List<Use> alike = key.expected().stream().filter(e -> e.family().sameAs(r.family())).toList();
            if (alike.stream().anyMatch(e -> e.file().equals(r.file()))) {
                right++;
            } else if (alike.isEmpty() && key.open().stream().noneMatch(r::near) && near.stream().noneMatch(e -> e.family().contains(r.family()))) {
                wrong.add(r);
            }
        }
        return new Score(expected.size(), places, expected.size() - missed.size(), right + wrong.size(), right, missed, wrong);
    }

    /** Without a key: how many uses each tool has, and which of them the other tools do not have. */
    private static void overlap(Map<String, Set<Use>> tools, boolean list) {
        tools.forEach((name, uses) -> tools.forEach((other, theirs) -> {
            if (!name.equals(other)) {
                List<Use> named = uses.stream().filter(u -> u.family() != null).toList();
                List<Use> alone = named.stream().filter(u -> theirs.stream().noneMatch(t -> t.near(u) && t.family() != null
                        && (t.family().sameAs(u.family()) || t.family().contains(u.family())))).toList();
                System.out.printf("  %-20s %4d uses, %4d of them not reported by %s%n", name, named.size(), alone.size(), other);
                if (list) {
                    alone.forEach(u -> System.out.println("ONLY\t" + name + "\t" + other + "\t" + u));
                }
            }
        }));
    }

    private static Set<Use> ours(Path folder) throws IOException {
        List<Path> jars = LocalLibraries.find(folder, Path.of(System.getProperty("user.home"), ".m2", "repository"));
        List<Finding> all = new ArrayList<>(new JavaCollector(jars, message -> { }).scan(folder, "comparison").findings());
        all.addAll(new ScriptCollector(message -> { }).scan(folder).findings());
        return all.stream().map(f -> new Use(f.location().path(), f.location().line(),
                f.resolution() == Resolution.UNRESOLVED ? null : Family.of(f.algorithm().displayName()))).collect(uses());
    }

    /** Reads the report of another tool. Keys, salts, passwords and random numbers are left out for every tool. */
    private static Set<Use> read(String format, Path report, Path folder) throws IOException {
        JsonNode root = JSON.readTree(Files.readString(report));
        List<Use> uses = new ArrayList<>();
        if (format.equals("cyclonedx")) {
            for (JsonNode component : root.path("components")) {
                String type = component.path("cryptoProperties").path("assetType").asText();
                if (type.equals("algorithm") || type.equals("protocol")) {
                    for (JsonNode at : component.path("evidence").path("occurrences")) {
                        uses.add(new Use(path(at.path("location").asText(), folder), at.path("line").asInt(), family(component.path("name").asText())));
                    }
                }
            }
        } else {
            for (JsonNode finding : root.path("findings")) {
                JsonNode name = format.equals("oqs") ? finding.path("algorithm").path("name") : finding.path("algorithm");
                String category = finding.path("category").asText();
                JsonNode at = finding.path("location");
                uses.add(new Use(path(at.path("file").asText(), folder), at.path("line").asInt(),
                        category.equals("tls") ? Family.of("TLS") : name.isTextual() ? family(name.asText()) : null));
            }
        }
        return uses.stream().filter(u -> u.family() == null || !u.family().name().matches("PRNG|DRBG|NATIVEPRNG|SECURERANDOM")).collect(uses());
    }

    private static java.util.stream.Collector<Use, ?, Set<Use>> uses() {
        return Collectors.filtering(u -> u.language() != null, Collectors.toCollection(LinkedHashSet::new));
    }

    private static Family family(String name) {
        return name.isBlank() ? null : Family.of(name);
    }

    private static String path(String path, Path folder) {
        Path p = Path.of(path);
        return (p.isAbsolute() ? folder.toAbsolutePath().relativize(p) : p).normalize().toString().replace('\\', '/');
    }

    static Key key(String format, Path folder) throws IOException {
        return switch (format) {
            case "atlas" -> atlas(folder);
            case "sonar" -> sonar(folder);
            case "oqs" -> openQuantumSecure(folder);
            default -> {
                if (format.startsWith("qscan:")) {
                    yield quantakrypto(Path.of(format.substring(6)), folder);
                }
                throw new IllegalArgumentException("Unknown key: " + format);
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static Key atlas(Path folder) throws IOException {
        Map<String, Map<String, Object>> answers = new Yaml().load(Files.readString(folder.resolve("answer-key.yaml")));
        Set<Use> expected = new LinkedHashSet<>();
        Set<Use> open = new LinkedHashSet<>();
        Benchmark.markers(folder).forEach((place, id) -> {
            String file = place.substring(0, place.lastIndexOf(':'));
            int line = Integer.parseInt(place.substring(place.lastIndexOf(':') + 1));
            Map<String, Object> answer = answers.get(id);
            if (answer == null) { // a mark that only the evidence key uses
                return;
            }
            List<Object> names = new ArrayList<>((List<Object>) answer.getOrDefault("algorithms", List.of()));
            names.addAll((List<Object>) answer.getOrDefault("test", List.of()));
            names.forEach(n -> expected.add(new Use(file, line, Family.of(n.toString()))));
            if (!"resolved".equals(answer.getOrDefault("certainty", "resolved"))) {
                open.add(new Use(file, line, null));
            }
        });
        return new Key(expected, open, files(folder).keySet(), false);
    }

    /** The test files of sonar-cryptography: {@code // Noncompliant@+1 {{(Mac) HMAC-SHA-256}}}. */
    private static Key sonar(Path folder) throws IOException {
        Pattern marker = Pattern.compile("Noncompliant(?:@([+-]\\d+))?(.*)");
        Pattern named = Pattern.compile("\\{\\{\\((\\w+)\\) ([^}]+)}}");
        return annotated(folder, (file, number, line, expected, open) -> {
            Matcher m = marker.matcher(line);
            if (!m.find()) {
                return;
            }
            int at = number + (m.group(1) == null ? 0 : Integer.parseInt(m.group(1)));
            Matcher n = named.matcher(m.group(2));
            boolean any = false;
            while (n.find()) {
                any = true;
                if (!n.group(1).matches("PseudorandomNumberGenerator|Unknown|Protocol|MaskGenerationFunction")) {
                    expected.add(new Use(file, at, Family.of(n.group(2))));
                }
            }
            if (!any) {
                open.add(new Use(file, at, null));
            }
        });
    }

    /** The test files of open-quantum-secure: {@code // want: rule => AES ks=256}. */
    private static Key openQuantumSecure(Path folder) throws IOException {
        Pattern marker = Pattern.compile("want: \\S+ => (.+?)(?: ks=\\d+)?\\s*$");
        return annotated(folder, (file, number, line, expected, open) -> {
            Matcher m = marker.matcher(line);
            if (m.find()) {
                if (m.group(1).equals("-")) {
                    open.add(new Use(file, number, null));
                } else {
                    expected.add(new Use(file, number, Family.of(m.group(1))));
                }
            }
        });
    }

    private interface Reader {
        void read(String file, int number, String line, Set<Use> expected, Set<Use> open);
    }

    /** Only files with at least one expected use count, because a test file may leave other uses unmentioned. */
    private static Key annotated(Path folder, Reader reader) throws IOException {
        Set<Use> expected = new LinkedHashSet<>();
        Set<Use> open = new LinkedHashSet<>();
        for (Map.Entry<String, List<String>> file : files(folder).entrySet()) {
            for (int i = 0; i < file.getValue().size(); i++) {
                reader.read(file.getKey(), i + 1, file.getValue().get(i), expected, open);
            }
        }
        return new Key(expected, open, expected.stream().map(Use::file).collect(Collectors.toSet()), false);
    }

    /** The two label files of quantakrypto. They name the families per file, without lines. */
    private static Key quantakrypto(Path labels, Path folder) throws IOException {
        Set<Use> expected = new LinkedHashSet<>();
        Set<Use> open = new LinkedHashSet<>();
        Set<String> files = new LinkedHashSet<>();
        JSON.readTree(Files.readString(labels)).properties().forEach(entry -> {
            String file = entry.getKey().replaceFirst("^recall/", "");
            if (file.startsWith("$") || new Use(file, 0, null).language() == null || !Files.exists(folder.resolve(file))) {
                return;
            }
            files.add(file);
            for (JsonNode e : entry.getValue().path("expected")) {
                String name = e.path("family").asText(e.path("algorithm").asText());
                if (name.isEmpty() || name.equals("null") || name.equals("DEP")) {
                    open.add(new Use(file, 0, null));
                } else {
                    expected.add(new Use(file, 0, Family.of(name)));
                }
            }
        });
        return new Key(expected, open, files, true);
    }

    private static Map<String, List<String>> files(Path folder) throws IOException {
        List<Path> paths;
        try (Stream<Path> all = Files.walk(folder)) {
            paths = all.filter(Files::isRegularFile).toList();
        }
        Map<String, List<String>> files = new TreeMap<>();
        for (Path p : paths) {
            String name = folder.relativize(p).toString().replace('\\', '/');
            if (new Use(name, 0, null).language() != null) {
                files.put(name, new String(Files.readAllBytes(p), StandardCharsets.UTF_8).lines().toList());
            }
        }
        return files;
    }

    private Comparison() {
    }
}
