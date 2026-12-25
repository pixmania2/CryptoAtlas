package io.cryptoatlas.fix;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.cryptoatlas.fix.Change.CryptoCheck;
import io.cryptoatlas.fix.Change.Where;
import io.cryptoatlas.fix.FixReport.Check;
import io.cryptoatlas.fix.FixReport.Outcome;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Builds and tests one copied project in containers, and runs the checks of a change next to it. */
final class ProjectBuild {

    private static final Pattern JAVA_VERSION = Pattern.compile(
            "<(?:maven\\.compiler\\.(?:release|source|target)|java\\.version|jdk\\.version|javaVersion|release|source|target)>\\s*(?:1\\.)?(\\d+)\\s*<");
    private static final String NEW_JAVA_IMAGE = "eclipse-temurin:27-jdk";

    record After(TestRun tests, List<Check> checks) {
    }

    private final Docker docker;
    private final FixOptions options;
    private final Repository.Copy copy;
    private final Path work;
    private final boolean maven;
    private final String image;
    private final String volume;
    private final Set<String> images = new LinkedHashSet<>();
    private int runs;
    /** The one module that is built, together with those it needs; empty for the whole project. */
    private String part = "";

    /** @param folder the person's own folder, which names the storage for libraries */
    ProjectBuild(Docker docker, FixOptions options, Repository.Copy copy, Path folder, Path work) throws IOException {
        this.docker = docker;
        this.options = options;
        this.copy = copy;
        this.work = work;
        this.maven = Files.exists(copy.project().resolve("pom.xml"));
        this.image = options.image() != null ? options.image() : "maven:3.9-eclipse-temurin-" + javaVersion(copy.project());
        this.volume = "crypto-atlas-libraries-" + hash(folder.toString()).substring(0, 12);
    }

    boolean isMaven() {
        return maven;
    }

    List<String> images() {
        return List.copyOf(images);
    }

    /** The image has to be as new as the newest version that any module asks for. */
    static int javaVersion(Path project) throws IOException {
        int wanted = 0;
        try (Stream<Path> poms = Files.find(project, 6, (p, a) -> a.isRegularFile() && p.endsWith("pom.xml"))) {
            for (Path pom : poms.toList()) {
                Matcher m = JAVA_VERSION.matcher(new String(Files.readAllBytes(pom), StandardCharsets.UTF_8));
                while (m.find()) {
                    wanted = Math.max(wanted, Integer.parseInt(m.group(1)));
                }
            }
        }
        return wanted == 0 || wanted > 21 ? 25 : wanted > 17 ? 21 : 17;
    }

    String part() {
        return part;
    }

    /**
     * The build and tests of the untouched copy. When the whole project does not build, such as when it makes installers
     * for other systems, only the changed module and those it needs are built.
     *
     * @param module folder of the changed module, or null
     */
    TestRun before(String module) throws IOException, InterruptedException {
        need(image);
        if (!docker.hasVolume(volume)) {
            // A kept result says that its libraries were downloaded, which is no longer true for new storage.
            Files.deleteIfExists(kept(""));
            if (module != null) {
                Files.deleteIfExists(kept(module));
            }
        }
        docker.prepare(volume, image);
        boolean parts = module != null && !module.isEmpty();
        if (parts && !Files.exists(kept("")) && Files.exists(kept(module))) {
            part = module; // the whole project did not build last time either
            return build();
        }
        TestRun whole = build();
        if (whole.built() || !parts) {
            return whole;
        }
        part = module;
        TestRun some = build();
        if (some.built()) {
            return some;
        }
        part = "";
        return whole;
    }

    private Path kept(String built) {
        return options.home().resolve("before").resolve(hash(String.join("|", copy.tree(), copy.prefix(), image, volume, built)) + ".json");
    }

    /** The same commit always gives the same result, so it is kept. */
    private TestRun build() throws IOException, InterruptedException {
        Path kept = kept(part);
        ObjectMapper json = new ObjectMapper();
        if (Files.exists(kept)) {
            try {
                return json.readValue(kept.toFile(), TestRun.class);
            } catch (JsonProcessingException e) {
                Files.delete(kept);
            }
        }
        Docker.Run fetch = run(image, List.of(), "fetch", true);
        if (!fetch.result().ok()) {
            return TestRun.read(fetch.result(), fetch.output().resolve("tests"));
        }
        Docker.Run test = run(image, List.of(), "test", false);
        TestRun result = TestRun.read(test.result(), test.output().resolve("tests"));
        if (result.built()) {
            Files.createDirectories(kept.getParent());
            json.writeValue(kept.toFile(), result);
        }
        return result;
    }

