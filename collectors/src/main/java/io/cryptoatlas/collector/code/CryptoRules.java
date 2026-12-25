package io.cryptoatlas.collector.code;

import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.AlgorithmNames;
import io.cryptoatlas.core.algorithm.Primitive;
import io.cryptoatlas.core.algorithm.WireNames;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/** The rules that say which library calls, constructors and constants are cryptography. */
public final class CryptoRules {

    /**
     * @param arg      argument index, {@code -1} for the last one, or null when {@code value} is fixed
     * @param template how to write the name when the argument is an object that has a rule of its own: {@code "{}/GCM/NoPadding"}
     */
    public record Rule(String id, String scheme, Integer arg, String value, String template, boolean textOnly) {

        public Rule(String id, String scheme, Integer arg, String value, boolean textOnly) {
            this(id, scheme, arg, value, null, textOnly);
        }
    }

    private final Map<String, Rule> calls = new HashMap<>();
    private final Map<String, Rule> constructors = new HashMap<>();
    private final Map<String, Rule> symbols = new HashMap<>();
    private final Map<String, String> constants = new HashMap<>();
    private final Set<String> types = new HashSet<>();

    @SuppressWarnings("unchecked")
    public CryptoRules(InputStream yaml) {
        Map<String, Object> root = new Yaml().load(yaml);
        for (Map<String, Object> r : (List<Map<String, Object>>) root.get("calls")) {
            for (String method : ((String) r.get("method")).split("\\|")) {
                String value = "$method".equals(r.get("value")) ? method : (String) r.get("value");
                calls.put(r.get("type") + "." + method, rule(r, value));
            }
            types.add((String) r.get("type"));
        }
        for (Map<String, Object> r : (List<Map<String, Object>>) root.get("constructors")) {
            if (r.containsKey("package")) {
                ((Map<String, String>) r.get("values")).forEach((type, value) ->
                        constructors.put(r.get("package") + "." + type, rule(r, value)));
            } else if (r.containsKey("names")) {
                ((Map<String, String>) r.get("names")).forEach((types, value) -> {
                    String prefix = types.substring(0, types.indexOf('('));
                    for (String type : types.substring(prefix.length() + 1, types.length() - 1).split("\\|")) {
                        constructors.put(prefix + type, rule(r, value));
                    }
                });
            } else if (r.containsKey("types")) {
                ((Map<String, String>) r.get("types")).forEach((type, template) -> constructors.put(type, new Rule((String) r.get("id"),
                        (String) r.get("scheme"), (Integer) r.get("arg"), null, template, false)));
            } else {
                constructors.put((String) r.get("type"), rule(r, (String) r.get("value")));
            }
        }
        types.addAll(constructors.keySet());
        for (Map<String, Object> r : (List<Map<String, Object>>) root.get("symbols")) {
            types.add((String) r.get("type"));
            Map<String, String> values = (Map<String, String>) r.get("values");
            if (values == null) {
                symbols.put((String) r.get("type"), rule(r, null));
            } else {
                values.forEach((name, value) -> symbols.put(r.get("type") + "." + name, rule(r, value)));
            }
        }
        ((Map<String, Map<String, String>>) root.get("constants")).forEach((type, values) ->
                values.forEach((name, value) -> constants.put(type + "." + name, value)));
    }

    private static Rule rule(Map<String, Object> r, String value) {
        Object arg = r.get("arg");
        return new Rule((String) r.get("id"), (String) r.get("scheme"),
                arg == null ? null : arg.equals("last") ? -1 : (Integer) arg, value, (String) r.get("template"), Boolean.TRUE.equals(r.get("textOnly")));
    }

    public Rule call(String owner, String method) {
        return calls.get(owner + "." + method);
    }

    public Rule constructor(String type) {
        return constructors.get(type);
    }

