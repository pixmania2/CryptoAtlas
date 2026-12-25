package io.cryptoatlas.collector.script;

import io.cryptoatlas.collector.code.CodeUnit;
import io.cryptoatlas.collector.code.CodeUnit.Method;
import io.cryptoatlas.collector.code.CryptoRules;
import io.cryptoatlas.collector.code.Evaluator;
import io.cryptoatlas.collector.code.Evaluator.Const;
import io.cryptoatlas.collector.code.Evaluator.Entries;
import io.cryptoatlas.collector.code.Evaluator.Frame;
import io.cryptoatlas.collector.code.Evaluator.Items;
import io.cryptoatlas.collector.code.Evaluator.Made;
import io.cryptoatlas.collector.code.Evaluator.Result;
import io.cryptoatlas.collector.code.Evaluator.Symbol;
import io.cryptoatlas.collector.code.Evaluator.Traced;
import io.cryptoatlas.collector.code.Expr;
import io.cryptoatlas.collector.code.Project;
import io.cryptoatlas.collector.script.ScriptRules.Rule;
import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.AlgorithmNames;
import io.cryptoatlas.core.algorithm.Primitive;
import io.cryptoatlas.core.algorithm.ScriptNames;
import io.cryptoatlas.core.algorithm.WireNames;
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
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Applies one language's rules to its files and turns each match into findings. */
final class ScriptFinder {

    /** A name found in the code, and how it got to the call. */
    private record Name(String text, List<Step> trail, boolean test) {
    }

    /** @param present false when the call does not give this argument at all */
    private record Look(List<Name> names, boolean open, String why, boolean present) {
        static final Look ABSENT = new Look(List.of(), false, null, false);
    }

    private record Match(Rule rule, String path, Expr site, List<Expr> args, Method method, boolean typed) {
    }

    private final Project project;
    private final ScriptRules rules;
    private final String prefix;
    private final Evaluator evaluator;
    /** Calls and constants that only describe another call that has been reported. */
    private final Set<Expr> used = Collections.newSetFromMap(new IdentityHashMap<>());
    /** Constants that reached a call from another place, such as a hash given to a function that uses it. */
    private final Set<String> passed = new HashSet<>();
    private final List<Finding> findings = new ArrayList<>();
    private final Map<String, Integer> repeats = new HashMap<>();

    ScriptFinder(Project project, ScriptRules rules, String prefix) {
        this.project = project;
        this.rules = rules;
        this.prefix = prefix;
        this.evaluator = new Evaluator(project, Map.of());
    }

    List<Finding> find() {
        List<Match> matches = new ArrayList<>();
        for (CodeUnit unit : project.units()) {
            for (Method method : unit.methods) {
                method.sites.forEach(site -> matches.addAll(matches(site, method)));
            }
        }
        matches.stream().filter(m -> !m.rule.part()).forEach(this::report);
        matches.stream().filter(m -> m.rule.silent()).forEach(m -> look(m.rule.name(), m.args, m.method, null)); // marks what they use
        // A part can belong to another part, as a hash does to a padding, so the outer ones go first.
        matches.stream().filter(m -> m.rule.part() && !m.rule.silent() && !m.rule.name().isEmpty()).forEach(m -> {
            if (!used.contains(m.site)) {
                report(m);
            }
        });
        matches.stream().filter(m -> m.rule.part() && !m.rule.silent() && m.rule.name().isEmpty()).forEach(m -> {
            if (!used.contains(m.site) && !(m.site instanceof Expr.Field && passed.contains(place(m.path, location(m))))) {
                report(m);
            }
        });
        findings.sort(Comparator.comparing((Finding f) -> f.location().path()).thenComparingInt(f -> f.location().line()));
        return findings;
    }

    private static String place(String path, Location location) {
        return path + "@" + location.path() + ":" + location.line();
    }

    private static String join(String owner, String name) {
        return name.isEmpty() ? owner : owner + "." + name;
    }

    private boolean isLibrary(String owner) {
        return owner != null && owner.startsWith(prefix) && !owner.startsWith(prefix + "/");
    }

