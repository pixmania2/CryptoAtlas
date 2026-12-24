package io.cryptoatlas.collector.bytecode;

import io.cryptoatlas.collector.code.CodeUnit;
import io.cryptoatlas.collector.code.CodeUnit.Method;
import io.cryptoatlas.collector.code.Config;
import io.cryptoatlas.collector.code.CryptoFinder;
import io.cryptoatlas.collector.code.CryptoRules;
import io.cryptoatlas.collector.code.Expr;
import io.cryptoatlas.collector.code.Project;
import io.cryptoatlas.core.model.EvidenceLevel;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.LibraryUse;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.Step;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Reads compiled classes, works out which code the application can reach, and finds the cryptography in it. */
public final class BytecodeCollector {

    /**
     * @param findings  uses in code the application can reach, and in all of its own code
     * @param sources   for each class, the path its source file would have, such as {@code com/acme/Payments.java}
     */
    public record Result(List<Finding> findings, List<LibraryUse> libraries, int classes, Map<String, String> sources, List<String> notes) {
    }

    private record Compiled(byte[] bytes, String origin) {
    }

    private final CryptoRules rules;
    private final Config settings;

    public BytecodeCollector(CryptoRules rules, Config settings) {
        this.rules = rules;
        this.settings = settings;
    }

    /**
     * @param application class folders and jars with the application's own code; a Spring Boot jar also brings its libraries
     * @param libraries   jars the application uses
     */
    public Result scan(List<Path> application, List<Path> libraries) throws IOException {
        Map<String, Compiled> classes = new LinkedHashMap<>();
        List<String> notes = new ArrayList<>();
        for (Path path : application) {
            read(path, "", classes, notes);
        }
        for (Path path : libraries) {
            read(path, path.getFileName().toString(), classes, notes);
        }
        Map<String, String> sources = new HashMap<>();
        List<BytecodeLowering.Lowered> lowered = classes.values().parallelStream().map(c -> lower(c)).flatMap(Optional::stream).toList();
        List<CodeUnit> units = lowered.stream().map(BytecodeLowering.Lowered::unit).toList();
        Map<String, CodeUnit> byName = new HashMap<>();
        units.forEach(u -> byName.putIfAbsent(u.name, u));
        for (CodeUnit unit : units) {
            for (CodeUnit.Constant constant : unit.constants) {
                CodeUnit body = constant.body() == null ? null : byName.get(constant.body());
                if (body != null) { // an enum constant with methods of its own
                    body.constantOf = unit.name;
                    body.constantName = constant.name();
                }
            }
            sources.put(unit.name, unit.path.substring(unit.path.indexOf('!') < 0 ? 0 : unit.path.indexOf('!') + 2));
        }
        int unreadable = classes.size() - lowered.size();
        int skipped = lowered.stream().mapToInt(BytecodeLowering.Lowered::skippedMethods).sum();
        if (unreadable > 0 || skipped > 0) {
            notes.add(unreadable + " compiled classes and " + skipped + " compiled methods could not be read");
        }

        List<Method> entries = new ArrayList<>(lowered.stream().filter(l -> l.unit().origin.isEmpty())
                .flatMap(l -> l.entries().stream()).toList());
        boolean guessed = entries.isEmpty();
        if (guessed) {
            units.stream().filter(u -> u.origin.isEmpty()).flatMap(u -> u.methods.stream())
                    .filter(m -> !m.name.startsWith("lambda$")).forEach(entries::add);
            if (!entries.isEmpty()) {
                notes.add("No main method or framework entry point was found, so every method of the project counts as reachable");
            }
        }
        Project project = new Project(units, settings);
        CallGraph graph = new CallGraph(project, entries);
        Predicate<Method> runs = m -> m.owner.origin.isEmpty() || graph.reaches(m);
        project.onlyCallersIn(runs);
        CryptoFinder finder = new CryptoFinder(project, rules, runs);
        List<Finding> findings = new ArrayList<>();
        Map<Location, Method> methods = methodsByLine(units);
        for (Finding f : finder.find()) {
            Method method = methods.get(f.location());
            boolean reached = method != null && graph.reaches(method);
            List<Step> trail = new ArrayList<>(f.trail());
            if (reached && !method.owner.origin.isEmpty()) {
                trail.addAll(route(graph.path(method)));
            }
            findings.add(new Finding(f.id(), f.ruleId(), f.api(), f.algorithm(), f.rawValue(), f.resolution(),
                    reached ? EvidenceLevel.REACHABLE : EvidenceLevel.DECLARED, f.context(), f.location(), true, trail)
                    .withReachable(guessed ? null : reached));
        }
        return new Result(findings, libraryUse(project, graph), units.size(), sources, notes);
    }