    /** A rule for a library constant; {@code value} is the name to read. Null when the constant is not crypto. */
    public Rule symbol(String owner, String name) {
        Rule exact = symbols.get(owner + "." + name);
        if (exact != null) {
            return exact;
        }
        Rule all = symbols.get(owner);
        boolean known = all != null && read(all.scheme, name).stream().noneMatch(a -> a.primitive() == Primitive.UNKNOWN);
        return known ? new Rule(all.id, all.scheme, null, name, false) : null;
    }

    public Map<String, String> constants() {
        return constants;
    }

    /** Every library type a rule names. Used to resolve wildcard imports when a library is not on the classpath. */
    public Set<String> types() {
        return types;
    }

    /** Reads an algorithm name. A TLS cipher suite holds several algorithms; everything else holds one. */
    public static List<Algorithm> read(String scheme, String name) {
        return switch (scheme) {
            case "cipher" -> List.of(AlgorithmNames.cipher(name));
            case "keyPair" -> List.of(AlgorithmNames.keyPair(name));
            case "secretKey" -> List.of(AlgorithmNames.secretKey(name));
            case "secretKeyFactory" -> List.of(AlgorithmNames.secretKeyFactory(name));
            case "signature" -> List.of(AlgorithmNames.signature(name));
            case "digest" -> List.of(AlgorithmNames.digest(name));
            case "mac" -> List.of(AlgorithmNames.mac(name));
            case "keyAgreement" -> List.of(AlgorithmNames.keyAgreement(name));
            case "kem" -> List.of(AlgorithmNames.kem(name));
            case "kdf" -> List.of(AlgorithmNames.kdf(name));
            case "random" -> List.of(AlgorithmNames.random(name));
            case "jose" -> List.of(AlgorithmNames.jose(name));
            case "protocol" -> List.of(AlgorithmNames.protocol(name));
            case "password" -> List.of(Algorithm.of(name, Primitive.KDF));
            case "publicKey" -> List.of(name.equals("ECIES") ? AlgorithmNames.cipher(name) : AlgorithmNames.keyPair(name));
            case "tlsGroup" -> List.of(WireNames.tlsGroup(name));
            case "parameters" -> List.of(parameters(name));
            case "service" -> List.of(service(name));
            case "xmlUri" -> List.of(xmlUri(name));
            case "cipherSuite" -> {
                List<Algorithm> parts = new ArrayList<>(AlgorithmNames.cipherSuite(name).values());
                yield parts.isEmpty() ? List.of(AlgorithmNames.unknown(name)) : parts;
            }
            default -> throw new IllegalArgumentException("Unknown naming scheme: " + scheme);
        };
    }

    /** A provider service can be of any kind, so try each naming scheme in turn. */
    public static Algorithm service(String name) {
        return Stream.<Function<String, Algorithm>>of(AlgorithmNames::digest, AlgorithmNames::mac, AlgorithmNames::signature,
                        CryptoRules::parameters, AlgorithmNames::kem)
                .map(read -> read.apply(name)).filter(a -> a.primitive() != Primitive.UNKNOWN)
                .findFirst().orElse(AlgorithmNames.unknown(name));
    }

    /** XML signature identifiers, such as {@code http://www.w3.org/2001/04/xmldsig-more#rsa-sha256}. */
    private static Algorithm xmlUri(String uri) {
        String name = uri.substring(uri.indexOf('#') + 1).toLowerCase(Locale.ROOT);
        String[] parts = name.split("-");
        if (parts.length == 1) {
            return AlgorithmNames.digest(name);
        }
        return parts[0].equals("hmac") ? AlgorithmNames.mac("Hmac" + parts[1]) : AlgorithmNames.signature(parts[1] + "with" + parts[0]);
    }

    private static Algorithm parameters(String name) {
        Algorithm pair = AlgorithmNames.keyPair(name);
        return pair.primitive() != Primitive.UNKNOWN ? pair : AlgorithmNames.secretKey(name);
    }
}