    /** The build, tests and checks of the changed copy. The checks for other images run in containers of their own. */
    After after(List<CryptoCheck> checks) throws IOException, InterruptedException {
        List<CryptoCheck> here = checks.stream().filter(c -> maven && c.where() == Where.PROJECT).toList();
        List<Check> results = new ArrayList<>();
        TestRun tests = null;
        if (maven) {
            Docker.Run test = run(image, here, "test", false);
            tests = TestRun.read(test.result(), test.output().resolve("tests"));
            if (!tests.built()) {
                return new After(tests, List.of());
            }
            results.addAll(read(here, test.output()));
        }
        for (Where where : Where.values()) {
            List<CryptoCheck> elsewhere = checks.stream().filter(c -> c.where() == where && !here.contains(c)).toList();
            if (!elsewhere.isEmpty()) {
                String other = switch (where) {
                    case PROJECT -> image;
                    case NEW_JAVA -> NEW_JAVA_IMAGE;
                    case SERVERS -> Docker.SERVERS_IMAGE;
                };
                need(other);
                results.addAll(read(elsewhere, run(other, elsewhere, "none", false).output()));
            }
        }
        return new After(tests, results);
    }

    private void need(String name) throws IOException, InterruptedException {
        docker.need(name);
        images.add(name);
    }

    private Docker.Run run(String name, List<CryptoCheck> checks, String build, boolean network) throws IOException, InterruptedException {
        Path scripts = Files.createDirectories(work.resolve("scripts-" + ++runs));
        write(scripts, "run.sh", Resources.text("checks/run.sh"));
        write(scripts, "project", "/tmp/work/" + copy.prefix());
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < checks.size(); i++) {
            CryptoCheck c = checks.get(i);
            write(scripts, c.program(), Resources.text("checks/" + c.program()));
            write(scripts, "arguments-" + i, String.join("", c.arguments().stream().map(a -> a + "\n").toList()));
            Path files = Files.createDirectories(scripts.resolve("files-" + i));
            for (Map.Entry<String, String> f : c.files().entrySet()) {
                write(files, f.getKey(), f.getValue());
            }
            list.append(i).append('|').append(c.program()).append('|').append(c.module() == null ? "-" : c.module()).append('\n');
        }
        write(scripts, "checks.list", list.toString());
        boolean none = build.equals("none");
        return docker.run(name, none ? null : copy.root(), scripts, none ? null : volume, network, work.resolve("out-" + runs), "/atlas/run.sh", build, copy.prefix(), part);
    }

    private static void write(Path folder, String name, String text) throws IOException {
        Files.writeString(folder.resolve(name), text);
    }

    private static List<Check> read(List<CryptoCheck> checks, Path output) throws IOException {
        List<Check> all = new ArrayList<>();
        for (int i = 0; i < checks.size(); i++) {
            Path file = output.resolve("check-" + i + ".txt");
            String text = Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ? new String(Files.readAllBytes(file), StandardCharsets.UTF_8) : "";
            int before = all.size();
            text.lines().filter(l -> l.startsWith("ATLAS|")).map(l -> l.split("\\|", 4)).filter(p -> p.length == 4)
                    .forEach(p -> all.add(new Check(p[2], Outcome.valueOf(p[1]), p[3])));
            List<String> rest = text.lines().filter(l -> !l.startsWith("ATLAS|") && !l.isBlank() && !l.startsWith("Picked up")).toList();
            boolean crashed = rest.stream().anyMatch(l -> l.startsWith("Exception in thread") || l.contains("error:"));
            if (all.size() == before || crashed) {
                all.add(new Check("Every check could run", Outcome.NOT_SHOWN, checks.get(i).program() + " stopped early: "
                        + (rest.isEmpty() ? "it printed nothing" : rest.getFirst())));
            }
        }
        return all;
    }

    private static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java platform must provide SHA-256", e);
        }
    }
}
