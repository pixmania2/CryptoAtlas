package io.cryptoatlas.core.model;

import java.util.List;

/**
 * One part of the scanned system.
 *
 * @param paths     files and folders that belong to it, relative to the scanned folder; an empty text means everything
 *                  that no other part claims
 * @param endpoints network addresses it serves, such as {@code tls://localhost:8443}
 * @param dependsOn names of the other parts it is built from
 * @param facts     what its owner says about it in {@code atlas.yaml}
 */
public record Component(String name, Kind kind, List<String> paths, List<String> endpoints, List<String> dependsOn, Facts facts) {

    /**
     * What a scan cannot know. Each value is null when nobody has said it.
     *
     * @param exposure    how easily an attacker can record its traffic or reach it, from 0 to 1
     * @param criticality how much it matters to the business, from 0 to 1
     * @param secretYears how long its data must stay secret
     * @param trustYears  how long its signatures must stay trusted
     */
    public record Facts(Double exposure, Double criticality, Double secretYears, Double trustYears) {
        public static final Facts NONE = new Facts(null, null, null, null);

        /** These facts, with the gaps filled from others. */
        public Facts or(Facts other) {
            return new Facts(exposure != null ? exposure : other.exposure, criticality != null ? criticality : other.criticality,
                    secretYears != null ? secretYears : other.secretYears, trustYears != null ? trustYears : other.trustYears);
        }
    }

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
        facts = facts == null ? Facts.NONE : facts; // scans from before version 0.4 do not have them
    }

    public Component(String name, Kind kind, List<String> paths, List<String> endpoints, List<String> dependsOn) {
        this(name, kind, paths, endpoints, dependsOn, Facts.NONE);
    }

    /** How closely a file belongs to this part: the length of the path that claims it, or -1. */
    public int claim(String file) {
        return paths.stream().filter(p -> p.isEmpty() || file.equals(p) || file.startsWith(p.endsWith("/") ? p : p + "/"))
                .mapToInt(String::length).max().orElse(-1);
    }
}
