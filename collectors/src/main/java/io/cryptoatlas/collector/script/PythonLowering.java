package io.cryptoatlas.collector.script;

import io.cryptoatlas.collector.code.CodeUnit;
import io.cryptoatlas.collector.code.CodeUnit.Assignment;
import io.cryptoatlas.collector.code.CodeUnit.Param;
import io.cryptoatlas.collector.code.Expr;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Python 3, and the parts of Python 2 that the grammar still accepts. */
final class PythonLowering extends Lowering {

    /** Methods of text that value tracing knows under their Java names. */
    private static final Map<String, String> TEXT = Map.of("upper", "toUpperCase", "lower", "toLowerCase", "strip", "strip",
            "replace", "replace", "split", "split", "get", "get", "values", "values");
    private static final Pattern FORMAT = Pattern.compile("%(?:\\((\\w+)\\))?[sdr]");

    private final Set<String> known;

    /** @param known library names a rule mentions, to make sense of {@code from library import *} */
    PythonLowering(String path, boolean test, Modules modules, Set<String> known) {
        super(unitOf(path), path, test, modules);
        this.known = known;
    }

    static String unitOf(String path) {
        return "py:/" + path.replaceFirst("(/|^)__init__\\.pyi?$", "").replaceFirst("\\.pyw?$", "").replace('.', '_').replace('/', '.');
    }

    /** Where {@code import a.b} leads. Folders count as a starting point when they are not themselves packages. */
    private Ref module(String dotted) {
        String file = dotted.replace('.', '/');
        String folder = path;
        while (!folder.isEmpty()) {
            folder = folder.contains("/") ? folder.substring(0, folder.lastIndexOf('/')) : "";
            String start = folder.isEmpty() ? "" : folder + "/";
            if (!modules.has(start + "__init__.py") || folder.isEmpty()) {
                Ref found = at(start + file);
                if (found != null) {
                    return found;
                }
            }
        }
        for (String ending : List.of(".py", "/__init__.py")) {
            List<String> found = modules.endingWith(file + ending).stream().filter(f -> dotted.contains(".") // one short name says too little
                    && !modules.has(f.substring(0, f.length() - file.length() - ending.length()) + "__init__.py")).toList();
            if (found.size() == 1) {
                return new Ref.Module(unitOf(found.getFirst()));
            }
        }
        return new Ref.Lib(Names.canonical("py:" + dotted));
    }

    private Ref at(String file) {
        for (String ending : List.of("/__init__.py", ".py")) {
            if (modules.has(file + ending)) {
                return new Ref.Module(unitOf(file + ending));
            }
        }
        return null;
    }

    /** {@code from ..tools import x}: one dot is this folder, and each further dot goes one up. */
    private Ref relative(Node n) {
        int dots = (int) n.text().chars().filter(c -> c == '.').count();
        Node name = n.first("dotted_name");
        if (name != null) {
            dots -= (int) name.text().chars().filter(c -> c == '.').count();
        }
        String folder = path;
        for (int i = 0; i < dots; i++) {
            folder = folder.contains("/") ? folder.substring(0, folder.lastIndexOf('/')) : "";
        }
        String file = name == null ? folder : (folder.isEmpty() ? "" : folder + "/") + name.text().replace('.', '/');
        Ref found = at(file);
        return found != null ? found : new Ref.Module("py:/" + file.replace('.', '_').replace('/', '.')); // a folder without __init__.py
    }

    private Ref member(Ref module, String name) {
        return switch (module) {
            case Ref.Lib(String p) -> new Ref.Lib(Names.canonical(p + "." + name));
            case Ref.Module(String unit) -> {
                Ref file = at(unit.substring(4).replace('.', '/') + "/" + name);
                yield file != null ? file : new Ref.Import(unit, name);
            }
            default -> null;
        };
    }

    // ---------------------------------------------------------------- declarations

