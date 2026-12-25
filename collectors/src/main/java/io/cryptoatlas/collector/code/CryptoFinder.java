package io.cryptoatlas.collector.code;

import io.cryptoatlas.collector.code.CodeUnit.Method;
import io.cryptoatlas.collector.code.CryptoRules.Rule;
import io.cryptoatlas.collector.code.Evaluator.Const;
import io.cryptoatlas.collector.code.Evaluator.Items;
import io.cryptoatlas.collector.code.Evaluator.Made;
import io.cryptoatlas.collector.code.Evaluator.Result;
import io.cryptoatlas.collector.code.Evaluator.Symbol;
import io.cryptoatlas.collector.code.Evaluator.Traced;
import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.AlgorithmNames;
import io.cryptoatlas.core.algorithm.Primitive;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.EvidenceLevel;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.Resolution;
import io.cryptoatlas.core.model.Step;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Applies the rules to a lowered project and turns each match into findings. */
public final class CryptoFinder {

    private static final String KEY_PAIR_GENERATOR = "java.security.KeyPairGenerator";
    private static final String EC_SPEC = "java.security.spec.ECGenParameterSpec";
    private static final String NAMED_SPEC = "java.security.spec.NamedParameterSpec";
    private static final Set<String> SIZED = Set.of(KEY_PAIR_GENERATOR, "javax.crypto.KeyGenerator",
            "java.security.AlgorithmParameterGenerator", "java.security.AlgorithmParameters");

    /** A key size, or a named curve or parameter set. */
    private record Size(Integer bits, String named) {
    }

    private record Match(Rule rule, String api, Expr site, Method method, boolean typed) {
    }

    private final Project project;
    private final CryptoRules rules;
    private final Evaluator evaluator;
    private final Map<Expr, Set<Size>> sizes = new IdentityHashMap<>();
    private final Set<Expr> usedSpecs = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<Finding> findings = new ArrayList<>();
    private final Map<String, Integer> repeats = new HashMap<>();

    private final Predicate<Method> included;

    public CryptoFinder(Project project, CryptoRules rules) {
        this(project, rules, m -> true);
    }

    /** @param included methods to report on; the others are still used to trace values */
    public CryptoFinder(Project project, CryptoRules rules, Predicate<Method> included) {
        this.included = included;
        this.project = project;
        this.rules = rules;
        this.evaluator = new Evaluator(project, rules.constants());
    }

    public List<Finding> find() {
        forEachSite(this::collectSize);
        forEachSite(this::match);
        findings.sort(Comparator.comparing((Finding f) -> f.location().path()).thenComparingInt(f -> f.location().line()));
        return findings;
    }

    private interface SiteVisitor {
        void visit(Expr site, Method method);
    }

    private void forEachSite(SiteVisitor visitor) {
        for (CodeUnit unit : project.units()) {
            for (Method method : unit.methods) {
                if (!included.test(method)) {
                    continue;
                }
                for (Expr site : method.sites) {
                    visitor.visit(site, method);
                }
            }
        }
    }

    // ---------------------------------------------------------------- key sizes and curves

    /** Matches {@code generator.initialize(...)} to the {@code getInstance} call that made the generator. */
    private void collectSize(Expr site, Method method) {
        if (!(site instanceof Expr.Call c) || c.owner() == null || !SIZED.contains(c.owner()) || c.target() == null || c.args().isEmpty()
                || !(c.name().equals("initialize") || c.name().equals("init"))) {
            return;
        }
        Set<Size> found = new LinkedHashSet<>();
        for (Traced t : evaluator.evaluate(c.args().getFirst(), method).values()) {
            switch (t.value()) {
                case Const(Integer bits) -> found.add(new Size(bits, null));
                case Symbol s when s.owner().equals(NAMED_SPEC) -> found.add(new Size(null, s.name().replace('_', '-')));
                case Made(Expr.New spec, Evaluator.Frame frame) -> {
                    usedSpecs.add(spec);
                    found.addAll(specSize(spec, frame.method()));
                }
                default -> {
                }
            }
        }
        for (Traced generator : evaluator.evaluate(c.target(), method).values()) {
            if (generator.value() instanceof Made(Expr.Call factory, Evaluator.Frame frame)) {
                sizes.computeIfAbsent(factory, k -> new LinkedHashSet<>()).addAll(found);
            }
        }
    }

