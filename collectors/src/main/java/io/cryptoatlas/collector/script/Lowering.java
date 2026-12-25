package io.cryptoatlas.collector.script;

import io.cryptoatlas.collector.code.CodeUnit;
import io.cryptoatlas.collector.code.CodeUnit.Assignment;
import io.cryptoatlas.collector.code.CodeUnit.FieldDef;
import io.cryptoatlas.collector.code.CodeUnit.Method;
import io.cryptoatlas.collector.code.CodeUnit.Param;
import io.cryptoatlas.collector.code.Expr;
import io.cryptoatlas.collector.code.Position;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns one file into the form that value tracing works on. What JavaScript and Python have in common is here: names,
 * scopes, assignments, functions, classes and calls.
 *
 * <p>Every file is read twice. The first time only collects what it offers to other files. The second time follows
 * the code, when all of those names are known.
 */
abstract class Lowering {

    static final String START = "<clinit>";

    /** A name in a scope. */
    static final class Binding {
        /** What it is, when a declaration says so. */
        Ref ref;
        /** The only value it is ever given, followed by the members taken from it; null when there are several. */
        Node value;
        List<String> members = List.of();
        /** What it can be given when there are several values. */
        List<Node> options = List.of();
        /** Its declared type, or null. */
        Node kind;
        boolean several;
        boolean busy;
    }

    /** A function body or a file. Blocks inside it share it. */
    static final class Scope {
        final Scope parent;
        final CodeUnit unit;
        final Method method;
        final Map<String, Binding> names = new HashMap<>();
        /** Name of the class this code belongs to, and the word that stands for its object. */
        String owner;
        String self;
        final Deque<Integer> blocks = new ArrayDeque<>();
        int order;

        Scope(Scope parent, CodeUnit unit, Method method) {
            this.parent = parent;
            this.unit = unit;
            this.method = method;
            if (parent != null) {
                owner = parent.owner;
                self = parent.self;
            }
        }

        Position here() {
            return new Position(++order, List.copyOf(blocks));
        }

        boolean file() {
            return parent == null;
        }
    }

    final String path;
    final boolean test;
    final Modules modules;
    final CodeUnit file;
    final Scope top;
    final List<CodeUnit> units = new ArrayList<>();
    private final Deque<Runnable> later = new ArrayDeque<>();
    private int blocks;
    private int nameless;

    Lowering(String unit, String path, boolean test, Modules modules) {
        this.path = path;
        this.test = test;
        this.modules = modules;
        this.file = unit(unit, path.substring(path.lastIndexOf('/') + 1), 1);
        this.top = new Scope(null, file, file.methods.getFirst());
    }

    private CodeUnit unit(String name, String label, int line) {
        CodeUnit unit = new CodeUnit(name, path, test);
        unit.label = label;
        unit.methods.add(new Method(unit, START, List.of(), false, line, null));
        units.add(unit);
        return unit;
    }

    /** First reading: records what this file offers. */
    final void offer(Node root) {
        declare(root, top);
        exports(root);
    }

    /** Second reading. */
    final List<CodeUnit> lower(Node root) {
        declare(root, top);
        root.forEach(n -> walk(n, top));
        while (!later.isEmpty()) {
            later.poll().run();
        }
        return units;
    }

    /** Binds the names that this scope declares, without entering functions. */
    abstract void declare(Node n, Scope scope);

    abstract void exports(Node root);

    /** Follows a statement or an expression. Each piece of code is walked once, because walking a call records it. */
    abstract Expr walk(Node n, Scope scope);

    /** What an expression stands for, or null. This has no effect, so it may be asked any number of times. */
    abstract Ref ref(Node n, Scope scope);

    // ---------------------------------------------------------------- names

    static Scope home(String name, Scope scope) {
        for (Scope s = scope; s != null; s = s.parent) {
            if (s.names.containsKey(name)) {
                return s;
            }
        }
        return null;
    }