    @Override
    void declare(Node n, Scope scope) {
        switch (n.type()) {
            case "import_statement" -> {
                for (Node name : n.all("name")) {
                    if (name.is("aliased_import")) {
                        bind(scope, name.child("alias").text(), module(name.child("name").text()));
                    } else {
                        String first = name.text().split("\\.")[0];
                        bind(scope, first, module(first));
                    }
                }
            }
            case "import_from_statement" -> {
                Node from = n.child("module_name");
                Ref module = from.is("relative_import") ? relative(from) : module(from.text());
                for (Node name : n.all("name")) {
                    boolean renamed = name.is("aliased_import");
                    String what = renamed ? name.child("name").text() : name.text();
                    bind(scope, renamed ? name.child("alias").text() : what, member(module, what));
                }
                if (n.first("wildcard_import") != null) {
                    if (module instanceof Ref.Module(String unit)) {
                        modules.offer(file.name).all.add(unit);
                    } else if (module instanceof Ref.Lib(String p)) {
                        known.stream().filter(k -> k.startsWith(p + ".") && k.indexOf('.', p.length() + 1) < 0)
                                .forEach(k -> bind(scope, k.substring(p.length() + 1), new Ref.Lib(k)));
                    }
                }
            }
            case "function_definition" -> {
                String name = n.child("name").text();
                bind(scope, name, new Ref.Function(scope.unit.name, within(scope, name)));
            }
            case "class_definition" -> bind(scope, n.child("name").text(), describe(n, scope));
            case "assignment", "named_expression" -> {
                Node left = n.child(n.is("assignment") ? "left" : "name");
                Node right = n.child(n.is("assignment") ? "right" : "value");
                targets(left, right, scope);
                if (left.is("identifier")) {
                    scope.names.get(left.text()).kind = typeName(n.child("type"));
                }
                if (right != null) {
                    declare(right, scope);
                }
            }
            case "augmented_assignment" -> targets(n.child("left"), null, scope);
            case "for_statement", "for_in_clause" -> {
                targets(n.child("left"), null, scope);
                n.forEach(c -> declare(c, scope));
            }
            case "as_pattern" -> {
                Node target = n.first("as_pattern_target");
                if (target != null && !target.children().isEmpty()) {
                    targets(target.children().getFirst(), n.children().getFirst(), scope);
                }
            }
            case "global_statement" -> n.ofType("identifier").forEach(i -> scope.names.remove(i.text()));
            case "lambda" -> {
            }
            default -> n.forEach(c -> declare(c, scope));
        }
    }

    private static String within(Scope scope, String name) {
        return scope.method.name.equals(START) ? name : scope.method.name + "." + name;
    }

    private static Node typeName(Node type) {
        Node name = type == null || type.children().isEmpty() ? null : type.children().getFirst();
        return name != null && name.is("identifier", "attribute") ? name : null;
    }

    private static void targets(Node target, Node value, Scope scope) {
        if (target.is("identifier")) {
            give(scope, target.text(), value, List.of());
        } else if (target.is("pattern_list", "tuple_pattern", "list_pattern", "list_splat_pattern")) {
            target.forEach(c -> targets(c, null, scope));
        }
    }

    private Ref.Kind describe(Node n, Scope scope) {
        String unit = file.name + "$" + n.child("name").text();
        Modules.ClassInfo info = modules.info(unit);
        for (Node m : n.child("body").children()) {
            Node def = m.is("decorated_definition") ? m.child("definition") : m;
            if (def.is("function_definition")) {
                info.methods.add(def.child("name").text());
            } else if (def.is("expression_statement") && !def.children().isEmpty() && def.children().getFirst().is("assignment")
                    && def.children().getFirst().child("left").is("identifier")) {
                info.fields.add(def.children().getFirst().child("left").text());
            }
        }
        if (info.supers.isEmpty() && n.child("superclasses") != null) {
            for (Node s : n.child("superclasses").children()) {
                Ref above = s.is("keyword_argument") ? null : ref(s, scope);
                if (above != null) {
                    info.supers.add(above);
                }
            }
        }
        return new Ref.Kind(unit);
    }

    @Override
    void exports(Node root) {
        Modules.Offer offer = modules.offer(file.name);
        for (String name : top.names.keySet()) {
            Binding b = top.names.get(name);
            Ref ref = b.ref != null ? b.ref : known(name, top);
            offer.names.put(name, ref);
        }
    }

    // ---------------------------------------------------------------- what an expression stands for

