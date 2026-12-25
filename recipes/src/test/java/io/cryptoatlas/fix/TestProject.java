package io.cryptoatlas.fix;

import io.cryptoatlas.collector.ProjectScan;
import io.cryptoatlas.collector.git.Git;
import io.cryptoatlas.core.model.Finding;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** A small project in a temporary folder. */
final class TestProject {

    final Path folder;

    TestProject(Path folder) {
        this.folder = folder;
    }

    /** A copy of the lab without anything that a build made. */
    static TestProject lab(Path folder) throws IOException {
        Path lab = Path.of("../lab").toRealPath();
        try (Stream<Path> files = Files.walk(lab)) {
            for (Path f : files.filter(f -> !lab.relativize(f).toString().contains("target")).toList()) {
                Path to = folder.resolve(lab.relativize(f).toString());
                if (Files.isDirectory(f)) {
                    Files.createDirectories(to);
                } else {
                    Files.copy(f, to);
                }
            }
        }
        return new TestProject(folder);
    }

    TestProject with(String path, String text) throws IOException {
        Path file = folder.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
        return this;
    }

    TestProject java(String name, String body) throws IOException {
        return with("src/main/java/p/" + name + ".java", "package p;\n\n" + body);
    }

    static FixOptions options(Path home) {
        FixOptions o = FixOptions.fromEnvironment(home);
        return new FixOptions(o.home(), home.resolve("no-repository"), o.image(), o.docker(), o.memoryMegabytes(), Duration.ofMinutes(10));
    }

    List<Finding> scan() throws IOException {
        return new ProjectScan(new ProjectScan.Options(List.of(), folder.resolve("no-repository"), false, List.of(), false), t -> { }).run(folder, "test").findings();
    }

    /** The one finding with this algorithm in a file whose path ends like this. */
    Finding finding(String algorithm, String path) throws IOException {
        return scan().stream().filter(f -> f.algorithm().displayName().equals(algorithm) && f.location().path().endsWith(path)).findFirst()
                .orElseThrow(() -> new AssertionError("no " + algorithm + " in " + path));
    }

    FixReport preview(String algorithm, String path) throws IOException, InterruptedException {
        Path home = Files.createTempDirectory("fix-home");
        try {
            return new FixLab(options(home), t -> { }).preview(folder, finding(algorithm, path).id());
        } finally {
            Git.delete(home);
        }
    }

    /** The lines that a fix adds, without their indentation. */
    static List<String> added(FixReport report) {
        return changed(report, '+');
    }

    static List<String> removed(FixReport report) {
        return changed(report, '-');
    }

    private static List<String> changed(FixReport report, char sign) {
        return report.diff().lines().filter(l -> !l.isEmpty() && l.charAt(0) == sign && !l.startsWith("+++") && !l.startsWith("---"))
                .map(l -> l.substring(1).strip()).toList();
    }

    static Map<String, String> files(FixReport report) {
        return report.files();
    }
}