    /** Notes that a name gets a value. A second value means that neither can stand for the name. */
    static Binding give(Scope scope, String name, Node value, List<String> members) {
        Binding b = scope.names.get(name);
        if (b == null) {
            b = new Binding();
            b.value = value;
            b.members = members;
            scope.names.put(name, b);
        } else if (b.ref == null) {
            if (value != null && (b.value != null || !b.options.isEmpty())) {
                List<Node> options = new ArrayList<>(b.options.isEmpty() ? List.of(b.value) : b.options);
                options.add(value);
                b.options = options;
            }
            b.several |= b.value != null || value == null;
            b.value = b.several ? null : value;
            b.members = members;
        }
        return b;
    }

    static void bind(Scope scope, String name, Ref ref) {
        Binding b = new Binding();
        b.ref = ref;
        scope.names.putIfAbsent(name, b);
    }

    Ref known(String name, Scope scope) {
        return known(name, scope, 0);
    }

    /** What a name stands for on a line. */
    Ref known(String name, Scope scope, int line) {
        Scope home = home(name, scope);
        if (home == null) {
            return null;
        }
        Binding b = home.names.get(name);
        if (b.ref != null) {
            return modules.settle(b.ref);
        }
        if (b.busy) {
            return null;
        }
        b.busy = true;
        try {
            Ref found = b.value == null ? null : ref(b.value, home);
            for (String member : b.members) {
                found = found == null ? null : modules.member(found, member);
            }
            // A library, or something of the project's own that takes its place when the library is missing. Of several
            // library objects the last one before the line counts: "if not key: key = PKey()" comes after "key = load(file)".
            for (Node option : found == null && b.members.isEmpty() ? b.options : List.<Node>of()) {
                if ((found == null || option.line() < line) && ref(option, home) instanceof Ref.Lib lib) {
                    found = lib;
                }
            }
            if (found == null && b.kind != null) {
                Ref kind = ref(b.kind, home);
                found = kind instanceof Ref.Kind(String unit) ? new Ref.Instance(unit)
                        : kind instanceof Ref.Lib(String p) && p.startsWith("js:webcrypto") ? kind : null;
            }
            return found == null && home.file() ? new Ref.Variable(file.name, name) : found;
        } finally {
            b.busy = false;
        }
    }

    Expr read(String name, Scope scope, int line) {
        Scope home = home(name, scope);
        if (home == null) {
            return new Expr.Unknown("the value of " + name, line);
        }
        Binding b = home.names.get(name);
        if (b.ref != null) {
            Ref what = modules.settle(b.ref);
            // What a library made is not a library name, so its value is read where it was made.
            boolean made = what instanceof Ref.Instance || what instanceof Ref.Lib(String p) && p.contains("()");
            return made && b.ref instanceof Ref.Import(String unit, String original)
                    ? new Expr.Field(null, unit, original, true, line) : value(what, name, scope, line);
        }
        return home.file() && !scope.file() ? new Expr.Field(null, file.name, name, true, line)
                : new Expr.Local(name, scope.here(), line);
    }

    /** The value of something that is not a plain variable here. */
    Expr value(Ref ref, String shown, Scope scope, int line) {
        return switch (ref) {
            case Ref.Lib(String p) -> library(p, scope, line);
            case Ref.Variable(String unit, String name) -> new Expr.Field(null, unit, name, true, line);
            case Ref.Function f -> new Expr.Unknown("a function", line);
            case null, default -> new Expr.Unknown("the value of " + shown, line);
        };
    }

    /** A library name used as a value, as in {@code hmac.new(key, text, hashlib.sha1)}. */
    Expr library(String p, Scope scope, int line) {
        int dot = p.lastIndexOf('.');
        Expr.Field field = new Expr.Field(null, dot < 0 ? p : p.substring(0, dot), dot < 0 ? "" : p.substring(dot + 1), true, line);
        scope.method.sites.add(field);
        return field;
    }

    void assign(String name, Expr value, Scope scope, int line) {
        Scope home = home(name, scope);
        if (home == null || home == scope) {
            scope.method.assignments.add(new Assignment(name, false, value, scope.here(), line));
        }
        if (home != null && home.file()) {
            field(file, name, line);
            scope.method.assignments.add(new Assignment(name, true, value, scope.here(), line));
        }
    }

