package io.cryptoatlas.collector.script;

import io.cryptoatlas.collector.Estate;
import io.cryptoatlas.collector.TestFiles;
import io.cryptoatlas.collector.code.CodeUnit;
import io.cryptoatlas.collector.code.Config;
import io.cryptoatlas.collector.code.Project;
import io.cryptoatlas.collector.script.Parsers.Grammar;
import io.cryptoatlas.collector.script.Parsers.Parsed;
import io.cryptoatlas.core.model.Finding;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds cryptography in JavaScript, TypeScript and Python source. Like the Java collector, it runs nothing. */
public final class ScriptCollector {

    /**
     * @param files      files read
     * @param failed     files that could not be read
     * @param broken     files where parts did not follow the grammar, so something in them may be missed
     * @param notScanned files left out by extension, when this system has no parser
     */
    public record Result(List<Finding> findings, List<String> files, List<String> failed, List<String> broken,
                         Map<String, Integer> notScanned, List<String> notes) {
    }

    private static final Set<String> SKIPPED_FOLDERS = Set.of(
            ".git", ".gradle", ".idea", ".mvn", ".venv", "venv", "env", ".tox", ".nox", "node_modules", "bower_components", "site-packages",
            "__pycache__", "target", "build", "dist", "out", ".next", ".nuxt", ".angular", "coverage", ".eggs", "atlas-out");
    private static final Set<String> JAVASCRIPT = Set.of("js", "jsx", "mjs", "cjs", "ts", "tsx", "mts", "cts", "vue", "svelte");
    private static final Set<String> PYTHON = Set.of("py", "pyw");
    private static final int MOST = 1_500_000;
    private static final Pattern SCRIPT = Pattern.compile("<script\\b([^>]*)>(.*?)</script>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    private final Consumer<String> progress;

    public ScriptCollector(Consumer<String> progress) {
        this.progress = progress;
    }

    public Result scan(Path root) throws IOException {
        List<String> scripts = new ArrayList<>();
        List<String> python = new ArrayList<>();
        walk(root, scripts, python);
        Result all = new Result(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new TreeMap<>(), new ArrayList<>());
        if (scripts.isEmpty() && python.isEmpty()) {
            return all;
        }
        String unavailable = Parsers.load();
        if (unavailable != null) {
            all.notes.add("JavaScript, TypeScript and Python were not read, because " + unavailable);
            scripts.forEach(f -> all.notScanned.merge(ending(f), 1, Integer::sum));
            python.forEach(f -> all.notScanned.merge(ending(f), 1, Integer::sum));
            return all;
        }
        progress.accept("Reading " + (scripts.size() + python.size()) + " JavaScript, TypeScript and Python files");
        List<String> packed = new ArrayList<>();
        try (Reader reader = new Reader(root)) {
            if (!scripts.isEmpty()) {
                language(scripts, "js:", new ScriptRules("js:", "js-rules.yaml"), reader, all, packed);
            }
            if (!python.isEmpty()) {
                language(python, "py:", new ScriptRules("py:", "python-rules.yaml"), reader, all, packed);
            }
        }
        if (!packed.isEmpty()) {
            all.notes.add(packed.size() + (packed.size() == 1 ? " script was" : " scripts were") + " packed or very large and not read, such as "
                    + packed.getFirst() + ". A library copied into the project this way can hold cryptography");
        }
        return all;
    }

    /** What became of one file: its tree, or why there is none. */
    private record Read(String path, Parsed parsed, boolean packed, boolean failed) {
    }

    /** Parses files on several threads, a batch at a time, and hands them out in order. */
    private static final class Reader implements AutoCloseable {
        private static final int BATCH = 64;
        /**
         * How much text to keep the trees of between the two readings. A tree takes about 20 bytes for each byte of text.
         * What does not fit in half of the memory is parsed again.
         */
        private static final long KEPT = Runtime.getRuntime().maxMemory() / 40;

        private final Path root;
        private final ExecutorService threads = Executors.newFixedThreadPool(Math.clamp(Runtime.getRuntime().availableProcessors(), 1, 4),
                Thread.ofPlatform().daemon().name("parser-", 0).factory());
        private final BlockingQueue<Parsers> free = new LinkedBlockingQueue<>();
        private final Map<String, Read> kept = new ConcurrentHashMap<>();
        private final AtomicLong size = new AtomicLong();

        Reader(Path root) {
            this.root = root;
        }

        void each(List<String> files, Consumer<Read> action) {
            for (int from = 0; from < files.size(); from += BATCH) {
                List<Future<Read>> batch = files.subList(from, Math.min(files.size(), from + BATCH)).stream().map(f -> threads.submit(() -> read(f))).toList();
                for (Future<Read> f : batch) {
                    try {
                        action.accept(f.get());
                    } catch (InterruptedException | ExecutionException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
        }

        private Read read(String path) {
            Read before = kept.remove(path);
            if (before != null) {
                return before;
            }
            Parsers parsers = free.poll();
            if (parsers == null) {
                parsers = new Parsers();
            }
            try {
                String text = text(root.resolve(path));
                if (isPacked(text)) {
                    return new Read(path, null, true, false);
                }
                Read read = new Read(path, parse(parsers, path, text), false, false);
                if (size.addAndGet(text.length()) < KEPT) {
                    kept.put(path, read);
                }
                return read;
            } catch (IOException | RuntimeException | StackOverflowError e) {
                return new Read(path, null, false, true);
            } finally {
                free.add(parsers);
            }
        }

        @Override
        public void close() {
            threads.close();
            free.forEach(Parsers::close);
        }
    }

    private static void language(List<String> files, String prefix, ScriptRules rules, Reader reader, Result all, List<String> packed) {
        Modules modules = new Modules(files);
        Set<String> known = rules.paths();
        List<String> readable = new ArrayList<>();
        reader.each(files, read -> {
            if (read.packed) {
                packed.add(read.path);
            } else if (read.failed || !attempt(() -> lowering(read.path, modules, known).offer(read.parsed.root()))) {
                all.failed.add(read.path);
            } else {
                readable.add(read.path);
                if (read.parsed.broken()) {
                    all.broken.add(read.path);
                }
            }
        });
        List<CodeUnit> units = new ArrayList<>();
        reader.each(readable, read -> {
            boolean followed = !read.failed && attempt(() -> units.addAll(lowering(read.path, modules, known).lower(read.parsed.root())));
            (followed ? all.files : all.failed).add(read.path);
        });
        all.findings.addAll(new ScriptFinder(new Project(units, new Config()), rules, prefix).find());
    }

    /** One file that cannot be followed must not end the scan. The coverage page lists it. */
    private static boolean attempt(Runnable work) {
        try {
            work.run();
            return true;
        } catch (RuntimeException | StackOverflowError e) {
            return false;
        }
    }

    private static Lowering lowering(String path, Modules modules, Set<String> known) {
        boolean test = TestFiles.contains(path) || TestFiles.isScriptTest(path);
        return PYTHON.contains(ending(path)) ? new PythonLowering(path, test, modules, known) : new JsLowering(path, test, modules);
    }

    private static Parsed parse(Parsers parsers, String path, String text) {
        return switch (ending(path)) {
            case "py", "pyw" -> parsers.parse(Grammar.PYTHON, text);
            case "ts", "mts", "cts" -> parsers.parse(Grammar.TYPESCRIPT, text);
            case "tsx" -> parsers.parse(Grammar.TSX, text);
            case "vue", "svelte" -> parsers.parse(Grammar.TYPESCRIPT, scriptsIn(text));
            default -> {
                Parsed plain = parsers.parse(Grammar.JAVASCRIPT, text);
                // Some projects write type annotations in files that end in .js, for Flow.
                Parsed typed = plain.broken() ? parsers.parse(Grammar.TSX, text) : plain;
                yield typed.broken() ? plain : typed;
            }
        };
    }

    /** The code of a component file, at the lines where it is written. */
    private static String scriptsIn(String text) {
        StringBuilder out = new StringBuilder();
        Matcher m = SCRIPT.matcher(text);
        int from = 0;
        while (m.find()) {
            text.substring(from, m.start(2)).chars().filter(c -> c == '\n').forEach(c -> out.append('\n'));
            out.append(m.group(2));
            from = m.end(2);
        }
        return out.toString();
    }

    private static String text(Path file) throws IOException {
        if (Files.size(file) > MOST) {
            return null;
        }
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    /** Packed code has few and very long lines. Its names are shortened, so nothing in it could be recognised anyway. */
    private static boolean isPacked(String text) {
        if (text == null) {
            return true;
        }
        long lines = text.chars().filter(c -> c == '\n').count() + 1;
        return text.length() > 5_000 && text.length() / lines > 400;
    }

    private static String ending(String path) {
        return path.substring(path.lastIndexOf('.') + 1).toLowerCase();
    }

    private static void walk(Path root, List<String> scripts, List<String> python) throws IOException {
        Estate estate = Estate.read(root);
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (dir.equals(root)) {
                    return FileVisitResult.CONTINUE;
                }
                String name = dir.getFileName().toString();
                boolean inSources = root.relativize(dir).toString().replace('\\', '/').contains("src/");
                boolean skipped = SKIPPED_FOLDERS.contains(name) && !(inSources && Set.of("build", "dist", "out", "env", "target", "coverage").contains(name));
                return skipped || estate.excludes(root.relativize(dir)) || Files.exists(dir.resolve("pyvenv.cfg"))
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                Path relative = root.relativize(file);
                String path = relative.toString().replace('\\', '/');
                if (!attrs.isRegularFile() || estate.excludes(relative) || path.matches(".*\\.d\\.[mc]?ts")) {
                    return FileVisitResult.CONTINUE; // declaration files only describe code
                }
                if (JAVASCRIPT.contains(ending(path))) {
                    scripts.add(path);
                } else if (PYTHON.contains(ending(path))) {
                    python.add(path);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                return FileVisitResult.CONTINUE;
            }
        });
        scripts.sort(null);
        python.sort(null);
    }
}