    /** The calls that lead from the application into a library, without every hop inside the library. */
    private static List<Step> route(List<Method> path) {
        List<Step> steps = new ArrayList<>();
        String previous = null;
        for (Method m : path) {
            if (!m.owner.origin.equals(previous) || m.owner.origin.isEmpty()) {
                steps.add(new Step("reached through " + m.symbol(), new Location(m.owner.path, m.line, m.symbol())));
            }
            previous = m.owner.origin;
        }
        return steps.reversed();
    }

    private static Map<Location, Method> methodsByLine(Collection<CodeUnit> units) {
        Map<Location, Method> methods = new HashMap<>();
        for (CodeUnit unit : units) {
            for (Method m : unit.methods) {
                for (Expr site : m.sites) {
                    methods.put(new Location(unit.path, site.line(), m.symbol()), m);
                }
            }
        }
        return methods;
    }

    private List<LibraryUse> libraryUse(Project project, CallGraph graph) {
        Map<String, int[]> counts = new TreeMap<>();
        for (CodeUnit unit : project.units()) {
            if (unit.origin.isEmpty()) {
                continue;
            }
            for (Method m : unit.methods) {
                long calls = m.sites.stream().filter(s -> isCrypto(project, unit, s)).count();
                if (calls > 0) {
                    int[] count = counts.computeIfAbsent(unit.origin, k -> new int[2]);
                    count[0] += (int) calls;
                    count[1] += graph.reaches(m) ? (int) calls : 0;
                }
            }
        }
        return counts.entrySet().stream().map(e -> new LibraryUse(e.getKey(), e.getValue()[0], e.getValue()[1])).toList();
    }

    private boolean isCrypto(Project project, CodeUnit from, Expr site) {
        String owner = switch (site) {
            case Expr.Call c when rules.call(c.owner(), c.name()) != null -> c.owner();
            case Expr.New n when rules.constructor(n.type()) != null -> n.type();
            default -> null;
        };
        if (owner == null) {
            return false;
        }
        CodeUnit unit = project.unit(owner);
        return unit == null || !unit.origin.equals(from.origin);
    }

    private static Optional<BytecodeLowering.Lowered> lower(Compiled c) {
        try {
            ClassModel model = ClassFile.of(ClassFile.DebugElementsOption.PASS_DEBUG).parse(c.bytes);
            String type = BytecodeLowering.name(model.thisClass().asSymbol());
            String folder = type.contains(".") ? type.substring(0, type.lastIndexOf('.') + 1).replace('.', '/') : "";
            String simple = type.substring(type.lastIndexOf('.') + 1);
            String file = model.findAttribute(Attributes.sourceFile()).map(a -> a.sourceFile().stringValue())
                    .orElse(simple.replaceAll("\\$.*", "") + ".java");
            String path = (c.origin.isEmpty() ? "" : c.origin + "!/") + folder + file;
            BytecodeLowering.Lowered lowered = BytecodeLowering.lower(model, path, false);
            lowered.unit().origin = c.origin;
            return Optional.of(lowered);
        } catch (RuntimeException e) {
            return Optional.empty(); // damaged or from a newer Java version
        }
    }

    // ---------------------------------------------------------------- finding classes

    private static void read(Path path, String origin, Map<String, Compiled> classes, List<String> notes) throws IOException {
        if (Files.isDirectory(path)) {
            try (Stream<Path> files = Files.walk(path)) {
                for (Path file : files.filter(f -> f.toString().endsWith(".class")).sorted().toList()) {
                    add(path.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file), origin, classes);
                }
            }
            return;
        }
        try (InputStream in = Files.newInputStream(path)) {
            jar(in, origin, classes);
        } catch (IOException e) {
            notes.add("The jar " + path.getFileName() + " could not be read");
        }
    }

    private static void jar(InputStream in, String origin, Map<String, Compiled> classes) throws IOException {
        ZipInputStream zip = new ZipInputStream(in);
        for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
            String name = entry.getName();
            if (name.endsWith(".jar") && (name.startsWith("BOOT-INF/lib/") || name.startsWith("WEB-INF/lib/"))) {
                jar(new ByteArrayInputStream(zip.readAllBytes()), name.substring(name.lastIndexOf('/') + 1), classes);
            } else if (name.endsWith(".class")) {
                boolean own = name.startsWith("BOOT-INF/classes/") || name.startsWith("WEB-INF/classes/");
                add(own ? name.substring(name.indexOf("/classes/") + 9) : name, zip.readAllBytes(),
                        name.startsWith("org/springframework/boot/loader/") ? "spring-boot-loader" : origin, classes);
            }
        }
    }

    private static void add(String name, byte[] bytes, String origin, Map<String, Compiled> classes) {
        if (!name.startsWith("META-INF/") && !name.endsWith("module-info.class") && !name.endsWith("package-info.class")) {
            classes.putIfAbsent(name, new Compiled(bytes, origin)); // the first one wins, as on a class path
        }
    }
}
