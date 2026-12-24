package io.cryptoatlas.collector.code;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Settings read from application YAML and properties files, keyed the relaxed way Spring matches them. */
public final class Config {

    public record Setting(String value, String path, int line) {
    }

    private final Map<String, List<Setting>> settings = new LinkedHashMap<>();

    public void add(String key, Setting setting) {
        settings.computeIfAbsent(canonical(key), k -> new ArrayList<>()).add(setting);
    }

    public List<Setting> get(String key) {
        return settings.getOrDefault(canonical(key), List.of());
    }

    /** {@code signingAlgorithm}, {@code signing-algorithm} and {@code SIGNING_ALGORITHM} are one key to Spring. */
    private static String canonical(String key) {
        return key.toLowerCase(Locale.ROOT).replaceAll("[-_]", "");
    }
}
