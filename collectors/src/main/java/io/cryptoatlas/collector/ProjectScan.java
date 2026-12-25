package io.cryptoatlas.collector;

import io.cryptoatlas.collector.bytecode.BytecodeCollector;
import io.cryptoatlas.collector.config.ConfigCollector;
import io.cryptoatlas.collector.java.JavaCollector;
import io.cryptoatlas.collector.java.LocalLibraries;
import io.cryptoatlas.collector.network.NetworkProbe;
import io.cryptoatlas.collector.runtime.RecordingReader;
import io.cryptoatlas.collector.script.ScriptCollector;
import io.cryptoatlas.core.join.EvidenceJoiner;
import io.cryptoatlas.core.model.Component;
import io.cryptoatlas.core.model.Coverage;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.LibraryUse;
import io.cryptoatlas.core.model.ScanResult;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.zip.ZipFile;

/** Runs every collector that has something to look at, and joins what they find. */
public final class ProjectScan {

    /**
     * @param libraries  extra library jars
     * @param bytecode   whether to read compiled classes and jars
     * @param recordings Flight Recorder files, besides those in the folder
     * @param probe      whether to contact the endpoints listed in {@code atlas.yaml}
     */
    public record Options(List<Path> libraries, Path mavenRepository, boolean bytecode, List<Path> recordings, boolean probe) {
    }

    private record Found(List<Path> classFolders, List<Path> applicationJars, List<Path> recordings) {
    }

    private final Options options;
    private final Consumer<String> progress;

    public ProjectScan(Options options, Consumer<String> progress) {
        this.options = options;
        this.progress = progress;
    }

    public ScanResult run(Path folder, String toolVersion) throws IOException {
        long clock = System.nanoTime();
        Path root = folder.toAbsolutePath().normalize();
        Estate estate = Estate.read(root);
        List<String> notes = new ArrayList<>();
        List<Path> libraries = new ArrayList<>(options.libraries());
        libraries.addAll(LocalLibraries.find(root, options.mavenRepository()));

        JavaCollector java = new JavaCollector(libraries, progress);
        ScanResult source = java.scan(root, toolVersion);
        ScriptCollector.Result scripts = new ScriptCollector(progress).scan(root);
        notes.addAll(scripts.notes());
        EvidenceJoiner joiner = new EvidenceJoiner(java.sourcePaths()).source(source.findings()).source(scripts.findings());

        Found found = look(root, estate);
        Map<String, String> sources = new HashMap<>();
        List<LibraryUse> used = List.of();
        int classes = 0;
        boolean anySource = !java.sourcePaths().isEmpty();
        if (options.bytecode() && !(found.classFolders.isEmpty() && found.applicationJars.isEmpty())) {
            progress.accept("Reading compiled code");
            // A Spring Boot jar holds the application exactly as it runs, with its libraries, so prefer it.
            List<Path> application = new ArrayList<>(found.applicationJars);
            application.addAll(found.classFolders);
            List<Path> needed = found.applicationJars.isEmpty()
                    ? LocalLibraries.withTransitive(libraries, options.mavenRepository()) : List.of();
            BytecodeCollector.Result compiled = new BytecodeCollector(java.rules(), java.settings()).scan(application, needed);
            joiner.bytecode(compiled.findings());
            sources = compiled.sources();
            used = compiled.libraries();
            classes = compiled.classes();
            notes.addAll(compiled.notes());
        } else if (options.bytecode() && anySource) {
            notes.add("No compiled classes were found, so libraries and reachability were not checked. Build the project first to include them");
        }

        List<Path> recordings = new ArrayList<>(options.recordings());
        recordings.addAll(found.recordings);
        for (Estate.Part service : estate.services()) {
            service.recordings().stream().map(root::resolve).filter(r -> !recordings.contains(r)).forEach(recordings::add);
        }
        if (!recordings.isEmpty()) {
            progress.accept("Reading " + recordings.size() + (recordings.size() == 1 ? " recording" : " recordings"));
            RecordingReader.Result observed = new RecordingReader(sources::get).read(recordings);
            joiner.runtime(observed.findings(), observed.services());
            notes.addAll(observed.notes());
        } else if (anySource) {
            notes.add("No recording of the running program was given, so algorithms chosen at run time were not checked");
        }

        ConfigCollector.Result config = new ConfigCollector().scan(root);
        joiner.config(config.findings());
        notes.addAll(config.notes());

        List<String> endpoints = estate.services().stream().flatMap(s -> s.endpoints().stream()).distinct().toList();
        if (options.probe()) {
            for (String endpoint : endpoints) {
                progress.accept("Asking " + endpoint);
                NetworkProbe.Result served = NetworkProbe.probe(endpoint);
                joiner.network(served.findings());
                notes.addAll(served.notes());
            }
            if (endpoints.isEmpty()) {
                notes.add("No endpoint was contacted, because " + Estate.FILE + " lists none");
            }
        } else if (!endpoints.isEmpty()) {
            notes.add(endpoints.size() + " endpoints in " + Estate.FILE + " were not contacted, because --probe was not given");
        }
        List<Component> components = Components.find(root, estate);
        joiner.compare(components.stream().filter(c -> c.kind() == Component.Kind.SERVICE).toList());

        EvidenceJoiner.Joined joined = joiner.result();
        List<Finding> findings = joined.findings();
        return new ScanResult(source.target(), toolVersion, source.startedAt(), (System.nanoTime() - clock) / 1_000_000,
                findings, with(source.coverage(), scripts).with(classes, used, notes), joined.conflicts(), components);
    }

    private static Coverage with(Coverage java, ScriptCollector.Result scripts) {
        List<String> failed = new ArrayList<>(java.failedFiles());
        failed.addAll(scripts.failed());
        List<String> reduced = new ArrayList<>(java.reducedConfidence());
        reduced.addAll(scripts.broken());
        Map<String, Integer> left = new TreeMap<>(java.notScanned());
        left.putAll(scripts.notScanned());
        return new Coverage(java.filesScanned() + scripts.files().size(), failed, reduced, left);
    }

    private static Found look(Path root, Estate estate) throws IOException {
        Found found = new Found(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (estate.excludes(root.relativize(dir))) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                String path = "/" + root.relativize(dir).toString().replace('\\', '/');
                if (path.endsWith("/target/classes") || path.matches(".*/build/classes/\\w+/main")) {
                    found.classFolders.add(dir);
                    return FileVisitResult.SKIP_SUBTREE;
                }
                String name = dir.getFileName() == null ? "" : dir.getFileName().toString();
                return !dir.equals(root) && Set.of(".git", "node_modules", "test-classes", ".gradle", "atlas-out").contains(name)
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (estate.excludes(root.relativize(file))) {
                    return FileVisitResult.CONTINUE;
                }
                String name = file.getFileName().toString();
                if (name.endsWith(".jfr")) {
                    found.recordings.add(file);
                } else if ((name.endsWith(".jar") || name.endsWith(".war")) && isApplication(file)) {
                    found.applicationJars.add(file);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                return FileVisitResult.CONTINUE;
            }
        });
        found.recordings.sort(null);
        return found;
    }

    private static boolean isApplication(Path jar) {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            return zip.getEntry("BOOT-INF/classes/") != null || zip.getEntry("WEB-INF/classes/") != null;
        } catch (IOException e) {
            return false;
        }
    }
}