    private Set<Size> specSize(Expr.New spec, Method method) {
        Set<Size> found = new LinkedHashSet<>();
        if (spec.args().isEmpty() || spec.type() == null || !spec.type().startsWith("java.security.spec.")
                && !spec.type().startsWith("javax.crypto.spec.")) {
            return found;
        }
        for (Traced t : evaluator.evaluate(spec.args().getFirst(), method).values()) {
            if (t.value() instanceof Const(String name)) {
                found.add(new Size(null, name));
            } else if (t.value() instanceof Const(Integer bits)) {
                found.add(new Size(bits, null));
            }
        }
        return found;
    }

    private static Algorithm sized(Algorithm a, Size size) {
        switch (a.family()) {
            case "EC", "ECDSA", "ECDH", "EdDSA" -> {
                if (a.curve() != null) {
                    return null;
                }
                String curve = size.named != null ? AlgorithmNames.curve(size.named)
                        : switch (size.bits) {
                    case 192, 224, 256, 384, 521 -> "P-" + size.bits;
                    default -> null;
                };
                boolean fits = curve != null && curve.matches(".*[A-Za-z].*") && !curve.startsWith("ML-") && AlgorithmNames.curveBits(curve) != null;
                return fits ? a.withCurve(curve).withKeyBits(AlgorithmNames.curveBits(curve)) : null;
            }
            case "RSA", "RSASSA-PSS", "RSASSA-PKCS1", "DSA", "FFDH", "ElGamal" -> {
                return size.bits != null && size.bits >= 512 ? a.withKeyBits(size.bits) : null;
            }
            case "ML-KEM", "ML-DSA" -> {
                return size.named != null && size.named.startsWith(a.family() + "-")
                        ? a.withKeyBits(Integer.valueOf(size.named.substring(7))) : null;
            }
            default -> {
                return size.bits != null && size.bits >= 40 && size.bits <= 512 ? a.withKeyBits(size.bits) : null;
            }
        }
    }

    // ---------------------------------------------------------------- matching

    private void match(Expr site, Method method) {
        switch (site) {
            case Expr.Call c -> {
                Rule rule = rules.call(c.owner(), c.name());
                if (rule != null && isLibrary(c.owner(), method)) {
                    report(new Match(rule, c.owner() + "." + c.name(), c, method, c.typed()), c.args());
                }
            }
            case Expr.New n -> {
                Rule rule = rules.constructor(n.type());
                if (rule != null && isLibrary(n.type(), method)) {
                    report(new Match(rule, "new " + n.type(), n, method, n.typed()), n.args());
                } else if (EC_SPEC.equals(n.type()) && !usedSpecs.contains(n)) {
                    report(new Match(new Rule("jca-curve", "tlsGroup", 0, null, false), "new " + n.type(), n, method, n.typed()), n.args());
                }
            }
            case Expr.Field f -> {
                Rule rule = f.owner() == null || !isLibrary(f.owner(), method) ? null : rules.symbol(f.owner(), f.name());
                if (rule != null) {
                    report(new Match(rule, f.owner() + "." + f.name(), f, method, f.typed()), List.of());
                }
            }
            default -> {
            }
        }
    }

    /** A crypto library's calls to its own classes are not uses of that library. */
    private boolean isLibrary(String type, Method from) {
        CodeUnit unit = project.unit(type);
        return unit == null || !unit.origin.equals(from.owner.origin);
    }