    private List<Match> matches(Expr site, Method method) {
        String path = path(site);
        List<Expr> args = switch (site) {
            case Expr.Call c -> c.args();
            case Expr.New n -> n.args();
            default -> List.of();
        };
        if (site instanceof Expr.Field) {
            Rule rule = path == null ? null : rules.symbol(path);
            if (rule == null) {
                return List.of();
            }
            Rule mention = new Rule(rule.id(), rule.scheme(), rule.value(), List.of(), null, null, List.of(), List.of(), List.of(), List.of(),
                    true, rule.silent(), false, List.of(), null, List.of());
            return List.of(new Match(mention, path, site, args, method, true));
        }
        List<Rule> found = path == null ? List.of() : rules.call(path);
        boolean typed = !found.isEmpty();
        if (found.isEmpty() && site instanceof Expr.Call c && (c.owner() == null || path != null)) {
            found = rules.anywhere(c.name());
        }
        String shown = path != null ? path : site instanceof Expr.Call c ? c.name() : "";
        return found.stream().filter(r -> r.when().isEmpty() || holds(r, args, method))
                .map(r -> new Match(r, shown, site, args, method, typed)).toList();
    }

    /** The library path of a call, constructor or constant; null for anything of the project's own. */
    private String path(Expr site) {
        return switch (site) {
            case Expr.Call c when isLibrary(c.owner()) -> join(c.owner(), c.name());
            case Expr.New n when isLibrary(n.type()) -> n.type();
            case Expr.Field f when isLibrary(f.owner()) -> join(f.owner(), f.name());
            default -> null;
        };
    }

