package io.cryptoatlas.collector.java;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Finds the jars a Maven project declares, if they are already in the local Maven repository. Nothing is downloaded
 * and Maven is not run, because running a build means running the project's code.
 */
public final class LocalLibraries {

    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^}]+)}");

    private LocalLibraries() {
    }

    public static List<Path> find(Path folder, Path repository) throws IOException {
        if (!Files.isDirectory(repository)) {
            return List.of();
        }
        List<Element> poms = new ArrayList<>();
        try (Stream<Path> files = Files.find(folder, 8, (p, a) -> p.endsWith("pom.xml") && !p.toString().contains("target"))) {
            for (Path pom : files.toList()) {
                parse(pom).ifPresent(poms::add);
            }
        }
        Map<String, String> properties = new HashMap<>();
        for (Element pom : poms) {
            child(pom, "properties").ifPresent(p -> {
                for (Element e : children(p)) {
                    properties.put(e.getTagName(), e.getTextContent().strip());
                }
            });
        }
        Map<String, String> managed = new HashMap<>();
        Set<String> wanted = new LinkedHashSet<>();
        for (Element pom : poms) {
            NodeList dependencies = pom.getElementsByTagName("dependency");
            for (int i = 0; i < dependencies.getLength(); i++) {
                Element d = (Element) dependencies.item(i);
                String id = text(d, "groupId", properties) + ":" + text(d, "artifactId", properties);
                String version = text(d, "version", properties);
                if (!version.isEmpty()) {
                    managed.put(id, version);
                }
                wanted.add(id);
            }
        }
        List<Path> jars = new ArrayList<>();
        for (String id : wanted) {
            jar(repository, id, managed.get(id)).ifPresent(jars::add);
        }
        return jars;
    }

    /**
     * Adds the libraries that the given ones need, by reading the {@code .pom} file next to each jar. When a version is
     * managed somewhere this method does not look, the newest local copy is used.
     */
    public static List<Path> withTransitive(List<Path> direct, Path repository) throws IOException {
        Map<String, Path> all = new LinkedHashMap<>();
        Deque<Path> queue = new ArrayDeque<>(direct);
        while (!queue.isEmpty()) {
            Path jar = queue.poll();
            Path artifact = jar.toAbsolutePath().getParent() == null ? null : jar.toAbsolutePath().getParent().getParent();
            if (artifact == null || all.putIfAbsent(artifact.toString(), jar) != null) {
                continue;
            }
            Path pom = Path.of(jar.toString().replaceAll("\\.jar$", ".pom"));
            Optional<Element> project = Files.exists(pom) ? parse(pom) : Optional.empty();
            Optional<Element> dependencies = project.flatMap(p -> child(p, "dependencies"));
            if (dependencies.isEmpty()) {
                continue;
            }
            Map<String, String> properties = new HashMap<>();
            child(project.get(), "version").or(() -> child(project.get(), "parent").flatMap(p -> child(p, "version")))
                    .ifPresent(v -> properties.put("project.version", v.getTextContent().strip()));
            child(project.get(), "groupId").or(() -> child(project.get(), "parent").flatMap(p -> child(p, "groupId")))
                    .ifPresent(v -> properties.put("project.groupId", v.getTextContent().strip()));
            child(project.get(), "properties").ifPresent(p ->
                    children(p).forEach(e -> properties.put(e.getTagName(), e.getTextContent().strip())));
            for (Element d : children(dependencies.get())) {
                String scope = text(d, "scope", properties);
                if (!text(d, "optional", properties).equals("true") && !Set.of("test", "provided", "system").contains(scope)) {
                    jar(repository, text(d, "groupId", properties) + ":" + text(d, "artifactId", properties), text(d, "version", properties))
                            .ifPresent(queue::add);
                }
            }
        }
        return List.copyOf(all.values());
    }

    /** What a {@code pom.xml} calls itself, and the artifacts it asks for, both without their groups. */
    public record Declared(String artifact, Set<String> dependencies) {
    }

    public static Optional<Declared> declared(Path pom) {
        return parse(pom).map(project -> {
            Set<String> needs = new LinkedHashSet<>();
            child(project, "dependencies").ifPresent(all -> children(all).forEach(d -> needs.add(text(d, "artifactId", Map.of()))));
            return new Declared(text(project, "artifactId", Map.of()), needs);
        });
    }

    private static Optional<Path> jar(Path repository, String id, String version) throws IOException {
        String[] parts = id.split(":", 2);
        if (!id.matches("[\\w.-]+:[\\w.-]+")) {
            return Optional.empty();
        }
        Path artifact = repository.resolve(parts[0].replace('.', '/')).resolve(parts[1]);
        if (version != null && version.matches("[\\w.-]+")) {
            Path exact = artifact.resolve(version).resolve(parts[1] + "-" + version + ".jar");
            if (Files.exists(exact)) {
                return Optional.of(exact);
            }
        }
        if (!Files.isDirectory(artifact)) {
            return Optional.empty();
        }
        // The version is managed by a parent we cannot see. Any version is better than none for reading types.
        try (Stream<Path> found = Files.find(artifact, 2, (p, a) ->
                p.getFileName().toString().equals(parts[1] + "-" + p.getParent().getFileName() + ".jar"))) {
            return found.max(Comparator.comparing(p -> p.getFileName().toString()));
        }
    }

    private static Optional<Element> parse(Path pom) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(null);
            return Optional.of(builder.parse(pom.toFile()).getDocumentElement());
        } catch (Exception e) {
            return Optional.empty(); // a broken pom only costs type information
        }
    }

    private static String text(Element parent, String tag, Map<String, String> properties) {
        String raw = child(parent, tag).map(e -> e.getTextContent().strip()).orElse("");
        Matcher m = PROPERTY.matcher(raw);
        return m.matches() ? properties.getOrDefault(m.group(1), "") : raw;
    }

    private static Optional<Element> child(Element parent, String tag) {
        return children(parent).stream().filter(e -> e.getTagName().equals(tag)).findFirst();
    }

    private static List<Element> children(Element parent) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) {
                out.add(e);
            }
        }
        return out;
    }
}
