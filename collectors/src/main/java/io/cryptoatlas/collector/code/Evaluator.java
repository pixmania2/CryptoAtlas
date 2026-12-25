package io.cryptoatlas.collector.code;

import io.cryptoatlas.collector.code.CodeUnit.Assignment;
import io.cryptoatlas.collector.code.CodeUnit.Constant;
import io.cryptoatlas.collector.code.CodeUnit.FieldDef;
import io.cryptoatlas.collector.code.CodeUnit.Method;
import io.cryptoatlas.collector.code.CodeUnit.Param;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.Step;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Works out which values an expression can have, by following it backwards through variables, fields, constructor
 * and method arguments, return values, enum constants, maps and Spring settings.
 *
 * <p>It keeps every value that might apply, and says when there may be others it cannot see. It never guesses.
 */
public final class Evaluator {

    private static final int MAX_DEPTH = 40;
    private static final int MAX_WORK = 20_000;
    private static final int MAX_VALUES = 64;
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^:}]+)(?::([^}]*))?}");

    private final Project project;
    private final Map<String, String> libraryConstants;
    private final Set<Object> active = new HashSet<>();
    private int work;

    public Evaluator(Project project, Map<String, String> libraryConstants) {
        this.project = project;
        this.libraryConstants = libraryConstants;
    }

    // ---------------------------------------------------------------- results

    public sealed interface Value {
    }

    /** A string, number or boolean. */
    public record Const(Object value) implements Value {
    }

    /** A named constant: an enum constant in the project, or a library constant whose value is not known. */
    public record Symbol(String owner, String name) implements Value {
    }

    /** An object made by this expression. */
    public record Made(Expr by, Frame frame) implements Value {
    }

    public record Items(List<Result> elements) implements Value {
    }

    public record Entries(List<Map.Entry<Result, Result>> entries) implements Value {
    }

    /** @param test true when the value comes only from test code */
    public record Traced(Value value, List<Step> trail, boolean test) {
        Traced via(Step step) {
            List<Step> longer = new ArrayList<>(trail);
            longer.addFirst(step);
            return new Traced(value, longer, test);
        }
    }

    /**
     * @param open true when other values are possible
     * @param why  the first reason it is open; null when closed
     */
    public record Result(List<Traced> values, boolean open, String why) {

        public static final Result NOTHING = new Result(List.of(), false, null);

        static Result of(Value value) {
            return new Result(List.of(new Traced(value, List.of(), false)), false, null);
        }

        static Result unknown(String why) {
            return new Result(List.of(), true, why);
        }

        public Result or(Result other) {
            Map<Value, Traced> merged = new LinkedHashMap<>();
            for (List<Traced> side : List.of(values, other.values)) {
                for (Traced t : side) {
                    merged.merge(t.value, t, (a, b) -> a.test && !b.test ? b : a);
                }
            }
            if (merged.size() > MAX_VALUES) {
                return unknown("too many possible values");
            }
            return new Result(List.copyOf(merged.values()), open || other.open, why != null ? why : other.why);
        }

        Result via(Step step) {
            return new Result(values.stream().map(t -> t.via(step)).toList(), open, why);
        }

        public Result opened(String reason) {
            return new Result(values, true, why != null ? why : reason);
        }

        Result inTest(boolean test) {
            return test ? new Result(values.stream().map(t -> new Traced(t.value, t.trail, true)).toList(), open, why) : this;
        }

        Result map(Function<Value, Result> f) {
            Result out = new Result(List.of(), open, why);
            for (Traced t : values) {
                Result r = f.apply(t.value);
                out = out.or(new Result(r.values.stream().map(v -> {
                    List<Step> trail = new ArrayList<>(v.trail);
                    trail.addAll(t.trail);
                    return new Traced(v.value, trail, v.test || t.test);
                }).toList(), r.open, r.why));
            }
            return out;
        }
    }

    /**
     * Where an expression is being evaluated: the method, what its parameters are bound to (null for "any caller"),
     * and {@code this} (null for "any object"). Frames are compared by identity.
     */
    public static final class Frame {
        final Method method;
        final Map<String, Bound> bindings;
        final Value self;

        Frame(Method method, Map<String, Bound> bindings, Value self) {
            this.method = method;
            this.bindings = bindings;
            this.self = self;
        }

        public static Frame of(Method method) {
            CodeUnit unit = method.owner;
            return new Frame(method, null, unit.constantOf == null ? null : new Symbol(unit.constantOf, unit.constantName));
        }

        public Method method() {
            return method;
        }

        /** Inside a method, {@code this} is at least known to be an object of the class being read. */
        Value selfOrType() {
            return self != null || method.name.equals("<clinit>") ? self
                    : new Made(new Expr.This(method.owner.name, method.line), this);
        }
    }

    record Bound(List<Expr> values, Frame frame) {
    }

    // ---------------------------------------------------------------- entry point

    public Result evaluate(Expr expr, Method method) {
        return evaluate(expr, Frame.of(method));
    }

    /** Evaluates an expression where some of its surroundings are already known. */
    public Result evaluate(Expr expr, Frame frame) {
        work = 0;
        active.clear();
        return eval(expr, frame, 0);
    }

    private Result eval(Expr expr, Frame frame, int depth) {
        if (depth > MAX_DEPTH || ++work > MAX_WORK) {
            return Result.unknown("a value path too long to follow");
        }
        return switch (expr) {
            case Expr.Literal l -> l.value() == null ? Result.NOTHING : Result.of(new Const(l.value()));
            case Expr.Unknown u -> Result.unknown(u.reason());
            case Expr.This t -> frame.self != null ? Result.of(frame.self) : Result.of(new Made(t, frame));
            case Expr.Local l -> local(l, frame, depth);
            case Expr.Field f -> field(f, frame, depth);
            case Expr.Concat c -> combine(eval(c.left(), frame, depth + 1), eval(c.right(), frame, depth + 1),
                    (a, b) -> a + b);
            case Expr.Choice c -> choice(c, frame, depth);
            case Expr.ArrayOf a -> Result.of(new Items(a.elements().stream().map(e -> eval(e, frame, depth + 1)).toList()));
            case Expr.Element e -> element(e, frame, depth);
            case Expr.New n -> construct(n, frame, depth);
            case Expr.Supplied s -> supplied(s, depth);
            case Expr.Lambda l -> Result.of(new Made(l, frame));
            case Expr.Call c -> call(c, frame, depth);
            case Expr.Dict d -> dictionary(d, frame, depth);
            case Expr.Named n -> eval(n.value(), frame, depth + 1);
        };
    }

    private static String text(Value value) {
        return value instanceof Const c ? String.valueOf(c.value()) : null;
    }

    private static Result combine(Result a, Result b, BiFunction<String, String, String> f) {
        return a.map(x -> b.map(y -> text(x) == null || text(y) == null
                ? Result.unknown("text built from an unknown value") : Result.of(new Const(f.apply(text(x), text(y))))));
    }

    private static Step step(String description, CodeUnit unit, String symbol, int line) {
        return new Step(description, new Location(unit.path, line, symbol));
    }

    private static Step step(String description, Method method, int line) {
        return step(description, method.owner, method.symbol(), line);
    }

    // ---------------------------------------------------------------- variables

    private Result local(Expr.Local use, Frame frame, int depth) {
        Object key = List.of("local", use.name(), use.position(), System.identityHashCode(frame.method),
                System.identityHashCode(frame.bindings));
        if (!active.add(key)) {
            return Result.NOTHING; // a loop adds nothing beyond the values already being collected
        }
        try {
            Method method = frame.method;
            List<Assignment> candidates = method.assignments.stream()
                    .filter(a -> !a.field() && a.target().equals(use.name())).toList();
            Assignment certain = null;
            for (Assignment a : candidates) {
                if (a.position().dominates(use.position()) && (certain == null || a.position().order() > certain.position().order())) {
                    certain = a;
                }
            }
            Result result = Result.NOTHING;
            boolean found = certain != null;
            for (Assignment a : candidates) {
                boolean overwritten = certain != null && a.position().order() < certain.position().order();
                if (!overwritten && a.position().mayReach(use.position())) {
                    Result assigned = eval(a.value(), frame, depth + 1);
                    boolean named = !use.name().startsWith("#"); // a loop variable that compiled code left unnamed
                    result = result.or(named ? assigned.via(step(use.name() + " is assigned", method, a.line())) : assigned);
                    found = true;
                }
            }
            if (certain == null) {
                for (int i = 0; i < method.params.size(); i++) {
                    if (method.params.get(i).name().equals(use.name())) {
                        return result.or(parameter(method, i, frame, depth));
                    }
                }
                if (method.enclosing != null) {
                    Expr.Local outer = new Expr.Local(use.name(), new Position(Integer.MAX_VALUE, List.of()), use.line());
                    return result.or(local(outer, Frame.of(method.enclosing), depth + 1));
                }
            }
            return found ? result : Result.unknown("the value of " + use.name());
        } finally {
            active.remove(key);
        }
    }

    private Result parameter(Method method, int index, Frame frame, int depth) {
        Param param = method.params.get(index);
        if (frame.bindings != null) {
            Bound bound = frame.bindings.get(param.name());
            if (bound == null) {
                return Result.unknown("the argument " + param.name());
            }
            Result result = Result.NOTHING;
            if (method.flexible && bound.values.isEmpty()) {
                return initial(method, param, depth);
            }
            if (method.varargs && index == method.params.size() - 1 && bound.values.size() != 1) {
                return Result.of(new Items(bound.values.stream().map(v -> eval(v, bound.frame, depth + 1)).toList()));
            }
            for (Expr value : bound.values) {
                result = result.or(eval(value, bound.frame, depth + 1));
            }
            return result;
        }
        if (param.configValue() != null) {
            return setting(param.configValue(), method.owner, method.line);
        }
        Object key = List.of("param", System.identityHashCode(method), index);
        if (!active.add(key)) {
            return Result.NOTHING;
        }
        try {
            List<Project.CallSite> callers = project.callers(method);
            String selfType = typeOf(frame.self);
            boolean inherited = selfType != null && method.name.equals("<init>") && !selfType.equals(method.owner.name)
                    && project.isSubtype(selfType, method.owner.name);
            if (inherited) {
                // An object of a subclass gets here only through its own super(...) call.
                callers = callers.stream().filter(c -> project.isSubtype(selfType, c.caller().owner.name)).toList();
            }
            if (callers.isEmpty()) {
                Result fallback = param.initial() == null ? Result.NOTHING : initial(method, param, depth);
                return fallback.values.isEmpty() ? Result.unknown("the argument " + param.name() + " of " + method.symbol() + ", which nothing here calls")
                        : fallback.opened("the argument " + param.name() + " of " + method.symbol());
            }
            Result production = Result.NOTHING;
            Result test = Result.NOTHING;
            for (Project.CallSite call : callers) {
                Expr arg = method.flexible ? argument(method, index, call.args()) : index < call.args().size() ? call.args().get(index) : null;
                if (arg == null) {
                    if (method.flexible) {
                        production = production.or(initial(method, param, depth));
                    }
                    continue;
                }
                boolean spread = method.varargs && index == method.params.size() - 1 && call.args().size() != method.params.size();
                Expr value = spread ? new Expr.ArrayOf(call.args().subList(index, call.args().size()), call.line()) : arg;
                Frame outer = inherited ? new Frame(call.caller(), null, frame.self) : Frame.of(call.caller());
                Result r = eval(value, outer, depth + 1)
                        .via(step("passed to " + method.symbol() + " as " + param.name(), call.caller(), call.line()));
                if (call.site() instanceof Expr.Call c && c.owner() == null && !r.values.isEmpty()) {
                    r = r.opened("which object " + c.name() + " belongs to");
                }
                if (call.caller().owner.test) {
                    test = test.or(r.inTest(true));
                } else {
                    production = production.or(r);
                }
            }
            if (method.flexible && param.initial() != null && production.values.isEmpty() && !production.open) {
                production = initial(method, param, depth).opened("the argument " + param.name() + " of " + method.symbol()); // only tests call it
            }
            // An unknown argument in a test says nothing about production code.
            return production.or(production.values.isEmpty() && !production.open ? test
                    : new Result(test.values, false, null));
        } finally {
            active.remove(key);
        }
    }

    private Result initial(Method method, Param param, int depth) {
        return param.initial() == null ? Result.unknown("the argument " + param.name())
                : eval(param.initial(), Frame.of(method), depth + 1).via(step("default of " + param.name(), method, method.line));
    }

    /** The argument a call gives for a parameter, by name or by position; null when it gives none. */
    private static Expr argument(Method method, int index, List<Expr> args) {
        String name = method.params.get(index).name();
        for (Expr a : args) {
            if (a instanceof Expr.Named n && n.name().equals(name)) {
                return n;
            }
        }
        return index < args.size() && !(args.get(index) instanceof Expr.Named) ? args.get(index) : null;
    }

    /** A dictionary. Copying members from something that can be one of several objects gives one result for each. */
    private Result dictionary(Expr.Dict d, Frame frame, int depth) {
        List<Traced> all = List.of(new Traced(new Entries(List.of()), List.of(), false));
        for (Expr.Member m : d.members()) {
            Result value = eval(m.value(), frame, depth + 1);
            List<Traced> added = new ArrayList<>();
            if (m.key() != null) {
                added.add(new Traced(new Entries(List.of(Map.entry(eval(m.key(), frame, depth + 1), value))), List.of(), false));
            } else {
                value.values.stream().filter(t -> t.value() instanceof Entries).forEach(added::add);
                if (value.open || added.size() < value.values.size()) {
                    added.add(new Traced(new Entries(List.of(Map.entry(Result.unknown("a copied object"), Result.unknown("a copied object")))),
                            List.of(), false));
                }
                if (added.isEmpty()) {
                    continue; // copying nothing changes nothing
                }
            }
            if (all.size() * added.size() > MAX_VALUES) {
                return Result.unknown("too many possible values");
            }
            List<Traced> longer = new ArrayList<>();
            for (Traced before : all) {
                for (Traced more : added) {
                    // A later member replaces an earlier one, so it goes first.
                    List<Map.Entry<Result, Result>> entries = new ArrayList<>(((Entries) more.value()).entries);
                    entries.addAll(((Entries) before.value()).entries);
                    List<Step> trail = new ArrayList<>(before.trail());
                    trail.addAll(more.trail());
                    longer.add(new Traced(new Entries(entries), trail, before.test() || more.test()));
                }
            }
            all = longer;
        }
        return new Result(all, false, null);
    }

    /** What a dictionary holds under a name. Nothing when it certainly holds nothing there. */
    public static Result member(Entries e, String name) {
        for (Map.Entry<Result, Result> entry : e.entries) {
            if (entry.getKey().values.stream().anyMatch(k -> name.equals(text(k.value())))) {
                return entry.getValue();
            }
            if (entry.getKey().values.isEmpty()) {
                Result rest = member(new Entries(e.entries.subList(e.entries.indexOf(entry) + 1, e.entries.size())), name);
                return rest.opened("a copied object");
            }
        }
        return Result.NOTHING;
    }

    // ---------------------------------------------------------------- fields

    private Result field(Expr.Field f, Frame frame, int depth) {
        if (f.owner() == null && f.target() != null) {
            Result object = eval(f.target(), frame, depth + 1);
            if (object.values.stream().anyMatch(t -> t.value() instanceof Entries || t.value() instanceof Const)) {
                return object.map(v -> v instanceof Entries e ? member(e, f.name())
                        : v instanceof Const && f.name().equals("value") ? Result.of(v) : Result.unknown("the field " + f.name()));
            }
        }
        CodeUnit owner = project.fieldOwner(f.owner(), f.name());
        if (owner == null) {
            if (f.name().equals("length")) {
                return Result.unknown("a length");
            }
            String known = f.owner() == null ? null : libraryConstants.get(f.owner() + "." + f.name());
            return known != null ? Result.of(new Const(known))
                    : f.owner() == null ? Result.unknown("the field " + f.name()) : Result.of(new Symbol(f.owner(), f.name()));
        }
        if (owner.constants.stream().anyMatch(c -> c.name().equals(f.name()))) {
            return Result.of(new Symbol(owner.name, f.name()));
        }
        if (f.target() == null || f.target() instanceof Expr.This) {
            return fieldOf(owner, f.name(), frame.selfOrType(), depth);
        }
        return eval(f.target(), frame, depth + 1).map(object -> fieldOf(owner, f.name(), object, depth + 1));
    }

    /** Values of a field. When {@code self} is known, its own constructor arguments are used, not everyone's. */
    private Result fieldOf(CodeUnit owner, String name, Value self, int depth) {
        Object key = List.of("field", owner.name, name, identity(self));
        if (!active.add(key)) {
            return Result.NOTHING;
        }
        try {
            FieldDef def = owner.fields.stream().filter(f -> f.name().equals(name)).findFirst().orElseThrow();
            Step declared = step("field " + name, owner, simpleName(owner.name), def.line());
            Result result = Result.NOTHING;
            boolean found = false;
            if (def.initializer() != null) {
                result = eval(def.initializer(), Frame.of(initializer(owner)), depth + 1);
                found = true;
            }
            List<Method> writers = new ArrayList<>(owner.methods);
            for (CodeUnit subtype : project.allSubtypes(owner.name)) {
                boolean hidden = subtype.fields.stream().anyMatch(f -> f.name().equals(name));
                boolean related = self == null || project.isSubtype(typeOf(self), subtype.name) || project.isSubtype(subtype.name, typeOf(self));
                if (!hidden && related) {
                    writers.addAll(subtype.methods);
                }
            }
            for (Method m : writers) {
                for (Assignment a : m.assignments) {
                    if (a.field() && a.target().equals(name)) {
                        found = true;
                        Frame in = m.name.equals("<init>") ? construction(m, self) : new Frame(m, null, self);
                        if (in != null) {
                            result = result.or(eval(a.value(), in, depth + 1));
                        }
                    }
                }
            }
            if (def.configValue() != null) {
                return result.or(setting(def.configValue(), owner, def.line())).via(declared);
            }
            if (owner.configPrefix != null) {
                List<Config.Setting> settings = project.config().get(owner.configPrefix + "." + name);
                if (!settings.isEmpty()) {
                    return settings(settings).via(declared);
                }
            }
            return found ? result.via(declared) : Result.unknown("the field " + name + ", which is never assigned here");
        } finally {
            active.remove(key);
        }
    }

    /** Binds a constructor's parameters for one object; null if this object was made by another constructor. */
    private Frame construction(Method constructor, Value self) {
        List<Expr> args;
        Frame outer;
        if (self instanceof Made(Expr.New made, Frame frame) && made.type() != null && made.type().equals(constructor.owner.name)) {
            args = made.args();
            outer = frame;
        } else if (self instanceof Symbol(String owner, String constant) && owner.equals(constructor.owner.name)) {
            Constant c = constructor.owner.constants.stream().filter(k -> k.name().equals(constant)).findFirst().orElse(null);
            if (c == null) {
                return Frame.of(constructor);
            }
            args = c.args();
            outer = Frame.of(initializer(constructor.owner));
        } else {
            return new Frame(constructor, null, self);
        }
        return constructor.accepts(args.size()) ? new Frame(constructor, bind(constructor, args, outer), self) : null;
    }

    private static Object identity(Value self) {
        return self instanceof Made m ? System.identityHashCode(m.by) : self == null ? "any" : self;
    }

    private String typeOf(Value value) {
        return switch (value) {
            case Made(Expr.New n, Frame f) -> n.type();
            case Made(Expr.This t, Frame f) -> t.type();
            case Symbol s -> {
                CodeUnit unit = project.unit(s.owner());
                yield unit == null ? s.owner() : unit.constants.stream()
                        .filter(c -> c.name().equals(s.name()) && c.body() != null).map(Constant::body).findFirst().orElse(s.owner());
            }
            case null, default -> null;
        };
    }

    private static Map<String, Bound> bind(Method method, List<Expr> args, Frame frame) {
        Map<String, Bound> bindings = new HashMap<>();
        int last = method.params.size() - 1;
        for (int i = 0; i <= last; i++) {
            boolean rest = method.varargs && i == last;
            if (method.flexible && !rest) {
                Expr given = argument(method, i, args);
                bindings.put(method.params.get(i).name(), new Bound(given == null ? List.of() : List.of(given), frame));
                continue;
            }
            List<Expr> values = rest ? args.subList(Math.min(i, args.size()), args.size()) : List.of(args.get(i));
            bindings.put(method.params.get(i).name(), new Bound(List.copyOf(values), frame));
        }
        return bindings;
    }

    private static Method initializer(CodeUnit unit) {
        return unit.methods.stream().filter(m -> m.name.equals("<clinit>")).findFirst().orElseThrow();
    }

    private static String simpleName(String name) {
        return name.substring(name.lastIndexOf('.') + 1).replace('$', '.');
    }

    // ---------------------------------------------------------------- settings

    /** Resolves a Spring placeholder such as {@code ${crypto.algorithm:AES}}. */
    private Result setting(String text, CodeUnit unit, int line) {
        Matcher m = PLACEHOLDER.matcher(text);
        if (!m.find()) {
            return text.startsWith("#{") ? Result.unknown("a Spring expression") : Result.of(new Const(text));
        }
        if (!m.matches()) {
            return Result.unknown("a setting built from several parts");
        }
        List<Config.Setting> found = project.config().get(m.group(1));
        if (!found.isEmpty()) {
            return settings(found);
        }
        String key = "the setting " + m.group(1);
        return m.group(2) == null ? Result.unknown(key)
                : Result.of(new Const(m.group(2))).via(step("default for " + m.group(1), unit, simpleName(unit.name), line)).opened(key);
    }

    private Result settings(List<Config.Setting> found) {
        Result result = Result.NOTHING;
        for (Config.Setting s : found) {
            Step from = new Step("setting", new Location(s.path(), s.line(), ""));
            Matcher m = PLACEHOLDER.matcher(s.value());
            if (m.matches()) { // ${ENV_NAME:default} inside a settings file
                result = result.or(m.group(2) == null ? Result.unknown("the setting " + m.group(1))
                        : Result.of(new Const(m.group(2))).via(from).opened("the setting " + m.group(1)));
            } else {
                result = result.or(Result.of(new Const(s.value())).via(from));
            }
        }
        return result;
    }

    // ---------------------------------------------------------------- choices and collections

    private Result choice(Expr.Choice c, Frame frame, int depth) {
        if (c.selector() != null) {
            Result selector = eval(c.selector(), frame, depth + 1);
            if (!selector.open && !selector.values.isEmpty()) {
                return selector.map(v -> {
                    String wanted = v instanceof Symbol s ? s.name() : text(v);
                    Result matched = Result.NOTHING;
                    Result fallback = Result.NOTHING;
                    boolean hit = false;
                    // "case Relaxed r" depends on the object's class, which is not tracked, so keep every such case.
                    if (c.cases().stream().anyMatch(o -> o.labels().stream().anyMatch(l -> l instanceof Expr.Unknown))) {
                        return c.cases().stream().map(o -> eval(o.value(), frame, depth + 1)).reduce(Result.NOTHING, Result::or);
                    }
                    for (Expr.Case option : c.cases()) {
                        if (option.labels().isEmpty()) {
                            fallback = fallback.or(eval(option.value(), frame, depth + 1));
                        } else if (option.labels().stream().anyMatch(l ->
                                l instanceof Expr.Literal k && Objects.equals(String.valueOf(k.value()), wanted))) {
                            matched = matched.or(eval(option.value(), frame, depth + 1));
                            hit = true;
                        }
                    }
                    return hit ? matched : fallback;
                });
            }
        }
        Result result = Result.NOTHING;
        for (Expr.Case option : c.cases()) {
            result = result.or(eval(option.value(), frame, depth + 1));
        }
        return result;
    }

    private Result element(Expr.Element e, Frame frame, int depth) {
        Result index = e.index() == null ? Result.unknown("any index") : eval(e.index(), frame, depth + 1);
        return contents(e.collection(), frame, depth).map(v -> pick(v, index));
    }

    private static Result pick(Value collection, Result index) {
        if (collection instanceof Const) {
            return Result.of(collection); // the content of an Optional
        }
        if (collection instanceof Entries e) {
            return lookup(e.entries, index, Result.NOTHING);
        }
        if (!(collection instanceof Items items)) {
            return Result.unknown("an element of a collection");
        }
        if (!index.open && index.values.size() == 1 && index.values.getFirst().value() instanceof Const(Integer i)
                && i >= 0 && i < items.elements.size()) {
            return items.elements.get(i);
        }
        return items.elements.stream().reduce(Result.NOTHING, Result::or);
    }

    // ---------------------------------------------------------------- objects and calls

    private Result construct(Expr.New n, Frame frame, int depth) {
        if (n.type() == null) {
            return Result.unknown("an object");
        }
        return switch (n.type()) {
            case "java.lang.String" -> n.args().size() == 1 && !(n.args().getFirst() instanceof Expr.ArrayOf)
                    ? eval(n.args().getFirst(), frame, depth + 1).map(v -> v instanceof Const ? Result.of(v)
                    : Result.unknown("text decoded from bytes")) : Result.unknown("text decoded from bytes");
            case "java.lang.StringBuilder", "java.lang.StringBuffer" -> n.args().isEmpty() ? Result.of(new Const(""))
                    : eval(n.args().getFirst(), frame, depth + 1);
            case "java.util.ArrayList", "java.util.LinkedHashSet", "java.util.HashSet", "java.util.TreeSet" ->
                    n.args().size() == 1 ? eval(n.args().getFirst(), frame, depth + 1) : Result.of(new Made(n, frame));
            default -> Result.of(new Made(n, frame));
        };
    }

    private Result call(Expr.Call c, Frame frame, int depth) {
        List<Method> targets = new ArrayList<>(targets(c, frame));
        if (project.unit(c.owner()) == null) {
            // Some library somewhere has its own Map or Supplier. Only this code's own versions are likely here.
            targets.removeIf(t -> !t.owner.origin.equals(frame.method.owner.origin));
        } else if (c.owner().startsWith("org.springframework.core.env.")) {
            targets.clear(); // answered from the settings files, which says more than Spring's code does
        }
        if (!targets.isEmpty()) {
            return projectCall(c, targets, frame, depth);
        }
        CodeUnit owner = project.unit(c.owner());
        if (owner != null && !owner.constants.isEmpty() && c.name().equals("values")) {
            return Result.of(new Items(owner.constants.stream().map(k -> Result.of(new Symbol(owner.name, k.name()))).toList()));
        }
        if (owner != null && !owner.constants.isEmpty() && c.name().equals("valueOf") && c.args().size() == 1) {
            Result named = eval(c.args().getFirst(), frame, depth + 1);
            Result known = named.map(v -> Result.of(new Symbol(owner.name, text(v))));
            return named.open && named.values.isEmpty()
                    ? owner.constants.stream().map(k -> Result.of(new Symbol(owner.name, k.name()))).reduce(Result.NOTHING, Result::or)
                    : known;
        }
        return libraryCall(c, frame, depth);
    }

    /**
     * Implementations a call can reach. A call on {@code this} only reaches the class being read and its subclasses,
     * even when a class further up declares the method, so siblings are left out.
     */
    private List<Method> targets(Expr.Call c, Frame frame) {
        String here = frame.method.owner.name;
        if (c.target() instanceof Expr.This t && !t.type().equals(here) && project.isSubtype(here, t.type())) {
            return project.inherited(t.type(), c.name(), c.args().size());
        }
        if (c.target() == null || c.target() instanceof Expr.This) {
            String self = typeOf(frame.selfOrType());
            if (self != null && project.isSubtype(self, c.owner())) {
                return project.targets(self, c.name(), c.args().size());
            }
        }
        return project.targets(c.on() == null ? c.owner() : c.on(), c.name(), c.args().size());
    }

    private Result projectCall(Expr.Call c, List<Method> targets, Frame frame, int depth) {
        Result receiver = c.target() == null ? null : eval(c.target(), frame, depth + 1);
        Result result = Result.NOTHING;
        for (Method m : targets) {
            Object key = List.of("call", System.identityHashCode(m), System.identityHashCode(c));
            if (!active.add(key)) {
                continue;
            }
            try {
                Map<String, Bound> bindings = bind(m, c.args(), frame);
                List<Value> selves = new ArrayList<>();
                if (receiver != null) {
                    receiver.values.stream().map(Traced::value).filter(v -> madeBy(v, m)).forEach(selves::add);
                    // "this" in an abstract class is an object of some subclass.
                    boolean certain = !receiver.open && !receiver.values.isEmpty() && receiver.values.stream().noneMatch(v ->
                            v.value() instanceof Made(Expr.This t, Frame f) && project.isSubtype(m.owner.name, t.type()));
                    if (certain && selves.isEmpty() && targets.size() > 1) {
                        continue; // the receiver is known to be a different implementation
                    }
                }
                if (selves.isEmpty()) {
                    Value self = receiver == null ? frame.selfOrType() : null;
                    selves.add(self != null && madeBy(self, m) ? self : null);
                }
                if (m.returns.isEmpty()) {
                    boolean isAbstract = targets.size() > 1;
                    result = isAbstract ? result : result.or(Result.unknown("the result of " + m.symbol()));
                }
                for (Value self : selves) {
                    Frame inside = new Frame(m, bindings, self);
                    for (Expr returned : m.returns) {
                        result = result.or(eval(returned, inside, depth + 1)
                                .via(step("returned by " + m.symbol(), m, returned.line())));
                    }
                }
            } finally {
                active.remove(key);
            }
        }
        return result;
    }

    /** True when an object can run {@code method}: it is of the declaring type or a subtype of it. */
    private boolean madeBy(Value value, Method method) {
        return project.isSubtype(typeOf(value), method.owner.name);
    }

    private Result libraryCall(Expr.Call c, Frame frame, int depth) {
        String owner = c.owner() == null ? "" : c.owner();
        List<Expr> args = c.args();
        Function<Integer, Result> arg = i -> eval(args.get(i), frame, depth + 1);

        switch (owner + "." + c.name()) {
            case "java.util.List.of", "java.util.Set.of", "java.util.Arrays.asList", "java.util.stream.Stream.of" -> {
                Result only = args.size() == 1 ? arg.apply(0) : null;
                if (only != null && only.values.stream().anyMatch(t -> t.value() instanceof Items)) {
                    return only;
                }
                return Result.of(new Items(args.stream().map(a -> eval(a, frame, depth + 1)).toList()));
            }
            case "java.util.Map.of" -> {
                List<Map.Entry<Result, Result>> entries = new ArrayList<>();
                for (int i = 0; i + 1 < args.size(); i += 2) {
                    entries.add(Map.entry(arg.apply(i), arg.apply(i + 1)));
                }
                return Result.of(new Entries(entries));
            }
            case "java.util.Map.entry" -> {
                return Result.of(new Entries(List.of(Map.entry(arg.apply(0), arg.apply(1)))));
            }
            case "java.util.Map.ofEntries" -> {
                List<Map.Entry<Result, Result>> entries = new ArrayList<>();
                for (int i = 0; i < args.size(); i++) {
                    arg.apply(i).values.forEach(t -> {
                        if (t.value() instanceof Entries e) {
                            entries.addAll(e.entries);
                        }
                    });
                }
                return Result.of(new Entries(entries));
            }
            case "java.util.Optional.of", "java.util.Optional.ofNullable", "java.util.Objects.requireNonNull",
                 "java.util.List.copyOf", "java.util.Set.copyOf", "java.util.Map.copyOf",
                 "java.util.Collections.unmodifiableList", "java.util.Collections.unmodifiableMap",
                 "java.util.Collections.unmodifiableSet", "java.lang.String.valueOf", "java.lang.Integer.valueOf",
                 "java.lang.Integer.toString" -> {
                return arg.apply(0);
            }
            case "java.lang.Integer.parseInt" -> {
                return arg.apply(0).map(v -> {
                    try {
                        return Result.of(new Const(Integer.valueOf(String.valueOf(text(v)))));
                    } catch (NumberFormatException e) {
                        return Result.unknown("a number");
                    }
                });
            }
            case "java.util.Objects.requireNonNullElse" -> {
                return arg.apply(0).or(arg.apply(1));
            }
            case "java.lang.System.getenv" -> {
                return Result.unknown("an environment variable");
            }
            case "java.lang.System.getProperty", "java.lang.Integer.getInteger" -> {
                Result unknown = Result.unknown("a system property");
                return args.size() == 2 ? arg.apply(1).or(unknown) : unknown;
            }
            case "java.lang.String.format" -> {
                return format(arg.apply(0), args.subList(1, args.size()), frame, depth);
            }
            case "java.lang.String.join" -> {
                Result joined = arg.apply(1);
                for (int i = 2; i < args.size(); i++) {
                    Result separator = arg.apply(0);
                    Result next = arg.apply(i);
                    joined = combine(combine(joined, separator, (a, b) -> a + b), next, (a, b) -> a + b);
                }
                return joined;
            }
            default -> {
            }
        }
        if (owner.startsWith("js:") || owner.startsWith("py:")) {
            return Result.of(new Made(c, frame)); // the rules say what this object is
        }
        if (c.target() == null) {
            // Remember which factory call made an object, so a later initialize(2048) can be matched to it.
            return c.name().equals("getInstance") ? Result.of(new Made(c, frame))
                    : Result.unknown("the result of " + simpleName(owner) + "." + c.name());
        }
        if (c.name().equals("getProperty") || c.name().equals("getRequiredProperty")) {
            return property(owner, args, frame, depth);
        }
        return onReceiver(c, contents(c.target(), frame, depth), frame, depth);
    }

    /** {@code Environment.getProperty} and {@code Properties.getProperty}, answered from settings files in the project. */
    private Result property(String owner, List<Expr> args, Frame frame, int depth) {
        boolean spring = owner.startsWith("org.springframework.");
        if (!spring && !owner.equals("java.util.Properties") || args.isEmpty()) {
            return Result.unknown("a property");
        }
        Result fallback = args.size() > 1 ? eval(args.getLast(), frame, depth + 1) : Result.NOTHING;
        return eval(args.getFirst(), frame, depth + 1).map(key -> {
            List<Config.Setting> found = text(key) == null ? List.of() : project.config().get(text(key));
            String name = "the setting " + text(key);
            Result result = found.isEmpty() ? fallback.opened(name) : settings(found);
            return spring || found.isEmpty() ? result : result.opened(name); // which file is loaded is not certain
        });
    }

    private Result format(Result pattern, List<Expr> args, Frame frame, int depth) {
        Result out = pattern;
        for (Expr a : args) {
            Result value = eval(a, frame, depth + 1);
            out = combine(out, value, (p, v) -> p.replaceFirst("%[sd]", Matcher.quoteReplacement(v)));
        }
        return out;
    }

    private Result onReceiver(Expr.Call c, Result receiver, Frame frame, int depth) {
        List<Expr> args = c.args();
        if ((c.name().equals("map") || c.name().equals("mapToObj")) && args.size() == 1 && args.getFirst() instanceof Expr.Lambda l) {
            return results(l, frame, depth).map(v -> Result.of(new Items(List.of(Result.of(v)))));
        }
        if (Set.of("filter", "sorted", "distinct", "limit", "skip", "peek", "toList", "collect").contains(c.name())) {
            return receiver;
        }
        return receiver.map(v -> switch (v) {
            case Made(Expr.Lambda l, Frame made) when Set.of("get", "call", "apply", "applyAsInt").contains(c.name()) ->
                    results(l, made, depth);
            case Const k -> onText(c, String.valueOf(k.value()), frame, depth);
            case Symbol s when c.name().equals("name") || c.name().equals("toString") -> Result.of(new Const(s.name()));
            case Entries e when c.name().equals("get") || c.name().equals("getOrDefault") ->
                    lookup(e.entries, eval(args.getFirst(), frame, depth + 1),
                            args.size() > 1 ? eval(args.get(1), frame, depth + 1) : Result.NOTHING);
            case Entries e when c.name().equals("values") -> Result.of(new Items(e.entries.stream().map(Map.Entry::getValue).toList()));
            case Items i when c.name().equals("get") && args.size() == 1 -> pick(i, eval(args.getFirst(), frame, depth + 1));
            case Items i when Set.of("getFirst", "getLast", "stream", "iterator", "next", "toArray", "findFirst", "findAny",
                    "orElse", "orElseThrow", "orElseGet").contains(c.name()) ->
                    switch (c.name()) {
                        case "getFirst" -> i.elements.isEmpty() ? Result.NOTHING : i.elements.getFirst();
                        case "getLast" -> i.elements.isEmpty() ? Result.NOTHING : i.elements.getLast();
                        case "next", "findFirst", "findAny", "orElse", "orElseThrow", "orElseGet" -> pick(i, Result.unknown("any index"));
                        default -> Result.of(i);
                    };
            default -> Result.unknown("the result of " + c.name());
        }).or(c.name().equals("orElse") || c.name().equals("orElseGet")
                ? eval(args.getFirst(), frame, depth + 1).map(v -> v instanceof Made(Expr.Lambda l, Frame made)
                        ? results(l, made, depth) : Result.of(v))
                : Result.NOTHING);
    }

    /** Finds the places where a method calls the lambda it was given, and what it passes. */
    private Result supplied(Expr.Supplied s, int depth) {
        Result result = Result.NOTHING;
        for (Method host : project.targets(s.owner(), s.method(), s.argumentCount())) {
            if (s.argument() >= host.params.size()) {
                continue;
            }
            String callback = host.params.get(s.argument()).name();
            for (Expr site : host.sites) {
                if (site instanceof Expr.Call c && c.target() instanceof Expr.Local l && l.name().equals(callback)
                        && s.parameter() < c.args().size()) {
                    result = result.or(eval(c.args().get(s.parameter()), Frame.of(host), depth + 1)
                            .via(step("passed to the lambda by " + host.symbol(), host, c.line())));
                }
            }
        }
        return result.values.isEmpty() ? result.opened("the argument of a lambda") : result;
    }

    private Result results(Expr.Lambda lambda, Frame frame, int depth) {
        Result result = Result.NOTHING;
        for (Expr value : lambda.results()) {
            result = result.or(eval(value, frame, depth + 1));
        }
        return lambda.results().isEmpty() ? Result.unknown("a lambda") : result;
    }

    private static Result lookup(List<Map.Entry<Result, Result>> entries, Result key, Result fallback) {
        Result all = entries.stream().map(Map.Entry::getValue).reduce(fallback, Result::or);
        if (key.open || key.values.isEmpty()) {
            return all;
        }
        return key.map(wanted -> {
            for (Map.Entry<Result, Result> e : entries) {
                if (e.getKey().values.stream().anyMatch(k -> k.value().equals(wanted))) {
                    return e.getValue();
                }
            }
            return fallback;
        });
    }

    /**
     * Evaluates a collection. One that starts empty gets the entries that {@code put} and {@code add} calls in the
     * same class give it.
     */
    private Result contents(Expr variable, Frame frame, int depth) {
        return eval(variable, frame, depth + 1).map(v -> {
            if (!(v instanceof Made(Expr.New n, Frame made)) || n.type() == null || !n.type().startsWith("java.util.")) {
                return Result.of(v);
            }
            List<Map.Entry<Result, Result>> entries = new ArrayList<>();
            List<Result> elements = new ArrayList<>();
            for (Method m : frame.method.owner.methods) {
                for (Expr site : m.sites) {
                    if (site instanceof Expr.Call fill && (fill.target() == n || sameVariable(fill.target(), variable))) {
                        if (fill.name().equals("put") && fill.args().size() == 2) {
                            entries.add(Map.entry(eval(fill.args().getFirst(), Frame.of(m), depth + 1),
                                    eval(fill.args().getLast(), Frame.of(m), depth + 1)));
                        } else if (fill.name().equals("add") && fill.args().size() == 1) {
                            elements.add(eval(fill.args().getFirst(), Frame.of(m), depth + 1));
                        }
                    }
                }
            }
            return !entries.isEmpty() ? Result.of(new Entries(entries)) : !elements.isEmpty() ? Result.of(new Items(elements))
                    : Result.unknown("a collection filled elsewhere");
        });
    }

    private static boolean sameVariable(Expr a, Expr b) {
        return a instanceof Expr.Field f && b instanceof Expr.Field g && f.name().equals(g.name()) && Objects.equals(f.owner(), g.owner())
                || a instanceof Expr.Local l && b instanceof Expr.Local m && l.name().equals(m.name());
    }

    private Result onText(Expr.Call c, String text, Frame frame, int depth) {
        List<Expr> args = c.args();
        if (args.isEmpty()) {
            return switch (c.name()) {
                case "toString", "intern", "toCharArray", "get", "orElseThrow", "intValue" -> Result.of(new Const(text));
                case "trim", "strip" -> Result.of(new Const(text.strip()));
                case "toUpperCase" -> Result.of(new Const(text.toUpperCase(Locale.ROOT)));
                case "toLowerCase" -> Result.of(new Const(text.toLowerCase(Locale.ROOT)));
                default -> Result.unknown("the result of " + c.name());
            };
        }
        switch (c.name()) {
            case "toUpperCase" -> {
                return Result.of(new Const(text.toUpperCase(Locale.ROOT)));
            }
            case "toLowerCase" -> {
                return Result.of(new Const(text.toLowerCase(Locale.ROOT)));
            }
            case "orElse", "orElseGet" -> {
                return Result.of(new Const(text));
            }
            case "formatted" -> {
                return format(Result.of(new Const(text)), args, frame, depth);
            }
            case "split" -> {
                return eval(args.getFirst(), frame, depth + 1).map(sep -> text(sep) == null ? Result.unknown("a separator")
                        : Result.of(new Items(List.of(text.split(text(sep))).stream().map(p -> Result.of(new Const(p))).toList())));
            }
            default -> {
            }
        }
        Result first = eval(args.getFirst(), frame, depth + 1);
        if (args.size() == 1) {
            return first.map(a -> {
                String value = text(a);
                if (value == null) {
                    return Result.unknown("text built from an unknown value");
                }
                return switch (c.name()) {
                    case "indexOf" -> Result.of(new Const(text.indexOf(value)));
                    case "append", "concat" -> Result.of(new Const(text + value));
                    case "substring" -> a instanceof Const(Integer i) && i >= 0 && i <= text.length()
                            ? Result.of(new Const(text.substring(i))) : Result.unknown("part of a text");
                    default -> Result.unknown("the result of " + c.name());
                };
            });
        }
        Result second = eval(args.get(1), frame, depth + 1);
        return first.map(a -> second.map(b -> switch (c.name()) {
            case "replace" -> text(a) == null || text(b) == null ? Result.unknown("replaced text")
                    : Result.of(new Const(text.replace(text(a), text(b))));
            case "substring" -> a instanceof Const(Integer i) && b instanceof Const(Integer j) && i >= 0 && i <= j && j <= text.length()
                    ? Result.of(new Const(text.substring(i, j))) : Result.unknown("part of a text");
            default -> Result.unknown("the result of " + c.name());
        }));
    }
}