    static void field(CodeUnit unit, String name, int line) {
        if (unit.fields.stream().noneMatch(f -> f.name().equals(name))) {
            unit.fields.add(new FieldDef(name, null, null, line));
        }
    }

    /** {@code settings.algorithm = "MD5"}: the object keeps what it had and gets one more member. */
    void assignMember(String object, Expr key, Expr value, Scope scope, int line) {
        Scope home = home(object, scope);
        if (home == null || home.names.get(object).ref != null) {
            return;
        }
        Expr.Member added = new Expr.Member(key, value);
        if (home == scope) {
            Expr before = new Expr.Local(object, scope.here(), line);
            scope.method.assignments.add(new Assignment(object, false,
                    new Expr.Dict(List.of(new Expr.Member(null, before), added), line), scope.here(), line));
        }
        if (home.file()) {
            field(file, object, line);
            scope.method.assignments.add(new Assignment(object, true, new Expr.Dict(List.of(added), line), scope.here(), line));
        }
    }

    // ---------------------------------------------------------------- blocks

    /** Runs code that may or may not happen. */
    void maybe(Scope scope, Runnable code) {
        blocks += 2;
        inside(scope, blocks, code);
    }

    /** Runs code for the two ways a condition can go. */
    void either(Scope scope, Runnable yes, Runnable no) {
        blocks += 2;
        int id = blocks;
        inside(scope, id, yes);
        inside(scope, id + 1, no);
    }

    void loop(Scope scope, Runnable code) {
        blocks += 2;
        inside(scope, -blocks, code);
    }

    private static void inside(Scope scope, int id, Runnable code) {
        scope.blocks.addLast(id);
        try {
            code.run();
        } finally {
            scope.blocks.removeLast();
        }
    }

    // ---------------------------------------------------------------- functions and classes

    /** @param names parameters to bind, each with the value it has when the caller gives none */
    Scope function(CodeUnit unit, String name, List<Param> names, boolean rest, int line, Scope outer) {
        Method method = new Method(unit, name, names, rest, line, outer.file() || outer.method.name.equals(START) ? null : outer.method);
        method.flexible = true;
        unit.methods.add(method);
        Scope scope = new Scope(outer, unit, method);
        for (Param p : names) {
            scope.names.put(p.name(), new Binding());
        }
        return scope;
    }

    /** A name for a function that has none: that of the code around it, so findings in it say where they are. */
    String nameless(Scope scope) {
        String around = scope.method.name;
        int cut = around.indexOf('~');
        return (cut < 0 ? around : around.substring(0, cut)) + "~" + ++nameless;
    }

    /** Bodies wait until the code around them has been followed, because they usually run after it. */
    void body(Runnable code) {
        later.add(code);
    }

    CodeUnit kind(String unitName, String label, List<Ref> supers, int line) {
        CodeUnit unit = unit(unitName, label, line);
        for (Ref s : supers) {
            if (modules.settle(s) instanceof Ref.Kind(String above)) {
                unit.supertypes.add(above);
            }
        }
        return unit;
    }

    // ---------------------------------------------------------------- calls

    Expr record(Expr site, Scope scope) {
        scope.method.sites.add(site);
        return site;
    }

    /**
     * @param callee what is called, when that is known
     * @param target the object it is called on, or null
     * @param name   the method's name, or null for a plain function
     */
    Expr call(Ref callee, Expr target, String name, List<Expr> args, int line, Scope scope) {
        return switch (callee) {
            case Ref.Lib(String p) -> {
                int dot = p.lastIndexOf('.');
                yield record(new Expr.Call(target, dot < 0 ? p : p.substring(0, dot), dot < 0 ? "" : p.substring(dot + 1), args, true, line, null), scope);
            }
            case Ref.Function(String unit, String function) -> record(new Expr.Call(target, unit, function, args, true, line, null), scope);
            case Ref.Kind(String unit) -> record(new Expr.New(unit, args, true, line), scope);
            case null, default -> name == null || target == null ? new Expr.Unknown("the result of a call", line)
                    : record(new Expr.Call(target, null, name, args, false, line, null), scope);
        };
    }
}
