package io.cryptoatlas.core.model;

import java.util.List;

/**
 * One part of the scanned system.
 *
 * @param paths     files and folders that belong to it, relative to the scanned folder; an empty text means everything
 *                  that no other part claims
 * @param endpoints network addresses it serves, such as {@code tls://localhost:8443}
 * @param dependsOn names of the other parts it is built from
 */
public record Component(String name, Kind kind, List<String> paths, List<String> endpoints, List<String> dependsOn) {

    public enum Kind {
        /** The scanned folder itself. */
        PROJECT,
        /** A folder with its own build file. */
        MODULE,
        /** Something that runs, as listed in {@code atlas.yaml}. */
        SERVICE
    }

    public Component {
        paths = List.copyOf(paths);
        endpoints = List.copyOf(endpoints);
        dependsOn = List.copyOf(dependsOn);
    }

    /** How closely a file belongs to this part: the length of the path that claims it, or -1. */
    public int claim(String file) {
        return paths.stream().filter(p -> p.isEmpty() || file.equals(p) || file.startsWith(p.endsWith("/") ? p : p + "/"))
                .mapToInt(String::length).max().orElse(-1);
    }
}