    @Override
    Ref ref(Node n, Scope scope) {
        if (n == null) {
            return null;
        }
        switch (n.type()) {
            case "identifier" -> {
                if (n.text().equals(scope.self) && scope.owner != null) {
                    return new Ref.Instance(scope.owner);
                }
                return home(n.text(), scope) == null ? passed(n.text()) : known(n.text(), scope, n.line());
            }
            case "attribute" -> {
                Ref owner = ref(n.child("object"), scope);
                return owner == null ? null : step(owner, n.child("attribute").text());
            }
            case "call" -> {
                Node function = n.child("function");
                if (function.is("identifier") && function.text().equals("super") && scope.owner != null) {
                    for (Ref above : modules.info(scope.owner).supers) {
                        if (modules.settle(above) instanceof Ref.Kind(String unit)) {
                            return new Ref.Instance(unit);
                        }
                    }
                    return null;
                }
                return switch (ref(function, scope)) {
                    case Ref.Lib(String p) -> new Ref.Lib(p + "()");
                    case Ref.Kind(String unit) -> new Ref.Instance(unit);
                    case null, default -> null;
                };
            }
            case "parenthesized_expression", "await" -> {
                return n.children().isEmpty() ? null : ref(n.children().getFirst(), scope);
            }
            case "conditional_expression" -> {
                Ref first = ref(n.children().getFirst(), scope);
                return first != null && !(first instanceof Ref.Variable) ? first : ref(n.children().getLast(), scope);
            }
            default -> {
                return null;
            }
        }
    }

    private Ref step(Ref owner, String name) {
        if (modules.settle(owner) instanceof Ref.Module(String unit)) {
            Ref offered = modules.offered(unit, name);
            return offered != null ? offered : at(unit.substring(4).replace('.', '/') + "/" + name);
        }
        return modules.member(owner, name);
    }

