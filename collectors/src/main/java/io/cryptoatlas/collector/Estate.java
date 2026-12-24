package io.cryptoatlas.collector;

import io.cryptoatlas.core.model.Component.Facts;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The optional {@code atlas.yaml}, which says what belongs together. Listing an endpoint there is also how its owner
 * says that Crypto Atlas may contact it; nothing else is ever contacted.
 */
public record Estate(List<Part> services, List<String> exclude, Map<String, Facts> facts) {

    /**
     * @param services what runs together
     * @param exclude  files and folders to leave out, relative to {@code atlas.yaml}, such as {@code docs/} or {@code **}{@code /*.sample}
     * @param facts    what no scan can know about a service or module, by its name
     */
    public Estate {
    }

    /**
     * @param paths      folders with the service's code and settings, relative to {@code atlas.yaml}
     * @param recordings Flight Recorder files made from it
     * @param endpoints  addresses it serves, such as {@code tls://localhost:8443}
     */
    public record Part(String name, List<String> paths, List<String> recordings, List<String> endpoints) {
    }

    public static final String FILE = "atlas.yaml";
    private static final List<String> FACTS = List.of("exposure", "criticality", "secret-years", "trust-years");

    public static Estate read(Path folder) throws IOException {
        Path file = folder.resolve(FILE);
        if (!Files.exists(file)) {
            return new Estate(List.of(), List.of(), Map.of());
        }
        try {
            Object root = new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(file));
            if (!(root instanceof Map<?, ?> map)) {
                throw new IOException(FILE + " needs a list named services");
            }
            List<?> services = map.get("services") instanceof List<?> list ? list : List.of();
            List<Part> parts = new ArrayList<>();
            for (Object s : services) {
                if (!(s instanceof Map<?, ?> service) || !(service.get("name") instanceof String name)) {
                    throw new IOException("Every service in " + FILE + " needs a name");
                }
                List<String> endpoints = texts(service.get("endpoints")).stream().map(Estate::address).toList();
                List<String> paths = texts(service.get("paths"));
                parts.add(new Part(name, paths.isEmpty() ? List.of("") : paths, texts(service.get("recordings")), endpoints));
            }
            return new Estate(parts, texts(map.get("exclude")), facts(map.get("facts")));
        } catch (YAMLException e) {
            throw new IOException(FILE + " is not valid YAML: " + e.getMessage(), e);
        }
    }

    private static Map<String, Facts> facts(Object value) throws IOException {
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> parts)) {
            throw new IOException("facts in " + FILE + " needs the name of a part, and under it what is known about it");
        }
        Map<String, Facts> all = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : parts.entrySet()) {
            if (!(e.getValue() instanceof Map<?, ?> facts) || !FACTS.containsAll(facts.keySet())) {
                throw new IOException("facts of " + e.getKey() + " in " + FILE + " can be " + String.join(", ", FACTS));
            }
            all.put(String.valueOf(e.getKey()), new Facts(number(e.getKey(), facts, "exposure", 1), number(e.getKey(), facts, "criticality", 1),
                    number(e.getKey(), facts, "secret-years", 100), number(e.getKey(), facts, "trust-years", 100)));
        }
        return all;
    }

    private static Double number(Object part, Map<?, ?> facts, String name, double highest) throws IOException {
        Object value = facts.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Number n) || !(n.doubleValue() >= 0 && n.doubleValue() <= highest)) {
            throw new IOException(name + " of " + part + " in " + FILE + " must be a number from 0 to " + (int) highest);
        }
        return n.doubleValue();
    }

    /** Whether a file or folder, relative to {@code atlas.yaml}, is listed under {@code exclude}. */
    public boolean excludes(Path relative) {
        String path = relative.toString().replace('\\', '/');
        return path.equals(FILE) || exclude.stream().anyMatch(e -> e.endsWith("/") ? (path + "/").equals(e)
                : relative.getFileSystem().getPathMatcher("glob:" + e).matches(relative));
    }

    private static List<String> texts(Object value) {
        return value instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
    }

    /** Writes an address the way findings do, with a scheme and a port. */
    static String address(String text) {
        boolean ssh = text.startsWith("ssh://") || !text.contains("://") && text.endsWith(":22");
        String rest = text.replaceFirst("^\\w+://", "").replaceFirst("/.*$", "");
        return (ssh ? "ssh://" : "tls://") + (rest.matches(".*:\\d+") ? rest : rest + (ssh ? ":22" : ":443"));
    }
}
