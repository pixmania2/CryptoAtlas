package io.cryptoatlas.collector.java;

import io.cryptoatlas.collector.Estate;
import io.cryptoatlas.collector.code.CodeUnit;
import io.cryptoatlas.collector.code.Config;
import io.cryptoatlas.collector.code.CryptoFinder;
import io.cryptoatlas.collector.code.CryptoRules;
import io.cryptoatlas.collector.code.Project;
import io.cryptoatlas.core.model.Coverage;
import io.cryptoatlas.core.model.ScanResult;
import org.openrewrite.ExecutionContext;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.SourceFile;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.tree.J;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Finds cryptography in a folder of Java source. It only reads files: it never runs the project's build, so it is
 * safe on code you do not trust.
 */
public final class JavaCollector {

    private static final Set<String> SKIPPED_FOLDERS = Set.of(
            ".git", ".gradle", ".idea", ".mvn", "node_modules", "target", "build", "out", "dist", "bin");
    /** File types that can hold cryptography and that no collector reads yet. */
    private static final Set<String> OTHER_SOURCES = Set.of(
            "kt", "kts", "scala", "groovy", "js", "jsx", "ts", "tsx", "py", "go", "rs", "c", "cc", "cpp", "h", "cs", "rb",
            "php", "tf");
    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);

    private final List<Path> classpath;
    private final Consumer<String> progress;
    private final CryptoRules rules;
    private Config config = new Config();
    private List<String> sourcePaths = List.of();

    /** @param classpath library jars; without them the scan still works but relies on imports for type names */
    public JavaCollector(List<Path> classpath, Consumer<String> progress) {
        this.classpath = List.copyOf(classpath);
        this.progress = progress;
        try (InputStream in = JavaCollector.class.getResourceAsStream("java-rules.yaml")) {
            this.rules = new CryptoRules(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Settings files read by the last scan. */
    public Config settings() {
        return config;
    }

    /** Java files found by the last scan, relative to its folder. */
    public List<String> sourcePaths() {
        return sourcePaths;
    }

    public CryptoRules rules() {
        return rules;
    }

    public ScanResult scan(Path folder, String toolVersion) throws IOException {
        Instant started = Instant.now();
        long clock = System.nanoTime();
        Path root = folder.toAbsolutePath().normalize();
        List<Path> javaFiles = new ArrayList<>();
        Map<String, Integer> notScanned = new TreeMap<>();
        SettingsReader settings = new SettingsReader();
        walk(root, javaFiles, notScanned, settings);
        config = settings.config();
        sourcePaths = javaFiles.stream().map(f -> slashes(root.relativize(f))).toList();

        List<CodeUnit> units = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        List<String> reduced = new ArrayList<>();
        int done = 0;
        for (List<Path> batch : withoutDuplicateClasses(javaFiles)) {
            for (SourceFile source : (Iterable<SourceFile>) parse(batch, root)::iterator) {
                String path = slashes(source.getSourcePath());
                if (source instanceof J.CompilationUnit cu) {
                    try {
                        JavaLowering lowering = new JavaLowering(path, isTest(path), LineIndex.of(cu), rules.types());
                        units.addAll(lowering.lower(cu));
                        if (lowering.missingTypes()) {
                            reduced.add(path);
                        }
                    } catch (RuntimeException e) {
                        failed.add(path);
                    }
                } else {
                    failed.add(path);
                }
                if (++done % 500 == 0) {
                    progress.accept("Read " + done + " of " + javaFiles.size() + " files");
                }
            }
        }
        progress.accept("Read " + done + " files, tracing values");
        CryptoFinder finder = new CryptoFinder(new Project(units, settings.config()), rules);
        Coverage coverage = new Coverage(javaFiles.size() - failed.size(), failed, reduced, notScanned);
        return new ScanResult(root.getFileName() == null ? root.toString() : root.getFileName().toString(), toolVersion, started,
                (System.nanoTime() - clock) / 1_000_000, finder.find(), coverage);
    }

    private Stream<SourceFile> parse(List<Path> files, Path root) {
        ExecutionContext context = new InMemoryExecutionContext(error -> { });
        // The parser refuses a file it cannot reprint exactly, which a tab inside a comment is enough to cause.
        // That matters when rewriting code, not when reading it.
        context.putMessage(ExecutionContext.REQUIRE_PRINT_EQUALS_INPUT, false);
        return JavaParser.fromJavaVersion().classpath(classpath).logCompilationWarningsAndErrors(false).build()
                .parse(files, root, context);
    }

    private void walk(Path root, List<Path> javaFiles, Map<String, Integer> notScanned, SettingsReader settings) throws IOException {
        Estate estate = Estate.read(root);
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (estate.excludes(root.relativize(dir))) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                // "out" and "bin" are build folders only outside a source tree; packages can use those names too.
                boolean skipped = SKIPPED_FOLDERS.contains(dir.getFileName() == null ? "" : dir.getFileName().toString());
                boolean inSources = slashes(root.relativize(dir)).contains("src/");
                return !dir.equals(root) && skipped && !inSources ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (estate.excludes(root.relativize(file))) {
                    return FileVisitResult.CONTINUE;
                }
                String name = file.getFileName().toString();
                String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase();
                if (extension.equals("java")) {
                    if (!name.equals("module-info.java") && !name.equals("package-info.java")) {
                        javaFiles.add(file);
                    }
                } else if (Set.of("properties", "yml", "yaml").contains(extension)) {
                    settings.read(file, slashes(root.relativize(file)));
                } else if (OTHER_SOURCES.contains(extension)) {
                    notScanned.merge(extension, 1, Integer::sum);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                return FileVisitResult.CONTINUE;
            }
        });
        javaFiles.sort(null);
    }

    /** The compiler rejects two classes with one name, which is normal across modules, so split them up. */
    private static List<List<Path>> withoutDuplicateClasses(List<Path> files) throws IOException {
        List<List<Path>> batches = new ArrayList<>();
        List<Set<String>> names = new ArrayList<>();
        for (Path file : files) {
            String head = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            Matcher m = PACKAGE.matcher(head);
            String name = (m.find() ? m.group(1) + "." : "") + file.getFileName();
            int i = 0;
            while (i < batches.size() && !names.get(i).add(name)) {
                i++;
            }
            if (i == batches.size()) {
                batches.add(new ArrayList<>());
                names.add(new HashSet<>(Set.of(name)));
            }
            batches.get(i).add(file);
        }
        return batches;
    }

    private static boolean isTest(String path) {
        String p = "/" + path;
        return p.contains("/src/test/") || p.contains("/src/it/") || p.contains("/src/integrationTest/")
                || p.contains("/src/testFixtures/") || p.matches(".*/(Test\\w*|\\w+(Test|Tests|IT))\\.java");
    }

    private static String slashes(Path path) {
        return path.toString().replace('\\', '/');
    }
}
