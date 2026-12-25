package io.cryptoatlas.collector;

import io.cryptoatlas.collector.java.LocalLibraries;
import io.cryptoatlas.core.model.Component;
import io.cryptoatlas.core.model.Component.Kind;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Works out the parts of a system from its build files and {@code atlas.yaml}. No build is run. */
final class Components {

    private static final Set<String> BUILD_FILES = Set.of("pom.xml", "build.gradle", "build.gradle.kts", "package.json", "pyproject.toml", "setup.py");
    private static final Set<String> SKIPPED = Set.of("node_modules", "target", "build", "atlas-out");
    private static final Pattern GRADLE_PROJECT = Pattern.compile("project\\(\\s*(?:path\\s*[:=]\\s*)?[\"']:?([\\w:.-]+)[\"']");

    private static final Pattern PYTHON_NAME = Pattern.compile("(?m)^\\s*name\\s*=\\s*[\"']([\\w.-]+)[\"']");
    private static final Pattern PYTHON_NEED = Pattern.compile("[\"']([A-Za-z][\\w.-]*)(?:\\[[^]]*])?\\s*(?:[=<>~!@;].*?)?[\"']");

    /** @param key the name other modules use for it: a Maven artifact, a Gradle path or the name of a package */
    private record Module(String folder, String key, Set<String> needs) {
    }

    private Components() {
    }

    static List<Component> find(Path root, Estate estate) throws IOException {
        List<Module> modules = modules(root, estate);
        Map<String, String> folders = new HashMap<>(); // the folder of a module, to the name of the part that it became
        List<Component> services = new ArrayList<>();
        for (Estate.Part part : estate.services()) {
            services.add(new Component(part.name(), Kind.SERVICE, part.paths(), part.endpoints(), List.of()));
            modules.stream().filter(m -> !m.folder.isEmpty() && part.paths().stream().anyMatch(p -> p.replaceAll("/$", "").equals(m.folder)))
                    .forEach(m -> folders.putIfAbsent(m.folder, part.name()));
        }
        String project = root.getFileName() == null ? root.toString() : root.getFileName().toString();
        folders.put("", project);
        Set<String> taken = new HashSet<>(folders.values());
        List<Component> own = new ArrayList<>();
        for (Module m : modules) {
            if (folders.containsKey(m.folder)) {
                continue;
            }
            String shortName = m.folder.substring(m.folder.lastIndexOf('/') + 1);
            String name = taken.add(shortName) ? shortName : m.folder;
            folders.put(m.folder, name);
            own.add(new Component(name, Kind.MODULE, List.of(m.folder), List.of(), List.of()));
        }

        Map<String, String> names = new HashMap<>();
        modules.forEach(m -> names.put(m.key, folders.get(m.folder)));
        Map<String, Set<String>> needs = new HashMap<>();
        for (Module m : modules) {
            String user = folders.get(m.folder);
            m.needs.stream().map(names::get).filter(n -> n != null && !n.equals(user))
                    .forEach(n -> needs.computeIfAbsent(user, k -> new LinkedHashSet<>()).add(n));
        }
        List<Component> all = new ArrayList<>(List.of(new Component(project, Kind.PROJECT, List.of(""), List.of(), List.of())));
        all.addAll(services);
        all.addAll(own);
        for (String name : estate.facts().keySet()) {
            if (all.stream().noneMatch(c -> c.name().equals(name))) {
                throw new IOException("facts in " + Estate.FILE + " names " + name + ", but the parts of this project are "
                        + String.join(", ", all.stream().map(Component::name).toList()));
            }
        }
        return all.stream().map(c -> new Component(c.name(), c.kind(), c.paths(), c.endpoints(),
                List.copyOf(needs.getOrDefault(c.name(), Set.of())), estate.facts().getOrDefault(c.name(), Component.Facts.NONE))).toList();
    }

    private static List<Module> modules(Path root, Estate estate) throws IOException {
        List<Module> modules = new ArrayList<>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                String name = dir.getFileName() == null ? "" : dir.getFileName().toString();
                return !dir.equals(root) && (name.startsWith(".") || SKIPPED.contains(name) || estate.excludes(root.relativize(dir)))
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (BUILD_FILES.contains(file.getFileName().toString())) {
                    module(root.relativize(file.getParent()).toString().replace('\\', '/'), file, modules);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                return FileVisitResult.CONTINUE;
            }
        });
        modules.sort(java.util.Comparator.comparing(Module::folder));
        return modules;
    }

    private static void module(String folder, Path file, List<Module> modules) {
        if (modules.stream().anyMatch(m -> m.folder.equals(folder))) {
            return; // a project with two build tools, or a web page inside a Java module
        }
        if (file.endsWith("pom.xml")) {
            LocalLibraries.declared(file).ifPresent(d -> modules.add(new Module(folder, d.artifact(), d.dependencies())));
            return;
        }
        Set<String> needs = new LinkedHashSet<>();
        if (file.endsWith("package.json")) {
            try {
                // JSON is also valid YAML.
                if (new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(file)) instanceof Map<?, ?> all && all.get("name") instanceof String name) {
                    for (String kind : List.of("dependencies", "devDependencies", "peerDependencies")) {
                        if (all.get(kind) instanceof Map<?, ?> packages) {
                            packages.keySet().forEach(k -> needs.add(String.valueOf(k)));
                        }
                    }
                    modules.add(new Module(folder, name, needs));
                }
            } catch (IOException | YAMLException e) {
                // A file that npm could not read either.
            }
            return;
        }
        if (file.endsWith("pyproject.toml") || file.endsWith("setup.py")) {
            try {
                String text = Files.readString(file);
                Matcher name = PYTHON_NAME.matcher(text);
                Matcher need = PYTHON_NEED.matcher(text);
                while (need.find()) {
                    needs.add(python(need.group(1)));
                }
                modules.add(new Module(folder, name.find() ? python(name.group(1)) : folder, needs));
            } catch (IOException e) {
                // Not text, so not a build file.
            }
            return;
        }
        try {
            Matcher m = GRADLE_PROJECT.matcher(Files.readString(file));
            while (m.find()) {
                needs.add(m.group(1).replace(':', '/'));
            }
        } catch (IOException e) {
            // Without the file's text the module is still known, only its links are not.
        }
        modules.add(new Module(folder, folder, needs));
    }

    /** Python treats {@code My_Package} and {@code my-package} as one name. */
    private static String python(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[-_.]+", "-");
    }
}