    private void report(Match match, List<Expr> args) {
        Rule rule = match.rule;
        if (rule.value() != null) {
            CryptoRules.read(rule.scheme(), rule.value()).forEach(a ->
                    add(match, a, rule.value(), Resolution.RESOLVED, List.of(), false));
            return;
        }
        int index = rule.arg() < 0 ? args.size() - 1 : rule.arg();
        if (index < 0 || index >= args.size()) {
            return; // an overload that takes no algorithm name
        }
        Result result = evaluator.evaluate(args.get(index), match.method);
        if (rule.template() != null) {
            wrapped(match, result);
            return;
        }
        List<Traced> names = new ArrayList<>();
        boolean open = flatten(result, names) || result.open();
        names.removeIf(t -> String.valueOf(((Const) t.value()).value()).isBlank()); // a placeholder, not an algorithm
        if (names.isEmpty() && rule.textOnly()) {
            return;
        }
        if (names.isEmpty()) {
            String why = result.why() != null ? result.why() : "an object this version cannot read";
            add(match, AlgorithmNames.unknown(null), null, Resolution.UNRESOLVED,
                    List.of(new Step("depends on " + why, location(match))), false);
            return;
        }
        // Value tracking can carry a name to a call that would reject it, such as an HMAC name to a cipher. When
        // other names at the same call do make sense, leave the impossible ones out and stop claiming certainty.
        List<Traced> possible = names.stream().filter(t -> isKnown(rule, t)).toList();
        if (!possible.isEmpty() && possible.size() < names.size()) {
            names = possible;
            open = true;
        }
        Set<Algorithm> seen = new LinkedHashSet<>();
        for (Traced t : names) {
            String name = String.valueOf(((Const) t.value()).value());
            for (Algorithm a : CryptoRules.read(rule.scheme(), name)) {
                for (Algorithm exact : withSizes(a, match.site)) {
                    if (seen.add(exact)) {
                        add(match, exact, name, open ? Resolution.PARTIAL : Resolution.RESOLVED, t.trail(), t.test());
                    }
                }
            }
        }
    }

    /**
     * A class that works on another crypto object, such as {@code new GCMBlockCipher(engine)}. The object is reported
     * where it is made. This adds the combination, and stays quiet when the object is not known.
     */
    private void wrapped(Match match, Result result) {
        Set<String> seen = new LinkedHashSet<>();
        for (Traced t : result.values()) {
            Rule inner = !(t.value() instanceof Made(Expr by, Evaluator.Frame frame)) ? null : switch (by) {
                case Expr.New n -> rules.constructor(n.type());
                case Expr.Call c -> rules.call(c.owner(), c.name());
                default -> null;
            };
            if (inner != null && inner.value() != null && seen.add(inner.value())) {
                String name = match.rule.template().replace("{}", inner.value());
                CryptoRules.read(match.rule.scheme(), name).stream().filter(a -> a.primitive() != Primitive.UNKNOWN).forEach(a ->
                        add(match, a, name, result.open() ? Resolution.PARTIAL : Resolution.RESOLVED, t.trail(), t.test()));
            }
        }
    }

    private static boolean isKnown(Rule rule, Traced name) {
        return CryptoRules.read(rule.scheme(), String.valueOf(((Const) name.value()).value())).stream()
                .noneMatch(a -> a.primitive() == Primitive.UNKNOWN);
    }

    /** Collects text values, looking inside arrays and lists. Returns true if anything was left unknown. */
    private static boolean flatten(Result result, List<Traced> names) {
        boolean open = result.open();
        for (Traced t : result.values()) {
            switch (t.value()) {
                case Const c -> names.add(t);
                case Items items -> {
                    for (Result element : items.elements()) {
                        List<Traced> inner = new ArrayList<>();
                        open |= flatten(element, inner);
                        inner.forEach(i -> names.add(new Traced(i.value(), i.trail().isEmpty() ? t.trail() : i.trail(), i.test() || t.test())));
                    }
                }
                default -> open = true;
            }
        }
        return open;
    }

    private List<Algorithm> withSizes(Algorithm a, Expr site) {
        List<Algorithm> out = new ArrayList<>();
        for (Size size : sizes.getOrDefault(site, Set.of())) {
            Algorithm exact = sized(a, size);
            if (exact != null) {
                out.add(exact);
            }
        }
        return out.isEmpty() ? List.of(a) : out;
    }

    private void add(Match match, Algorithm algorithm, String raw, Resolution resolution, List<Step> trail, boolean testOnly) {
        Location location = location(match);
        String key = location.path() + location.symbol() + match.api + raw;
        int repeat = repeats.merge(key, 1, Integer::sum);
        CodeContext context = match.method.owner.test || testOnly ? CodeContext.TEST : CodeContext.PRODUCTION;
        findings.add(new Finding(Finding.identity(location, match.api, raw, repeat), match.rule.id(), match.api, algorithm,
                raw, resolution, EvidenceLevel.DECLARED, context, location, match.typed, trail));
    }

    private static Location location(Match match) {
        return new Location(match.method.owner.path, match.site.line(), match.method.symbol());
    }
}
