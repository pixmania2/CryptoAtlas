package io.cryptoatlas.collector.script;

import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The rules that say which library functions, classes and constants are cryptography in one language. */
final class ScriptRules {

    /**
     * @param value    a fixed name, when the call implies one; {@code $name} is the last part of the call
     * @param name     places to look for the algorithm name, best first
     * @param initial  the library's own choice when the call names none
     * @param template how to build the name to read, with {@code {}} for what was found
     * @param part     whether this only describes another call, such as the hash given to an HMAC
     * @param silent   whether a part that nothing uses is left out instead of being reported by itself
     * @param quiet    whether to say nothing when the name cannot be worked out, for calls with many options
     * @param uses     places that describe this call and are not reported by themselves
     * @param when     the call counts only if this place holds a call or constant whose path starts with {@code is}
     */
    record Rule(String id, String scheme, String value, List<String> name, String initial, String template,
                List<String> size, List<String> curve, List<String> mode, List<String> digest, boolean part, boolean silent, boolean quiet,
                List<String> when, String is, List<String> uses) {
    }

    private final String prefix;
    private final Map<String, List<Rule>> calls = new HashMap<>();
    /** Rules for a method whatever object it is called on. */
    private final Map<String, List<Rule>> anywhere = new HashMap<>();
    private final Map<String, Rule> symbols = new HashMap<>();

    @SuppressWarnings("unchecked")
    ScriptRules(String prefix, String file) {
        this.prefix = prefix;
        try (InputStream in = ScriptRules.class.getResourceAsStream(file)) {
            Map<String, Object> root = new Yaml().load(in);
            for (Map<String, Object> r : (List<Map<String, Object>>) root.get("calls")) {
                for (String path : paths(String.valueOf(r.get("call")))) {
                    Rule rule = rule(r, path);
                    if (path.startsWith("*.")) {
                        anywhere.computeIfAbsent(path.substring(2), k -> new ArrayList<>()).add(rule);
                    } else {
                        calls.computeIfAbsent(prefix + path, k -> new ArrayList<>()).add(rule);
                    }
                }
            }
            for (Map<String, Object> r : (List<Map<String, Object>>) root.get("constants")) {
                for (String path : paths(String.valueOf(r.get("constant")))) {
                    symbols.put(prefix + path, rule(r, path));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** {@code hashlib.(md5|sha1)} stands for one path for each combination. */
    static List<String> paths(String pattern) {
        int open = pattern.indexOf('(');
        while (open >= 0 && pattern.startsWith("()", open)) {
            open = pattern.indexOf('(', open + 2);
        }
        if (open < 0) {
            return List.of(pattern);
        }
        int close = pattern.indexOf(')', open);
        List<String> all = new ArrayList<>();
        for (String option : pattern.substring(open + 1, close).split("\\|", -1)) {
            all.addAll(paths(pattern.substring(0, open) + option + pattern.substring(close + 1)));
        }
        return all;
    }

    private static Rule rule(Map<String, Object> r, String path) {
        String plain = path.replace("()", "");
        String value = (String) r.get("value");
        if ("$name".equals(value)) {
            value = plain.substring(plain.lastIndexOf('.') + 1);
        } else if ("$owner".equals(value)) { // the algorithm is one step further up, as in Crypto.Hash.MD5.new
            String owner = plain.substring(0, plain.lastIndexOf('.'));
            value = owner.substring(owner.lastIndexOf('.') + 1);
        }
        return new Rule((String) r.get("id"), (String) r.get("scheme"), value, places(r, "name"), text(r.get("default")),
                (String) r.get("template"), places(r, "size"), places(r, "curve"), places(r, "mode"), places(r, "digest"),
                r.containsKey("part"), "silent".equals(r.get("part")), Boolean.TRUE.equals(r.get("quiet")), places(r, "when"), (String) r.get("is"), places(r, "uses"));
    }

    private static String text(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static List<String> places(Map<String, Object> r, String key) {
        Object o = r.get(key);
        return o == null ? List.of() : List.of(String.valueOf(o).split("\\|"));
    }

    /**
     * Rules for a call. An object that is set up in a chain of calls, such as {@code new SignJWT(x).setIssuedAt()}, stays
     * the same object, so the calls in between do not matter.
     */
    List<Rule> call(String path) {
        List<Rule> exact = calls.get(path);
        int first = path.indexOf("()");
        int last = path.lastIndexOf("().");
        if (exact == null && first >= 0 && last > first) {
            exact = calls.get(path.substring(0, first) + path.substring(last));
        }
        return exact != null ? exact : List.of();
    }

    List<Rule> anywhere(String method) {
        return anywhere.getOrDefault(method, List.of());
    }

    /** What a constant, or a function that is passed on without being called, stands for. */
    Rule symbol(String path) {
        Rule exact = symbols.get(path);
        if (exact != null) {
            return exact;
        }
        List<Rule> call = calls.getOrDefault(path, List.of());
        return !call.isEmpty() && call.getFirst().value != null && call.getFirst().name.isEmpty() ? call.getFirst() : null;
    }

    String shown(String path) {
        return path.startsWith(prefix) ? path.substring(prefix.length()) : path;
    }

    Set<String> paths() {
        Set<String> all = new HashSet<>(calls.keySet());
        all.addAll(symbols.keySet());
        return all;
    }
}