    private boolean holds(Rule rule, List<Expr> args, Method method) {
        for (String place : rule.when()) {
            Expr arg = argument(place.split("\\.")[0], args);
            if (arg != null && evaluator.evaluate(arg, method).values().stream().anyMatch(t -> {
                String path = t.value() instanceof Made m ? path(m.by()) : t.value() instanceof Symbol(String owner, String name) ? join(owner, name) : null;
                return path != null && path.startsWith(prefix + rule.is());
            })) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- reading arguments

    private static Expr argument(String place, List<Expr> args) {
        if (Character.isDigit(place.charAt(0))) {
            int i = Integer.parseInt(place);
            return i < args.size() && !(args.get(i) instanceof Expr.Named) ? args.get(i) : null;
        }
        for (Expr a : args) {
            if (a instanceof Expr.Named n && n.name().equals(place)) {
                return n;
            }
        }
        return null;
    }

    private Look look(List<String> places, List<Expr> args, Method method, Frame frame) {
        for (String place : places) {
            String[] steps = place.split("\\.");
            Expr arg = argument(steps[0], args);
            int from = 1;
            if (arg == null && !Character.isDigit(steps[0].charAt(0))) {
                arg = argument("**", args); // f(**options)
                from = 0;
            }
            if (arg == null) {
                continue;
            }
            Result found = frame == null ? evaluator.evaluate(arg, method) : evaluator.evaluate(arg, frame);
            for (int i = from; i < steps.length; i++) {
                found = inside(found, steps[i]);
            }
            if (found.values().isEmpty() && !found.open()) {
                continue; // undefined, None or an object without this member
            }
            List<Name> names = new ArrayList<>();
            boolean open = read(found, names) || found.open();
            names.removeIf(n -> n.text.isBlank());
            if (!names.isEmpty()) {
                use(arg);
            }
            return new Look(names, open, found.why(), true);
        }
        return Look.ABSENT;
    }

    private static Result inside(Result object, String name) {
        Result all = Result.NOTHING;
        for (Traced t : object.values()) {
            switch (t.value()) {
                case Entries e -> {
                    Result member = Evaluator.member(e, name);
                    all = all.or(new Result(member.values().stream().map(v -> new Traced(v.value(), join(v.trail(), t.trail()), v.test() || t.test()))
                            .toList(), member.open(), member.why()));
                }
                case Const c -> {
                }
                default -> all = all.opened("an object this version cannot read");
            }
        }
        return object.open() ? all.opened(object.why()) : all;
    }

    /** Collects the names that values stand for. Returns true if anything was left unknown. */
    private boolean read(Result result, List<Name> names) {
        boolean open = result.open();
        for (Traced t : result.values()) {
            switch (t.value()) {
                case Const c -> names.add(new Name(String.valueOf(c.value()), t.trail(), t.test()));
                case Items items -> {
                    for (Result element : items.elements()) {
                        List<Name> inner = new ArrayList<>();
                        open |= read(element, inner);
                        inner.forEach(i -> names.add(new Name(i.text, i.trail.isEmpty() ? t.trail() : i.trail, i.test || t.test())));
                    }
                }
                case Symbol(String owner, String name) -> {
                    Rule rule = isLibrary(owner) ? rules.symbol(join(owner, name)) : null;
                    if (rule == null) {
                        open = true;
                    } else {
                        names.add(new Name(rule.value(), t.trail(), t.test()));
                        t.trail().forEach(s -> passed.add(place(join(owner, name), s.location())));
                    }
                }
                case Made m -> {
                    List<Name> inner = named(m);
                    if (inner.isEmpty()) {
                        open = true;
                    } else {
                        used.add(m.by());
                        inner.forEach(i -> names.add(new Name(i.text, join(t.trail(), i.trail), i.test || t.test())));
                    }
                }
                default -> open = true;
            }
        }
        return open;
    }

    private static List<Step> join(List<Step> a, List<Step> b) {
        List<Step> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }

    /** The algorithm that a library object was made for, as in {@code hmac.new(key, text, SHA256)}. */
    private List<Name> named(Made made) {
        String path = path(made.by());
        List<Rule> found = path == null ? List.of() : rules.call(path);
        if (found.isEmpty()) {
            return List.of();
        }
        Rule rule = found.getFirst();
        List<Expr> args = made.by() instanceof Expr.Call c ? c.args() : ((Expr.New) made.by()).args();
        if (rule.value() != null) {
            look(rule.uses(), args, made.frame().method(), made.frame()); // its own details are not findings of their own
            return List.of(new Name(rule.value(), List.of(), false));
        }
        return look(rule.name(), args, made.frame().method(), made.frame()).names;
    }

    private void use(Expr e) {
        switch (e) {
            case Expr.Field f -> used.add(f);
            case Expr.Named n -> use(n.value());
            case Expr.Dict d -> d.members().forEach(m -> use(m.value()));
            case Expr.ArrayOf a -> a.elements().forEach(this::use);
            case Expr.Choice c -> c.cases().forEach(k -> use(k.value()));
            default -> {
            }
        }
    }

    // ---------------------------------------------------------------- reporting

    private void report(Match match) {
        Rule rule = match.rule;
        Look names;
        if (rule.value() != null) {
            names = new Look(List.of(new Name(rule.value(), List.of(), false)), false, null, true);
        } else {
            names = look(rule.name(), match.args, match.method, null);
            if (!names.present && rule.initial() != null) {
                names = new Look(List.of(new Name(rule.initial(), List.of(new Step("the library's own default", location(match))), false)), false, null, true);
            }
        }
        if (!names.present) {
            return;
        }
        if (names.names.isEmpty()) {
            if (!rule.quiet()) {
                String why = names.why != null ? names.why : "an object this version cannot read";
                List<Step> trail = List.of(new Step("depends on " + why, location(match)));
                // hmac.new(key, text, chosen) is an HMAC, whatever the hash turns out to be
                Algorithm kind = rule.template() == null ? AlgorithmNames.unknown(null) : algorithms(rule, "").getFirst().withDigest(null);
                boolean known = kind.primitive() != Primitive.UNKNOWN;
                add(match, kind, null, known ? Resolution.PARTIAL : Resolution.UNRESOLVED, trail, false);
            }
            return;
        }
        List<Name> all = names.names;
        boolean open = names.open;
        List<Name> possible = all.stream().filter(n -> algorithms(rule, n.text).stream().noneMatch(a -> a.primitive() == Primitive.UNKNOWN)).toList();
        if (!possible.isEmpty() && possible.size() < all.size()) {
            all = possible; // a value that this call would reject did not really come from here
            open = true;
        }
        if (possible.isEmpty() && rule.quiet()) {
            return;
        }
        Look modes = look(rule.mode(), match.args, match.method, null);
        Look digests = look(rule.digest(), match.args, match.method, null);
        Look sizes = look(rule.size(), match.args, match.method, null);
        Look curves = look(rule.curve(), match.args, match.method, null);
        open |= modes.open || digests.open;
        Set<Algorithm> seen = new LinkedHashSet<>();
        for (Name n : all) {
            for (Algorithm plain : algorithms(rule, n.text)) {
                for (Algorithm a : with(with(with(with(List.of(plain), modes, ScriptFinder::mode), digests, ScriptFinder::digest), sizes, ScriptFinder::size),
                        curves, ScriptFinder::curve)) {
                    if (seen.add(a)) {
                        add(match, a, n.text, open ? Resolution.PARTIAL : Resolution.RESOLVED, trail(n, modes, digests, sizes, curves), n.test);
                    }
                }
            }
        }
    }

    /** The way the name took. When the call names it directly, the way its other details took says more. */
    private static List<Step> trail(Name name, Look... details) {
        List<Step> all = new ArrayList<>(name.trail);
        for (Look d : details) {
            if (d.names.size() == 1) {
                d.names.getFirst().trail.stream().filter(s -> !all.contains(s)).forEach(all::add);
            }
        }
        return all;
    }

    private interface Detail {
        Algorithm apply(Algorithm a, String text);
    }

    private static List<Algorithm> with(List<Algorithm> algorithms, Look details, Detail detail) {
        if (details.names.isEmpty()) {
            return algorithms;
        }
        List<Algorithm> all = new ArrayList<>();
        for (Algorithm a : algorithms) {
            details.names.stream().map(n -> detail.apply(a, n.text)).filter(Objects::nonNull).distinct().forEach(all::add);
        }
        return all.isEmpty() ? algorithms : all;
    }

    private static Algorithm mode(Algorithm a, String text) {
        Algorithm full = AlgorithmNames.cipher("AES/" + text.toUpperCase(Locale.ROOT).replaceFirst("^(MODE_|OPENPGP)", "").replaceFirst("^CFB\\d*$", "CFB") + "/NoPadding");
        boolean stream = a.primitive() == Primitive.STREAM_CIPHER || a.family().equals("RSA");
        return stream || full.mode() == null ? a : new Algorithm(a.family(), full.mode().matches("gcm|ccm|eax|siv|ocb") ? Primitive.AUTHENTICATED_ENCRYPTION
                : a.primitive(), a.digest(), a.keyBits(), a.curve(), full.mode(), null);
    }

    private static Algorithm digest(Algorithm a, String text) {
        Algorithm hash = ScriptNames.openSslDigest(text);
        return hash.primitive() == Primitive.UNKNOWN || a.primitive() == Primitive.HASH ? a : a.withDigest(hash.displayName());
    }

    private static Algorithm size(Algorithm a, String text) {
        if (!text.matches("\\d{2,5}") || a.primitive() == Primitive.HASH || a.family().matches("EdDSA|ML-.*")) {
            return a;
        }
        int bits = Integer.parseInt(text);
        boolean elliptic = a.family().matches("EC|ECDSA|ECDH");
        return bits < 40 || elliptic ? a : a.withKeyBits(bits);
    }

    private static Algorithm curve(Algorithm a, String text) {
        String curve = AlgorithmNames.curve(text);
        return a.curve() != null || !a.family().matches("EC|ECDSA|ECDH|ECIES|EdDSA") ? a
                : a.withCurve(curve).withKeyBits(AlgorithmNames.curveBits(curve));
    }

    private static List<Algorithm> algorithms(Rule rule, String name) {
        String text = rule.template() == null ? name : rule.template().replace("{}", name);
        return switch (rule.scheme()) {
            case "openSslCipher" -> List.of(ScriptNames.openSslCipher(text));
            case "openSslDigest" -> List.of(ScriptNames.openSslDigest(text));
            case "openSslSignature" -> List.of(ScriptNames.openSslSignature(text));
            case "nodeKey" -> List.of(ScriptNames.nodeKey(text));
            case "webCrypto" -> List.of(ScriptNames.webCrypto(text));
            case "cipherList" -> {
                List<Algorithm> parts = ScriptNames.cipherList(text);
                yield parts.isEmpty() ? List.of(AlgorithmNames.unknown(name)) : parts;
            }
            case "groupList" -> WireNames.list(text).stream().filter(g -> !g.equals("auto"))
                    .map(WireNames::tlsGroup).toList();
            case "sslVersion" -> List.of(ScriptNames.protocol(text));
            case "ssh" -> List.of(WireNames.ssh(text));
            case "rsaSignature" -> List.of(Algorithm.of(text.equals("PSS") ? "RSASSA-PSS" : "RSASSA-PKCS1", Primitive.SIGNATURE));
            case "rsaEncryption" -> List.of(AlgorithmNames.cipher(text.equals("OAEP") ? "RSA/ECB/OAEPPadding" : text.equals("NONE") ? "RSA/ECB/NoPadding" : "RSA"));
            case "blockCipher" -> List.of(blockCipher(text));
            case "pyCipher" -> List.of(blockCipher(switch (text) {
                case "DES3" -> "DESede";
                case "ARC2" -> "RC2";
                case "CAST" -> "CAST5";
                default -> text.replace('_', '-');
            }));
            // CryptoJS uses CBC unless it is told otherwise.
            case "cryptoJsCipher" -> List.of(text.equals("Rabbit") ? Algorithm.of(text, Primitive.STREAM_CIPHER)
                    : AlgorithmNames.cipher(text.startsWith("RC4") ? "RC4" : text + "/CBC/PKCS7Padding"));
            case "cryptoJsDigest" -> List.of(AlgorithmNames.digest(tail(text).equalsIgnoreCase("SHA3") ? "SHA3-512" : tail(text)));
            case "cryptoJsMac" -> List.of(AlgorithmNames.mac(tail(text)));
            case "forgeCipher" -> List.of(AlgorithmNames.cipher(text.replaceFirst("^3DES", "DESede").replaceFirst("-", "/") + "/PKCS5Padding"));
            case "dhGroup" -> List.of(WireNames.ssh("diffie-hellman-group" + text.replaceAll("\\D", "") + "-sha1"));
            case "ecdsaCurve" -> List.of(curve(Algorithm.of("ECDSA", Primitive.SIGNATURE), text));
            case "noblePq" -> List.of(AlgorithmNames.keyPair(text.toUpperCase(Locale.ROOT).replaceFirst("ML_(KEM|DSA)", "ML-$1-")));
            case "aesMode" -> List.of(ScriptNames.openSslCipher("aes-" + text));
            case "objectHash" -> List.of(AlgorithmNames.digest(text.replace("keys", "")));
            case "openPgp" -> List.of(AlgorithmNames.keyPair(text.equals("rsa") ? "RSA" : "EC"));
            case "jwk" -> List.of(switch (text.toUpperCase(Locale.ROOT)) {
                case "OCT" -> AlgorithmNames.secretKey("AES");
                case "OKP" -> Algorithm.of("EdDSA", Primitive.SIGNATURE);
                default -> AlgorithmNames.keyPair(text);
            });
            case "werkzeug" -> List.of(text.startsWith("pbkdf2") ? AlgorithmNames.secretKeyFactory("PBKDF2WithHmac" + (text.split(":").length > 1
                    ? text.split(":")[1] : "sha256")) : text.startsWith("scrypt") ? Algorithm.of("scrypt", Primitive.KDF) : AlgorithmNames.digest(text));
            case "passlib" -> List.of(passlib(text));
            default -> CryptoRules.read(rule.scheme(), text);
        };
    }

    /** {@code crypto-js/sha256} and {@code crypto-js/hmac-md5} name the algorithm in the last part of a path. */
    private static String tail(String path) {
        return path.substring(path.lastIndexOf('/') + 1).replace("-", "");
    }

    /** Password schemes, named after what they are built on. */
    private static Algorithm passlib(String scheme) {
        String s = scheme.toLowerCase(Locale.ROOT).replaceFirst("^(django|ldap|cta|atlassian|grub|hex)_", "");
        if (s.startsWith("pbkdf2")) {
            String hash = s.replaceFirst("^pbkdf2_?", "");
            return AlgorithmNames.secretKeyFactory("PBKDF2WithHmac" + (hash.isEmpty() ? "sha1" : hash));
        }
        if (s.startsWith("bcrypt") || s.equals("scrypt")) {
            return Algorithm.of(s.startsWith("bcrypt") ? "bcrypt" : "scrypt", Primitive.KDF);
        }
        if (s.startsWith("argon2")) {
            return Algorithm.of("Argon2", Primitive.KDF);
        }
        if (s.matches("des_crypt|lmhash|bsdi_crypt|bigcrypt|oracle10")) {
            return AlgorithmNames.cipher("DES").withMode(null, null);
        }
        if (s.equals("nthash")) {
            return AlgorithmNames.digest("MD4");
        }
        if (s.startsWith("mysql41")) {
            return AlgorithmNames.digest("SHA-1");
        }
        return AlgorithmNames.digest(s.replaceFirst("^(salted|apr)_", "").replaceFirst("_crypt$", ""));
    }

    /** A cipher whose mode is not part of its name and is not assumed to be ECB. */
    private static Algorithm blockCipher(String name) {
        Algorithm a = AlgorithmNames.cipher(name + "/CBC/NoPadding");
        return a.primitive() == Primitive.UNKNOWN || a.primitive() == Primitive.STREAM_CIPHER ? a : a.withMode(null, null);
    }

    private void add(Match match, Algorithm algorithm, String raw, Resolution resolution, List<Step> trail, boolean testOnly) {
        Location location = location(match);
        String api = rules.shown(match.path);
        int repeat = repeats.merge(location.path() + location.symbol() + api + raw, 1, Integer::sum);
        CodeContext context = match.method.owner.test || testOnly ? CodeContext.TEST : CodeContext.PRODUCTION;
        findings.add(new Finding(Finding.identity(location, api, raw, repeat), match.rule.id(), api, algorithm, raw, resolution,
                EvidenceLevel.DECLARED, context, location, match.typed, trail));
    }

    private static Location location(Match match) {
        return new Location(match.method.owner.path, match.site.line(), match.method.symbol());
    }
}
