package io.cryptoatlas.collector;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The optional {@code atlas.yaml}, which says what belongs together. Listing an endpoint there is also how its owner
 * says that Crypto Atlas may contact it; nothing else is ever contacted.
 */
public record Estate(List<Part> services, List<String> exclude) {

    /**
     * @param services what runs together
     * @param exclude  files and folders to leave out, relative to {@code atlas.yaml}, such as {@code docs/} or {@code **}{@code /*.sample}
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

    public static Estate read(Path folder) throws IOException {
        Path file = folder.resolve(FILE);
        if (!Files.exists(file)) {
            return new Estate(List.of(), List.of());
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
            return new Estate(parts, texts(map.get("exclude")));
        } catch (YAMLException e) {
            throw new IOException(FILE + " is not valid YAML: " + e.getMessage(), e);
        }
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
