package io.cryptoatlas.collector;

import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.drift.Policy;
import io.cryptoatlas.core.drift.Policy.Exemption;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reads the {@code policy} and {@code exceptions} of an {@code atlas.yaml}. A mistake is an error, never a silent pass. */
public final class PolicyFile {

    private static final Map<String, Verdict> VERDICTS = Map.of("weak", Verdict.WEAK, "quantum", Verdict.QUANTUM,
            "withdrawn", Verdict.WITHDRAWN, "unknown", Verdict.UNKNOWN);
    private static final Set<String> POLICY = Set.of("block", "allow");
    private static final Set<String> EXCEPTION = Set.of("id", "algorithm", "path", "owner", "reason", "until");

    private PolicyFile() {
    }

    /** @param yaml text of the file, or null when there is none */
    public static Policy parse(String yaml) throws IOException {
        Object root;
        try {
            root = yaml == null ? null : new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml);
        } catch (YAMLException e) {
            throw new IOException(Estate.FILE + " is not valid YAML: " + e.getMessage(), e);
        }
        if (!(root instanceof Map<?, ?> file)) {
            return Policy.DEFAULT;
        }
        Set<Verdict> block = Policy.DEFAULT.block();
        List<String> allow = List.of();
        if (file.get("policy") != null) {
            if (!(file.get("policy") instanceof Map<?, ?> policy) || !POLICY.containsAll(policy.keySet())) {
                throw new IOException("policy in " + Estate.FILE + " can have block and allow");
            }
            if (policy.get("block") != null) {
                block = EnumSet.noneOf(Verdict.class);
                for (String name : texts(policy.get("block"), "block")) {
                    if (!VERDICTS.containsKey(name)) {
                        throw new IOException("block in " + Estate.FILE + " can list weak, quantum, withdrawn and unknown, not " + name);
                    }
                    block.add(VERDICTS.get(name));
                }
            }
            allow = texts(policy.get("allow"), "allow");
        }
        return new Policy(block, allow, exceptions(file.get("exceptions")));
    }

    private static List<Exemption> exceptions(Object value) throws IOException {
        List<Exemption> all = new ArrayList<>();
        if (value == null) {
            return all;
        }
        if (!(value instanceof List<?> list)) {
            throw new IOException("exceptions in " + Estate.FILE + " must be a list");
        }
        for (Object o : list) {
            String where = "Exception " + (all.size() + 1) + " in " + Estate.FILE;
            if (!(o instanceof Map<?, ?> e) || !EXCEPTION.containsAll(e.keySet())) {
                throw new IOException(where + " can have id, algorithm, path, owner, reason and until");
            }
            String id = text(e.get("id"));
            String algorithm = text(e.get("algorithm"));
            String path = text(e.get("path"));
            if (id == null && algorithm == null && path == null) {
                throw new IOException(where + " needs an id, an algorithm or a path, so that it is clear what it is for");
            }
            if (text(e.get("owner")) == null || text(e.get("reason")) == null || e.get("until") == null) {
                throw new IOException(where + " needs an owner, a reason and a last day, such as until: 2027-06-30");
            }
            all.add(new Exemption(id, algorithm, path, text(e.get("owner")), text(e.get("reason")), day(e.get("until"), where)));
        }
        return all;
    }

    private static LocalDate day(Object value, String where) throws IOException {
        if (value instanceof Date date) { // how YAML reads a date without quotes
            return date.toInstant().atZone(ZoneOffset.UTC).toLocalDate();
        }
        try {
            return LocalDate.parse(String.valueOf(value).strip());
        } catch (DateTimeException e) {
            throw new IOException(where + " has a last day that is not a date. Write it as 2027-06-30", e);
        }
    }

    private static String text(Object value) {
        return value == null || value.toString().isBlank() ? null : value.toString().strip();
    }

    private static List<String> texts(Object value, String name) throws IOException {
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new IOException(name + " in " + Estate.FILE + " must be a list");
        }
        return list.stream().map(String::valueOf).toList();
    }
}