    /** A name that came in through {@code from file import *}. */
    private Ref passed(String name) {
        for (String unit : modules.offer(file.name).all) {
            Ref found = modules.offered(unit, name);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- statements

    @Override
    Expr walk(Node n, Scope scope) {
        if (n == null) {
            return null;
        }
        switch (n.type()) {
            case "import_statement", "import_from_statement", "global_statement", "nonlocal_statement", "type" -> {
                return null;
            }
            case "function_definition" -> {
                function(n, within(scope, n.child("name").text()), scope.unit, scope, false);
                return null;
            }
            case "class_definition" -> {
                kind(n, scope);
                return null;
            }
            case "if_statement" -> {
                walk(n.child("condition"), scope);
                List<Node> others = n.all("alternative");
                either(scope, () -> walk(n.child("consequence"), scope), () -> others.forEach(o -> maybe(scope, () -> walk(o, scope))));
                return null;
            }
            case "for_statement" -> {
                Expr all = walk(n.child("right"), scope);
                loop(scope, () -> {
                    assign(n.child("left"), new Expr.Element(solid(all, n.line()), null, n.line()), scope);
                    walk(n.child("body"), scope);
                });
                walk(n.child("alternative"), scope);
                return null;
            }
            case "while_statement" -> {
                loop(scope, () -> n.forEach(c -> walk(c, scope)));
                return null;
            }
            case "try_statement" -> {
                n.forEach(c -> {
                    if (c.is("finally_clause")) {
                        walk(c, scope);
                    } else {
                        maybe(scope, () -> walk(c, scope));
                    }
                });
                return null;
            }
            case "case_clause" -> {
                maybe(scope, () -> walk(n.child("consequence"), scope));
                return null;
            }
            case "return_statement" -> {
                if (!n.children().isEmpty()) {
                    scope.method.returns.add(solid(walk(n.children().getFirst(), scope), n.line()));
                }
                return null;
            }
            case "expression_statement", "block", "module", "else_clause", "except_clause", "finally_clause", "with_statement", "with_clause",
                 "with_item", "decorated_definition", "decorator" -> {
                n.forEach(c -> walk(c, scope));
                return null;
            }
            default -> {
                return expression(n, scope);
            }
        }
    }

    private void assign(Node target, Expr value, Scope scope) {
        int line = target.line();
        switch (target.type()) {
            case "identifier" -> {
                if (scope.owner != null && scope.unit.name.equals(scope.owner) && scope.method.name.equals(START)) {
                    field(scope.unit, target.text(), line); // the body of a class
                    scope.method.assignments.add(new Assignment(target.text(), true, value, scope.here(), line));
                }
                assign(target.text(), value, scope, line);
            }
            case "pattern_list", "tuple_pattern", "list_pattern" -> {
                for (int i = 0; i < target.children().size(); i++) {
                    assign(target.children().get(i), new Expr.Element(value, new Expr.Literal(i, line), line), scope);
                }
            }
            case "attribute" -> {
                Node object = target.child("object");
                String name = target.child("attribute").text();
                if (object.is("identifier") && object.text().equals(scope.self) && scope.owner != null) {
                    units.stream().filter(u -> u.name.equals(scope.owner)).findFirst().ifPresent(u -> field(u, name, line));
                    scope.method.assignments.add(new Assignment(name, true, value, scope.here(), line));
                } else if (ref(object, scope) instanceof Ref.Lib(String p)) {
                    // Setting an option on a library's object, such as context.minimum_version, is a call in all but form.
                    record(new Expr.Call(null, p, name + "=", List.of(value), true, line, null), scope);
                } else if (object.is("identifier")) {
                    record(new Expr.Call(read(object.text(), scope, line), null, name + "=", List.of(value), false, line, null), scope);
                }
            }
            case "subscript" -> {
                Node object = target.child("value");
                if (object.is("identifier") && target.child("subscript") != null) {
                    assignMember(object.text(), solid(walk(target.child("subscript"), scope), line), value, scope, line);
                }
            }
            default -> {
            }
        }
    }

    // ---------------------------------------------------------------- functions and classes

    private void function(Node n, String name, CodeUnit unit, Scope outer, boolean method) {
        List<Param> params = new ArrayList<>();
        List<Node> kinds = new ArrayList<>();
        String self = null;
        boolean rest = false;
        boolean first = true;
        for (Node p : n.child("parameters") == null ? List.<Node>of() : n.child("parameters").children()) {
            Node called = p.child("name") != null ? p.child("name") : p.is("identifier") ? p : p.first("identifier");
            if (called == null || p.is("dictionary_splat_pattern", "keyword_separator", "positional_separator")) {
                continue;
            }
            if (first && method) {
                self = called.text();
                first = false;
                continue;
            }
            first = false;
            rest |= p.is("list_splat_pattern");
            params.add(new Param(called.text(), null, p.child("value") == null ? null : walk(p.child("value"), outer)));
            kinds.add(typeName(p.child("type")));
        }
        Scope scope = function(unit, name, params, false, n.line(), outer);
        if (method) {
            scope.self = self;
        }
        for (int i = 0; i < params.size(); i++) {
            scope.names.get(params.get(i).name()).kind = kinds.get(i);
        }
        Node body = n.child("body");
        body(() -> {
            declare(body, scope);
            if (n.is("lambda")) {
                scope.method.returns.add(solid(walk(body, scope), n.line()));
            } else {
                walk(body, scope);
            }
        });
    }

    private void kind(Node n, Scope outer) {
        String name = n.child("name").text();
        String unitName = file.name + "$" + name;
        describe(n, outer);
        CodeUnit unit = kind(unitName, name, modules.info(unitName).supers, n.line());
        Scope scope = new Scope(outer, unit, unit.methods.getFirst());
        scope.owner = unitName;
        scope.self = null;
        for (Node m : n.child("body").children()) {
            Node def = m.is("decorated_definition") ? m.child("definition") : m;
            if (def.is("function_definition")) {
                String method = def.child("name").text();
                boolean fixed = m.is("decorated_definition") && m.ofType("decorator").stream().anyMatch(d -> d.text().equals("@staticmethod"));
                function(def, method.equals("__init__") ? "<init>" : method, unit, outerOf(scope), !fixed);
            } else {
                if (def.is("expression_statement")) {
                    declareInClass(def, scope);
                }
                walk(m, scope);
            }
        }
    }

    /** Names in the body of a class are not visible in its methods, except through the class. */
    private static Scope outerOf(Scope kind) {
        Scope scope = new Scope(kind.parent, kind.unit, kind.parent.method);
        scope.owner = kind.owner;
        return scope;
    }

    private void declareInClass(Node statement, Scope scope) {
        for (Node a : statement.ofType("assignment")) {
            if (a.child("left").is("identifier")) {
                give(scope, a.child("left").text(), a.child("right"), List.of());
            }
        }
    }

    // ---------------------------------------------------------------- expressions

    private static Expr solid(Expr e, int line) {
        return e == null ? new Expr.Unknown("a value", line) : e;
    }

    private static Expr choice(int line, Expr... values) {
        List<Expr.Case> cases = new ArrayList<>();
        for (Expr v : values) {
            cases.add(new Expr.Case(List.of(), solid(v, line)));
        }
        return new Expr.Choice(null, cases, line);
    }

    private Expr expression(Node n, Scope scope) {
        int line = n.line();
        switch (n.type()) {
            case "parenthesized_expression", "await" -> {
                return n.children().isEmpty() ? null : walk(n.children().getFirst(), scope);
            }
            case "string" -> {
                return text(n, scope);
            }
            case "concatenated_string" -> {
                Expr all = null;
                for (Node part : n.children()) {
                    Expr next = text(part, scope);
                    all = all == null ? next : new Expr.Concat(all, next, line);
                }
                return all;
            }
            case "integer" -> {
                try {
                    return new Expr.Literal(Integer.decode(n.text().replace("_", "").replaceFirst("^0[oO]", "0")), line);
                } catch (NumberFormatException e) {
                    return new Expr.Unknown("a number", line);
                }
            }
            case "true", "false" -> {
                return new Expr.Literal(n.is("true"), line);
            }
            case "none" -> {
                return new Expr.Literal(null, line);
            }
            case "identifier" -> {
                if (n.text().equals(scope.self) && scope.owner != null) {
                    return new Expr.This(scope.owner, line);
                }
                Ref passed = home(n.text(), scope) == null ? passed(n.text()) : null;
                return passed != null ? value(passed, n.text(), scope, line) : read(n.text(), scope, line);
            }
            case "assignment" -> {
                Node right = n.child("right");
                if (right == null) {
                    return null; // a type without a value
                }
                Expr value = solid(walk(right, scope), line);
                assign(n.child("left"), value, scope);
                return value;
            }
            case "named_expression" -> {
                Expr value = solid(walk(n.child("value"), scope), line);
                assign(n.child("name"), value, scope);
                return value;
            }
            case "augmented_assignment" -> {
                Expr before = walk(n.child("left"), scope);
                Expr right = walk(n.child("right"), scope);
                Expr after = n.child("operator").text().equals("+=") ? new Expr.Concat(solid(before, line), solid(right, line), line)
                        : new Expr.Unknown("a calculation", line);
                if (n.child("left").is("identifier")) {
                    assign(n.child("left"), after, scope);
                }
                return after;
            }
            case "as_pattern" -> {
                Expr value = solid(walk(n.children().getFirst(), scope), line);
                Node target = n.first("as_pattern_target");
                if (target != null && !target.children().isEmpty()) {
                    assign(target.children().getFirst(), value, scope);
                }
                return value;
            }
            case "list", "tuple", "set", "expression_list" -> {
                List<Expr> elements = new ArrayList<>();
                for (Node e : n.children()) {
                    elements.add(e.is("list_splat") ? new Expr.Element(solid(walk(e.children().getFirst(), scope), line), null, line)
                            : solid(walk(e, scope), line));
                }
                return new Expr.ArrayOf(elements, line);
            }
            case "dictionary" -> {
                List<Expr.Member> members = new ArrayList<>();
                for (Node m : n.children()) {
                    if (m.is("pair")) {
                        members.add(new Expr.Member(solid(walk(m.child("key"), scope), line), solid(walk(m.child("value"), scope), line)));
                    } else if (m.is("dictionary_splat")) {
                        members.add(new Expr.Member(null, solid(walk(m.children().getFirst(), scope), line)));
                    }
                }
                return new Expr.Dict(members, line);
            }
            case "list_comprehension", "set_comprehension", "generator_expression", "dictionary_comprehension" -> {
                n.ofType("for_in_clause").forEach(c -> assign(c.child("left"),
                        new Expr.Element(solid(walk(c.child("right"), scope), line), null, line), scope));
                n.ofType("if_clause").forEach(c -> c.forEach(i -> walk(i, scope)));
                Expr element = walk(n.child("body"), scope);
                return n.is("dictionary_comprehension") ? new Expr.Unknown("a computed dictionary", line)
                        : new Expr.ArrayOf(List.of(solid(element, line)), line);
            }
            case "conditional_expression" -> {
                walk(n.children().get(1), scope);
                return choice(line, walk(n.children().getFirst(), scope), walk(n.children().getLast(), scope));
            }
            case "boolean_operator" -> {
                Expr left = walk(n.child("left"), scope);
                Expr right = walk(n.child("right"), scope);
                return n.child("operator").text().equals("or") ? choice(line, left, right) : right;
            }
            case "binary_operator" -> {
                Expr left = solid(walk(n.child("left"), scope), line);
                Expr right = solid(walk(n.child("right"), scope), line);
                return switch (n.child("operator").text()) {
                    case "+" -> new Expr.Concat(left, right, line);
                    case "%" -> formatted(left, right, line);
                    default -> new Expr.Unknown("a calculation", line);
                };
            }
            case "lambda" -> {
                function(n, nameless(scope), scope.unit, scope, false);
                return new Expr.Unknown("a function", line);
            }
            case "attribute" -> {
                return attribute(n, scope);
            }
            case "subscript" -> {
                Expr index = solid(walk(n.child("subscript"), scope), line);
                if (ref(n.child("value"), scope) instanceof Ref.Lib(String p) && p.equals("py:os.environ")) {
                    return new Expr.Unknown("an environment variable", line);
                }
                return new Expr.Element(solid(walk(n.child("value"), scope), line), index, line);
            }
            case "call" -> {
                return call(n, scope);
            }
            case "keyword_argument" -> {
                return new Expr.Named(n.child("name").text(), solid(walk(n.child("value"), scope), line), line);
            }
            default -> {
                n.forEach(c -> walk(c, scope));
                return new Expr.Unknown("a " + n.type().replace('_', ' '), line);
            }
        }
    }

    private static Expr formatted(Expr pattern, Expr value, int line) {
        if (!(pattern instanceof Expr.Literal(String text, int l))) {
            return new Expr.Unknown("a calculation", line);
        }
        List<Expr> values = value instanceof Expr.ArrayOf a ? a.elements() : List.of(value);
        Expr all = null;
        int from = 0;
        int index = 0;
        Matcher m = FORMAT.matcher(text);
        while (m.find()) {
            Expr part = m.group(1) != null || index >= values.size() ? new Expr.Unknown("formatted text", line) : values.get(index++);
            all = new Expr.Concat(new Expr.Concat(all == null ? new Expr.Literal("", line) : all, new Expr.Literal(text.substring(from, m.start()), line), line), part, line);
            from = m.end();
        }
        return all == null ? pattern : new Expr.Concat(all, new Expr.Literal(text.substring(from), line), line);
    }

    private Expr text(Node n, Scope scope) {
        int line = n.line();
        Expr all = null;
        for (Node part : n.children()) {
            Expr next = switch (part.type()) {
                case "interpolation" -> solid(walk(part.child("expression"), scope), line);
                case "string_content" -> new Expr.Literal(JsLowering.unescape(part.text()), line);
                default -> null;
            };
            if (next != null) {
                all = all == null ? next : new Expr.Concat(all, next, line);
            }
        }
        return all == null ? new Expr.Literal("", line) : all;
    }

    private Expr attribute(Node n, Scope scope) {
        int line = n.line();
        Node object = n.child("object");
        String name = n.child("attribute").text();
        Ref ref = ref(n, scope);
        if (ref instanceof Ref.Lib(String p) && !p.contains("()")) {
            return library(p, scope, line);
        }
        if (object.is("identifier") && object.text().equals(scope.self) && scope.owner != null) {
            return new Expr.Field(new Expr.This(scope.owner, line), scope.owner, name, true, line);
        }
        if (ref instanceof Ref.Variable(String unit, String field)) {
            Expr target = ref(object, scope) instanceof Ref.Instance ? walk(object, scope) : null;
            return new Expr.Field(target instanceof Expr.Unknown ? null : target, unit, field, true, line);
        }
        return new Expr.Field(solid(walk(object, scope), line), null, name, false, line);
    }

    private List<Expr> arguments(Node n, Scope scope) {
        List<Expr> args = new ArrayList<>();
        Node list = n.child("arguments");
        if (list == null || !list.is("argument_list")) {
            walk(list, scope);
            return args;
        }
        for (Node a : list.children()) {
            if (a.is("list_splat", "dictionary_splat")) {
                Expr copied = solid(walk(a.children().getFirst(), scope), a.line());
                if (copied instanceof Expr.Dict d) {
                    d.members().stream().filter(m -> m.key() instanceof Expr.Literal).forEach(m ->
                            args.add(new Expr.Named(String.valueOf(((Expr.Literal) m.key()).value()), m.value(), a.line())));
                } else {
                    args.add(a.is("list_splat") ? new Expr.Unknown("a list of arguments", a.line())
                            : new Expr.Named("**", copied, a.line()));
                }
            } else {
                args.add(solid(walk(a, scope), a.line()));
            }
        }
        return args;
    }

    private Expr call(Node n, Scope scope) {
        int line = n.line();
        Node function = n.child("function");
        Ref callee = ref(function, scope);
        if (function.is("call") && function.child("function").text().equals("getattr") && home("getattr", scope) == null) {
            List<Expr> inner = arguments(function, scope); // getattr(hashlib, name)(data)
            if (inner.size() >= 2 && ref(function.child("arguments").children().getFirst(), scope) instanceof Ref.Lib(String p)) {
                List<Expr> args = new ArrayList<>(List.of(inner.get(1)));
                args.addAll(arguments(n, scope));
                return call(new Ref.Lib(p + ".[]"), null, "[]", args, line, scope);
            }
            return new Expr.Unknown("the result of a call", line);
        }
        List<Expr> args = arguments(n, scope);
        String said = function.text();
        if (function.is("identifier") && home(said, scope) == null) {
            switch (said) {
                case "str", "int", "list", "tuple", "set", "sorted", "frozenset", "bytes" -> {
                    return args.isEmpty() ? new Expr.Literal("", line) : args.getFirst();
                }
                case "dict" -> {
                    return new Expr.Dict(args.stream().map(a -> a instanceof Expr.Named(String name, Expr value, int l)
                            ? new Expr.Member(new Expr.Literal(name, l), value) : new Expr.Member(null, a)).toList(), line);
                }
                case "getattr" -> {
                    if (args.size() >= 2 && ref(n.child("arguments").children().getFirst(), scope) instanceof Ref.Lib(String p)) {
                        return call(new Ref.Lib(p + ".[]"), null, "[]", List.of(args.get(1)), line, scope);
                    }
                }
                default -> {
                }
            }
        }
        if (callee instanceof Ref.Lib(String p) && p.matches("py:(os\\.(environ\\.get|getenv)|decouple\\.config)")) {
            Expr setting = new Expr.Unknown("an environment variable", line);
            return args.size() < 2 ? setting : choice(line, args.get(1) instanceof Expr.Named given ? given.value() : args.get(1), setting);
        }
        int at = function.is("attribute") ? function.child("attribute").line() : line;
        String name = function.is("attribute") ? function.child("attribute").text() : null;
        Expr target = null;
        if (name != null) {
            Node object = function.child("object");
            Ref owner = ref(object, scope);
            boolean plain = owner instanceof Ref.Module || owner instanceof Ref.Kind || owner instanceof Ref.Lib(String p) && !p.contains("()");
            target = plain ? null : walk(object, scope);
            if (name.equals("format") && target instanceof Expr.Literal(String text, int l) && args.stream().noneMatch(a -> a instanceof Expr.Named)) {
                return formatted(new Expr.Literal(text.replace("%", "").replaceAll("\\{\\d*(:[^}]*)?}", "%s"), l), new Expr.ArrayOf(args, line), line);
            }
        } else if (!function.is("identifier")) {
            walk(function, scope);
        }
        if (callee instanceof Ref.Function(String unit, String method) && method.equals("__init__")) {
            callee = new Ref.Function(unit, "<init>"); // super().__init__(...)
        }
        return call(callee, target, callee == null && name != null ? TEXT.getOrDefault(name, name) : name, args, at, scope);
    }
}
