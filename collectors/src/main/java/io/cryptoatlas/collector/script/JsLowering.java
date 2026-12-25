package io.cryptoatlas.collector.script;

import io.cryptoatlas.collector.code.CodeUnit;
import io.cryptoatlas.collector.code.CodeUnit.Assignment;
import io.cryptoatlas.collector.code.CodeUnit.Param;
import io.cryptoatlas.collector.code.Expr;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** JavaScript and TypeScript, with or without JSX. */
final class JsLowering extends Lowering {

    private static final List<String> ENDINGS = List.of("", ".ts", ".tsx", ".js", ".jsx", ".mjs", ".cjs", ".mts", ".cts", ".vue", ".svelte",
            "/index.ts", "/index.tsx", "/index.js", "/index.jsx", "/index.mjs", "/index.cjs");
    private static final Set<String> GLOBAL_OBJECTS = Set.of("window", "globalThis", "self", "global");
    /** Array methods that call a function with each element. */
    private static final Set<String> EACH = Set.of("map", "forEach", "filter", "some", "every", "find", "flatMap");
    private static final String[] FUNCTIONS = {"arrow_function", "function_expression", "function", "generator_function", "method_definition",
            "function_declaration", "generator_function_declaration"};
    private static final String[] WRAPPERS = {"parenthesized_expression", "await_expression", "as_expression", "satisfies_expression", "non_null_expression"};
    private static final String[] CLASSES = {"class_declaration", "abstract_class_declaration", "class"};

    JsLowering(String path, boolean test, Modules modules) {
        super(unitOf(path), path, test, modules);
    }

    static String unitOf(String path) {
        return "js:/" + path.replace('.', '_'); // no dots, so that a path never looks like a member of something
    }

    private Ref module(String specifier) {
        String folder = path.contains("/") ? path.substring(0, path.lastIndexOf('/')) : "";
        List<String> tries = new ArrayList<>();
        if (specifier.startsWith(".")) {
            tries.add(normalize(folder.isEmpty() ? specifier : folder + "/" + specifier));
        } else if (specifier.startsWith("/")) {
            tries.add(specifier.substring(1));
        } else {
            tries.add(specifier); // a path from the project's top, as a base URL allows
        }
        for (String t : tries) {
            // A TypeScript file imports its neighbour under the name that the compiled file will have.
            for (String base : List.of(t, t.replaceFirst("\\.[mc]?jsx?$", ""))) {
                for (String ending : ENDINGS) {
                    if (modules.has(base + ending)) {
                        return new Ref.Module(unitOf(base + ending));
                    }
                }
            }
        }
        if (specifier.startsWith("@/") || specifier.startsWith("~/") || specifier.startsWith("src/") || specifier.startsWith("app/")) {
            String rest = specifier.replaceFirst("^[@~]/", "");
            for (String ending : ENDINGS) {
                List<String> found = modules.endingWith(rest + ending);
                if (found.size() == 1) {
                    return new Ref.Module(unitOf(found.getFirst()));
                }
            }
        }
        return new Ref.Lib(Names.jsModule(specifier));
    }

    private static String normalize(String path) {
        List<String> parts = new ArrayList<>();
        for (String part : path.split("/")) {
            if (part.equals("..") && !parts.isEmpty()) {
                parts.removeLast();
            } else if (!part.equals(".") && !part.isEmpty()) {
                parts.add(part);
            }
        }
        return String.join("/", parts);
    }

    /** What {@code require("x")} and {@code import x from "x"} give. */
    private static Ref whole(Ref module) {
        return module instanceof Ref.Module(String unit) ? new Ref.Import(unit, Modules.WHOLE) : module;
    }

    private static Ref named(Ref module, String name) {
        return switch (module) {
            case Ref.Lib(String p) -> new Ref.Lib(Names.canonical(p + "." + name));
            case Ref.Module(String unit) -> new Ref.Import(unit, name);
            default -> null;
        };
    }

    // ---------------------------------------------------------------- declarations

    @Override
    void declare(Node n, Scope scope) {
        if (n.is(FUNCTIONS) && !n.is("function_declaration", "generator_function_declaration")) {
            return;
        }
        switch (n.type()) {
            case "import_statement" -> imports(n, scope);
            case "function_declaration", "generator_function_declaration" -> {
                if (n.child("name") != null) {
                    String name = n.child("name").text();
                    bind(scope, name, new Ref.Function(scope.unit.name, within(scope, name)));
                    functions(scope.unit).add(within(scope, name));
                }
            }
            case "class_declaration", "abstract_class_declaration" -> bind(scope, n.child("name").text(), describe(n, n.child("name").text(), scope));
            case "enum_declaration" -> {
                String name = n.child("name").text();
                String unit = file.name + "$" + name;
                enumMembers(n).forEach(m -> modules.info(unit).fields.add(m.name()));
                bind(scope, name, new Ref.Kind(unit));
            }
            case "variable_declarator" -> {
                Node name = n.child("name");
                Node value = n.child("value");
                pattern(name, value, List.of(), scope);
                if (name.is("identifier")) {
                    scope.names.get(name.text()).kind = typeName(n.child("type"));
                    functionsIn(name.text(), value, scope);
                    if (value != null && value.is("class")) {
                        Binding b = scope.names.get(name.text());
                        b.ref = describe(value, name.text(), scope);
                    }
                    if (value != null && value.is(FUNCTIONS)) {
                        Binding b = scope.names.get(name.text());
                        b.ref = new Ref.Function(scope.unit.name, within(scope, name.text()));
                        functions(scope.unit).add(within(scope, name.text()));
                    }
                }
                if (value != null) {
                    declare(value, scope);
                }
            }
            case "assignment_expression", "augmented_assignment_expression" -> {
                Node left = n.child("left");
                Node right = n.child("right");
                if (left.is("identifier") && home(left.text(), scope) == scope) {
                    give(scope, left.text(), n.is("assignment_expression") ? right : null, List.of());
                } else if (left.is("member_expression")) {
                    member(left, right, scope);
                }
                if (right != null) {
                    declare(right, scope);
                }
            }
            case "for_in_statement" -> {
                Node left = n.child("left");
                if (left != null && left.is("identifier") && n.child("kind") != null) {
                    give(scope, left.text(), null, List.of());
                } else if (left != null) {
                    pattern(left, null, List.of(), scope);
                }
                n.forEach(c -> declare(c, scope));
            }
            case "catch_clause" -> {
                if (n.child("parameter") != null) {
                    pattern(n.child("parameter"), null, List.of(), scope);
                }
                n.forEach(c -> declare(c, scope));
            }
            default -> n.forEach(c -> declare(c, scope));
        }
    }

    private Set<String> functions(CodeUnit unit) {
        return modules.offer(unit.name).functions;
    }

    /** The name of a function that is written inside another one. */
    private static String within(Scope scope, String name) {
        return scope.method.name.equals(START) ? name : scope.method.name + "." + name;
    }

    private static Node typeName(Node annotation) {
        return annotation == null ? null : annotation.is("type_annotation") ? annotation.first("type_identifier") : annotation;
    }

    private void imports(Node n, Scope scope) {
        Node required = n.first("import_require_clause"); // import x = require("x")
        if (required != null) {
            Node source = required.child("source") != null ? required.child("source") : required.first("string");
            bind(scope, required.first("identifier").text(), whole(module(unquote(source))));
            return;
        }
        Node source = n.child("source");
        Node clause = n.first("import_clause");
        if (source == null || clause == null) {
            return;
        }
        Ref module = module(unquote(source));
        for (Node c : clause.children()) {
            switch (c.type()) {
                case "identifier" -> bind(scope, c.text(), module instanceof Ref.Module(String unit) ? new Ref.Import(unit, "default") : module);
                case "namespace_import" -> bind(scope, c.first("identifier").text(), module);
                case "named_imports" -> c.ofType("import_specifier").forEach(s -> {
                    String name = unquote(s.child("name"));
                    bind(scope, s.child("alias") == null ? name : s.child("alias").text(), named(module, name));
                });
                default -> {
                }
            }
        }
    }

    /** Names in {@code const {a, b: c} = value}. */
    private void pattern(Node p, Node value, List<String> members, Scope scope) {
        switch (p.type()) {
            case "identifier", "shorthand_property_identifier_pattern" -> give(scope, p.text(), value, members);
            case "object_pattern" -> {
                for (Node c : p.children()) {
                    switch (c.type()) {
                        case "shorthand_property_identifier_pattern" -> give(scope, c.text(), value, plus(members, c.text()));
                        case "pair_pattern" -> pattern(c.child("value"), value, plus(members, key(c.child("key"))), scope);
                        case "object_assignment_pattern" -> pattern(c.child("left"), value, plus(members, c.child("left").text()), scope);
                        default -> c.forEach(i -> pattern(i, null, List.of(), scope));
                    }
                }
            }
            case "assignment_pattern", "object_assignment_pattern" -> pattern(p.child("left"), value, members, scope);
            default -> p.forEach(c -> pattern(c, null, List.of(), scope));
        }
    }

    private static List<String> plus(List<String> members, String name) {
        List<String> longer = new ArrayList<>(members);
        longer.add(String.valueOf(name));
        return longer;
    }

    /** {@code exports.hash = ...} and {@code Vault.prototype.hash = ...}. */
    private void member(Node left, Node right, Scope scope) {
        String chain = left.text().replaceAll("\\s", "");
        String name = left.child("property").text();
        if (right != null && right.is(FUNCTIONS) && scope.file() && chain.matches("[\\w$]+(\\.[\\w$]+)+")) {
            functions(file).add(chain);
        }
        if (chain.matches("[\\w$]+\\.prototype\\.[\\w$]+") && right != null && right.is(FUNCTIONS)) {
            modules.info(file.name + "$" + chain.substring(0, chain.indexOf('.'))).methods.add(name);
        }
    }

    /** Functions kept in an object, such as {@code const api = {hash() {...}}}. */
    private void functionsIn(String name, Node object, Scope scope) {
        if (object == null || !object.is("object") || !scope.file()) {
            return;
        }
        for (Node m : object.children()) {
            Node value = m.is("pair") ? m.child("value") : m;
            if (value.is(FUNCTIONS)) {
                functions(file).add(name + "." + key(m.is("pair") ? m.child("key") : m.child("name")));
            }
        }
    }

    private Ref.Kind describe(Node n, String name, Scope scope) {
        String unit = file.name + "$" + name;
        Modules.ClassInfo info = modules.info(unit);
        for (Node m : n.child("body").children()) {
            if (m.is("method_definition")) {
                String method = key(m.child("name"));
                if (method.equals("constructor")) {
                    for (Node p : m.child("parameters").children()) {
                        if (p.first("accessibility_modifier") != null && p.child("pattern") != null) {
                            info.fields.add(p.child("pattern").text());
                            holds(info, p.child("pattern").text(), p.child("type"), scope);
                        }
                    }
                }
                info.methods.add(method);
            } else if (m.is("field_definition", "public_field_definition")) {
                Node named = m.child("property") != null ? m.child("property") : m.child("name");
                boolean function = m.child("value") != null && m.child("value").is(FUNCTIONS);
                (function ? info.methods : info.fields).add(key(named));
                holds(info, key(named), m.child("type"), scope);
            }
        }
        if (info.supers.isEmpty()) {
            Node parent = parent(n);
            Ref above = parent == null ? null : ref(parent, scope);
            if (above != null) {
                info.supers.add(above);
            }
        }
        return new Ref.Kind(unit);
    }

    /** {@code private subtle: SubtleCrypto}: whatever object it is given, its methods are those of the library. */
    private static void holds(Modules.ClassInfo info, String field, Node annotation, Scope scope) {
        Node type = typeName(annotation);
        Ref library = type == null || home(type.text(), scope) != null ? null : Names.jsType(type.text());
        if (library != null) {
            info.libraries.put(field, library);
        }
    }

    private static Node parent(Node kind) {
        Node heritage = kind.first("class_heritage");
        if (heritage == null || heritage.children().isEmpty()) {
            return null;
        }
        Node clause = heritage.first("extends_clause");
        return clause != null ? clause.child("value") : heritage.first("implements_clause") != null ? null : heritage.children().getFirst();
    }

    private record EnumMember(String name, Node value, int line) {
    }

    private static List<EnumMember> enumMembers(Node n) {
        List<EnumMember> members = new ArrayList<>();
        for (Node m : n.child("body").children()) {
            if (m.is("enum_assignment")) {
                members.add(new EnumMember(key(m.child("name")), m.child("value"), m.line()));
            } else {
                members.add(new EnumMember(key(m), null, m.line()));
            }
        }
        return members;
    }

    // ---------------------------------------------------------------- what the file offers

    @Override
    void exports(Node root) {
        Modules.Offer offer = modules.offer(file.name);
        for (Node n : root.children()) {
            if (n.is("export_statement")) {
                exported(n, offer);
            } else {
                commonJs(n, offer);
            }
        }
    }

    private void exported(Node n, Modules.Offer offer) {
        Ref source = n.child("source") == null ? null : module(unquote(n.child("source")));
        Node clause = n.first("export_clause");
        if (clause != null) {
            for (Node s : clause.ofType("export_specifier")) {
                String name = unquote(s.child("name"));
                Ref what = source != null ? named(source, name) : own(name);
                offer.names.put(s.child("alias") == null ? name : unquote(s.child("alias")), what);
            }
            return;
        }
        if (source != null) {
            Node namespace = n.first("namespace_export");
            if (namespace != null && namespace.first("identifier") != null) {
                offer.names.put(namespace.first("identifier").text(), source);
            } else if (source instanceof Ref.Module(String unit)) {
                offer.all.add(unit);
            }
            return;
        }
        Node declaration = n.child("declaration");
        Node value = n.child("value");
        if (declaration != null) {
            boolean main = n.first("default") != null;
            for (String name : declared(declaration)) {
                offer.names.put(name, own(name));
                if (main && declaration.child("name") != null) {
                    offer.names.putIfAbsent("default", own(name));
                }
            }
        } else if (value != null) {
            offer.names.put("default", offered("default", value));
        }
    }

    private static List<String> declared(Node declaration) {
        if (declaration.child("name") != null) {
            return List.of(declaration.child("name").text());
        }
        List<String> names = new ArrayList<>();
        for (Node d : declaration.ofType("variable_declarator")) {
            if (d.child("name").is("identifier")) {
                names.add(d.child("name").text());
            } else {
                d.child("name").forEach(c -> {
                    Node last = c.is("pair_pattern") ? c.child("value") : c.is("object_assignment_pattern") ? c.child("left") : c;
                    names.add(last.text());
                });
            }
        }
        return names;
    }

    private Ref own(String name) {
        Ref ref = known(name, top);
        return ref != null ? ref : new Ref.Variable(file.name, name);
    }

    /** A value that is exported under a name: a function, a class or an object gets that name inside the file too. */
    private Ref offered(String name, Node value) {
        if (value.is(FUNCTIONS)) {
            functions(file).add(name);
            return new Ref.Function(file.name, name);
        }
        if (value.is("class")) {
            return describe(value, name, top);
        }
        if (value.is("object")) {
            functionsIn(name, value, top);
            return new Ref.Variable(file.name, name);
        }
        Ref ref = ref(value, top);
        return ref != null ? ref : new Ref.Variable(file.name, name);
    }

    private void commonJs(Node n, Modules.Offer offer) {
        Node a = n.is("expression_statement") && !n.children().isEmpty() ? n.children().getFirst() : null;
        if (a == null || !a.is("assignment_expression") || !a.child("left").is("member_expression")) {
            return;
        }
        String left = a.child("left").text().replaceAll("\\s", "");
        Node right = a.child("right");
        if (right.is("assignment_expression")) { // module.exports = exports = something
            right = right.child("right");
        }
        if (left.equals("module.exports")) {
            if (right.is("object")) {
                for (Node m : right.children()) {
                    switch (m.type()) {
                        case "shorthand_property_identifier" -> offer.names.put(m.text(), own(m.text()));
                        case "pair" -> offer.names.put(key(m.child("key")), offered(key(m.child("key")), m.child("value")));
                        case "method_definition" -> offer.names.put(key(m.child("name")), offered(key(m.child("name")), m));
                        case "spread_element" -> {
                            if (ref(m.children().getFirst(), top) instanceof Ref.Module(String unit)) {
                                offer.all.add(unit);
                            }
                        }
                        default -> {
                        }
                    }
                }
            } else {
                offer.names.put(Modules.WHOLE, offered("exports", right));
            }
        } else if (left.matches("(module\\.)?exports\\.[\\w$]+")) {
            String name = left.substring(left.lastIndexOf('.') + 1);
            offer.names.put(name, offered(name, right));
        }
    }

    // ---------------------------------------------------------------- what an expression stands for

    @Override
    Ref ref(Node n, Scope scope) {
        if (n == null) {
            return null;
        }
        if (n.is(WRAPPERS) && !n.children().isEmpty()) {
            return ref(n.children().getFirst(), scope);
        }
        switch (n.type()) {
            case "identifier", "type_identifier", "shorthand_property_identifier" -> {
                if (home(n.text(), scope) != null) {
                    return known(n.text(), scope, n.line());
                }
                return n.is("type_identifier") ? Names.jsType(n.text()) : Names.jsGlobal(n.text());
            }
            case "this" -> {
                return scope.owner == null ? null : new Ref.Instance(scope.owner);
            }
            case "member_expression" -> {
                Node object = n.child("object");
                if (object.is("identifier") && GLOBAL_OBJECTS.contains(object.text()) && home(object.text(), scope) == null) {
                    return Names.jsGlobal(n.child("property").text());
                }
                Ref owner = ref(object, scope);
                return owner == null ? null : modules.member(owner, n.child("property").text());
            }
            case "subscript_expression" -> {
                Node index = n.child("index");
                Ref owner = index != null && index.is("string") ? ref(n.child("object"), scope) : null;
                return owner == null ? null : modules.member(owner, unquote(index));
            }
            case "new_expression" -> {
                return switch (ref(n.child("constructor"), scope)) {
                    case Ref.Lib(String p) -> new Ref.Lib(p + "()");
                    case Ref.Kind(String unit) -> new Ref.Instance(unit);
                    case null, default -> null;
                };
            }
            case "call_expression" -> {
                Node function = n.child("function");
                Node arguments = n.child("arguments");
                Node first = arguments == null || arguments.children().isEmpty() ? null : arguments.children().getFirst();
                if (function.is("identifier", "import") && function.text().matches("require|import") && first != null && first.is("string")
                        && home("require", scope) == null) {
                    Ref module = module(unquote(first));
                    return modules.settle(function.text().equals("require") ? wholeOr(module) : module);
                }
                if (first != null && function.text().matches("(\\w+\\.)?promisify|Object\\.freeze")) {
                    return ref(first, scope); // the same function or object in a different wrapping
                }
                return ref(function, scope) instanceof Ref.Lib(String p) ? new Ref.Lib(p + "()") : null;
            }
            case "binary_expression", "ternary_expression" -> {
                Ref left = ref(n.child(n.is("ternary_expression") ? "consequence" : "left"), scope);
                return left != null && !(left instanceof Ref.Variable) ? left : ref(n.child(n.is("ternary_expression") ? "alternative" : "right"), scope);
            }
            default -> {
                return null;
            }
        }
    }

    private Ref wholeOr(Ref module) {
        Ref all = modules.settle(whole(module));
        return all == null ? module : all;
    }

    // ---------------------------------------------------------------- statements

    @Override
    Expr walk(Node n, Scope scope) {
        if (n == null) {
            return null;
        }
        switch (n.type()) {
            case "import_statement", "function_signature", "ambient_declaration", "interface_declaration", "type_alias_declaration",
                 "type_annotation", "type_arguments", "type_parameters" -> {
                return null;
            }
            case "function_declaration", "generator_function_declaration" -> {
                String name = n.child("name") == null ? nameless(scope) : within(scope, n.child("name").text());
                function(n, name, scope.unit, scope, null);
                return null;
            }
            case "class_declaration", "abstract_class_declaration" -> {
                kind(n, n.child("name") == null ? "default" : n.child("name").text(), scope);
                return null;
            }
            case "enum_declaration" -> {
                enumeration(n, scope);
                return null;
            }
            case "variable_declarator" -> {
                Node name = n.child("name");
                Node value = n.child("value");
                if (value != null) {
                    if (name.is("identifier")) {
                        named(name.text(), value, scope, n.line());
                    } else {
                        assign(name, walk(value, scope), scope);
                    }
                }
                return null;
            }
            case "export_statement" -> {
                Node value = n.child("value");
                if (value != null) {
                    named("default", value, scope, n.line());
                } else if (n.child("declaration") != null) {
                    walk(n.child("declaration"), scope);
                }
                return null;
            }
            case "if_statement" -> {
                walk(n.child("condition"), scope);
                either(scope, () -> walk(n.child("consequence"), scope), () -> walk(n.child("alternative"), scope));
                return null;
            }
            case "switch_statement" -> {
                walk(n.child("value"), scope);
                n.child("body").forEach(c -> maybe(scope, () -> c.forEach(i -> walk(i, scope))));
                return null;
            }
            case "for_statement", "while_statement", "do_statement" -> {
                loop(scope, () -> n.forEach(c -> walk(c, scope)));
                return null;
            }
            case "for_in_statement" -> {
                Expr all = walk(n.child("right"), scope);
                loop(scope, () -> {
                    boolean values = n.child("operator") != null && n.child("operator").text().equals("of");
                    assign(n.child("left"), values && all != null ? new Expr.Element(all, null, n.line())
                            : new Expr.Unknown("the name of a member", n.line()), scope);
                    walk(n.child("body"), scope);
                });
                return null;
            }
            case "try_statement" -> {
                maybe(scope, () -> walk(n.child("body"), scope));
                maybe(scope, () -> walk(n.child("handler"), scope));
                walk(n.child("finalizer"), scope);
                return null;
            }
            case "return_statement" -> {
                if (!n.children().isEmpty()) {
                    scope.method.returns.add(walk(n.children().getFirst(), scope));
                }
                return null;
            }
            default -> {
                return expression(n, scope);
            }
        }
    }

    /** A value under a name. Functions and classes take that name. */
    private void named(String name, Node value, Scope scope, int line) {
        if (value.is(FUNCTIONS)) {
            function(value, within(scope, name), scope.unit, scope, null);
        } else if (value.is("class")) {
            kind(value, name, scope);
        } else if (value.is("object") && scope.file()) {
            assign(name, object(value, name, scope), scope, line);
            field(file, name, line);
            if (home(name, scope) == null) { // exported without a name of its own
                scope.method.assignments.add(new Assignment(name, true, scope.method.assignments.getLast().value(), scope.here(), line));
            }
        } else {
            Expr given = walk(value, scope);
            assign(name, given, scope, line);
            if (home(name, scope) == null && scope.file()) {
                field(file, name, line);
                scope.method.assignments.add(new Assignment(name, true, given, scope.here(), line));
            }
        }
    }

    private void assign(Node target, Expr value, Scope scope) {
        if (target == null || value == null) {
            return;
        }
        int line = target.line();
        switch (target.type()) {
            case "identifier", "shorthand_property_identifier_pattern" -> assign(target.text(), value, scope, line);
            case "lexical_declaration", "variable_declaration", "variable_declarator" -> assign(target.children().getFirst(), value, scope);
            case "object_pattern" -> {
                for (Node c : target.children()) {
                    switch (c.type()) {
                        case "shorthand_property_identifier_pattern" -> assign(c, new Expr.Field(value, null, c.text(), false, line), scope);
                        case "pair_pattern" -> assign(c.child("value"), new Expr.Field(value, null, key(c.child("key")), false, line), scope);
                        case "object_assignment_pattern" -> assign(c.child("left"), choice(line,
                                new Expr.Field(value, null, c.child("left").text(), false, line), walk(c.child("right"), scope)), scope);
                        default -> {
                        }
                    }
                }
            }
            case "array_pattern" -> {
                for (int i = 0; i < target.children().size(); i++) {
                    assign(target.children().get(i), new Expr.Element(value, new Expr.Literal(i, line), line), scope);
                }
            }
            case "assignment_pattern" -> assign(target.child("left"), choice(line, value, walk(target.child("right"), scope)), scope);
            case "member_expression" -> member(target, new Expr.Literal(target.child("property").text(), line), value, scope);
            case "subscript_expression" -> member(target, walk(target.child("index"), scope), value, scope);
            default -> {
            }
        }
    }

    private void member(Node target, Expr key, Expr value, Scope scope) {
        Node object = target.child("object");
        String name = key instanceof Expr.Literal(String text, int l) ? text : null;
        if (object.is("this") && scope.owner != null) {
            if (name != null) {
                CodeUnit owner = units.stream().filter(u -> u.name.equals(scope.owner)).findFirst().orElse(file);
                field(owner, name, target.line());
                scope.method.assignments.add(new Assignment(name, true, value, scope.here(), target.line()));
            }
        } else if (object.is("identifier") && !object.text().equals("exports")) {
            assignMember(object.text(), key, value, scope, target.line());
        } else if (!object.is("identifier")) {
            walk(object, scope);
        }
    }

    private static Expr choice(int line, Expr... values) {
        List<Expr.Case> cases = new ArrayList<>();
        for (Expr v : values) {
            cases.add(new Expr.Case(List.of(), v == null ? new Expr.Unknown("a value", line) : v));
        }
        return new Expr.Choice(null, cases, line);
    }

    // ---------------------------------------------------------------- functions and classes

    /** @param given values for the first parameter when only this place calls the function; null otherwise */
    private void function(Node n, String name, CodeUnit unit, Scope outer, Expr given) {
        List<Param> params = new ArrayList<>();
        List<Runnable> unpack = new ArrayList<>();
        List<Scope> made = new ArrayList<>();
        boolean rest = false;
        List<Node> written = n.child("parameter") != null ? List.of(n.child("parameter"))
                : n.child("parameters") == null ? List.of() : n.child("parameters").children();
        List<Node> kinds = new ArrayList<>();
        int position = 0;
        for (Node p : written) {
            Node type = typeName(p.child("type"));
            Node pattern = p.is("required_parameter", "optional_parameter") ? p.child("pattern") : p;
            Node initial = p.is("required_parameter", "optional_parameter") ? p.child("value") : null;
            if (pattern == null || pattern.is("this")) {
                continue;
            }
            if (pattern.is("assignment_pattern")) {
                initial = pattern.child("right");
                pattern = pattern.child("left");
            }
            if (pattern.is("rest_pattern")) {
                rest = true;
                pattern = pattern.children().isEmpty() ? pattern : pattern.children().getFirst();
            }
            String called = pattern.is("identifier") ? pattern.text() : "argument " + (position + 1);
            params.add(new Param(called, null, initial == null ? null : walk(initial, outer)));
            kinds.add(type);
            if (!pattern.is("identifier")) {
                Node taken = pattern;
                int line = p.line();
                unpack.add(() -> assign(taken, new Expr.Local(called, made.getFirst().here(), line), made.getFirst()));
            }
            if (position == 0 && given != null) {
                int line = p.line();
                unpack.addFirst(() -> made.getFirst().method.assignments.add(
                        new Assignment(called, false, given, made.getFirst().here(), line)));
            }
            position++;
        }
        Scope scope = function(unit, name, params, rest, n.line(), outer);
        made.add(scope);
        for (int i = 0; i < params.size(); i++) {
            scope.names.get(params.get(i).name()).kind = kinds.get(i);
        }
        Node body = n.child("body");
        body(() -> {
            for (Node p : written) {
                Node pattern = p.is("required_parameter", "optional_parameter") ? p.child("pattern") : p;
                if (pattern != null && !pattern.is("identifier", "this")) {
                    pattern(pattern.is("assignment_pattern") ? pattern.child("left") : pattern, null, List.of(), scope);
                }
            }
            if (body != null) {
                declare(body, scope);
            }
            unpack.forEach(Runnable::run);
            if (body == null) {
                return;
            }
            if (body.is("statement_block")) {
                body.forEach(c -> walk(c, scope));
            } else {
                scope.method.returns.add(walk(body, scope));
            }
        });
    }

    private void kind(Node n, String name, Scope outer) {
        String unitName = file.name + "$" + name;
        describe(n, name, outer);
        CodeUnit unit = kind(unitName, name, modules.info(unitName).supers, n.line());
        Scope scope = new Scope(outer, unit, unit.methods.getFirst());
        scope.owner = unitName;
        for (Node m : n.child("body").children()) {
            if (m.is("method_definition")) {
                String method = key(m.child("name"));
                boolean constructor = method.equals("constructor");
                function(m, constructor ? "<init>" : method, unit, scope, null);
                if (constructor) {
                    CodeUnit.Method made = unit.methods.getLast();
                    for (Node p : m.child("parameters").children()) { // constructor(private hasher: Hasher)
                        if (p.first("accessibility_modifier") != null && p.child("pattern") != null) {
                            String field = p.child("pattern").text();
                            field(unit, field, p.line());
                            made.assignments.add(new Assignment(field, true, new Expr.Local(field, new io.cryptoatlas.collector.code.Position(0, List.of()), p.line()),
                                    new io.cryptoatlas.collector.code.Position(0, List.of()), p.line()));
                        }
                    }
                }
            } else if (m.is("field_definition", "public_field_definition")) {
                Node named = m.child("property") != null ? m.child("property") : m.child("name");
                Node value = m.child("value");
                if (value != null && value.is(FUNCTIONS)) {
                    function(value, key(named), unit, scope, null);
                } else {
                    field(unit, key(named), m.line());
                    if (value != null) {
                        scope.method.assignments.add(new Assignment(key(named), true, walk(value, scope), scope.here(), m.line()));
                    }
                }
            } else {
                walk(m, scope);
            }
        }
    }

    private void enumeration(Node n, Scope outer) {
        String name = n.child("name").text();
        CodeUnit unit = kind(file.name + "$" + name, name, List.of(), n.line());
        Scope scope = new Scope(outer, unit, unit.methods.getFirst());
        for (EnumMember m : enumMembers(n)) {
            field(unit, m.name(), m.line());
            Expr value = m.value() == null ? new Expr.Unknown("the number of an enum constant", m.line()) : walk(m.value(), scope);
            scope.method.assignments.add(new Assignment(m.name(), true, value, scope.here(), m.line()));
        }
    }

    // ---------------------------------------------------------------- expressions

    private Expr expression(Node n, Scope scope) {
        int line = n.line();
        if (n.is(WRAPPERS)) {
            List<Node> inner = n.children();
            return inner.isEmpty() ? null : walk(inner.getFirst(), scope);
        }
        if (n.is(FUNCTIONS)) {
            function(n, nameless(scope), scope.unit, scope, null);
            return new Expr.Unknown("a function", line);
        }
        switch (n.type()) {
            case "string" -> {
                return new Expr.Literal(unquote(n), line);
            }
            case "template_string" -> {
                return template(n, scope);
            }
            case "number" -> {
                try {
                    return new Expr.Literal(Integer.decode(n.text().replace("_", "")), line);
                } catch (NumberFormatException e) {
                    return new Expr.Unknown("a number", line);
                }
            }
            case "true", "false" -> {
                return new Expr.Literal(n.is("true"), line);
            }
            case "null", "undefined" -> {
                return new Expr.Literal(null, line);
            }
            case "identifier", "shorthand_property_identifier" -> {
                if (home(n.text(), scope) == null) {
                    Ref global = Names.jsGlobal(n.text());
                    return global == null ? new Expr.Unknown("the value of " + n.text(), line) : value(global, n.text(), scope, line);
                }
                return read(n.text(), scope, line);
            }
            case "this" -> {
                return scope.owner == null ? new Expr.Unknown("this", line) : new Expr.This(scope.owner, line);
            }
            case "class" -> {
                kind(n, n.child("name") == null ? "class at line " + line : n.child("name").text(), scope);
                return new Expr.Unknown("a class", line);
            }
            case "object" -> {
                return object(n, null, scope);
            }
            case "array" -> {
                List<Expr> elements = new ArrayList<>();
                for (Node e : n.children()) {
                    elements.add(e.is("spread_element") ? new Expr.Element(solid(walk(e.children().getFirst(), scope), line), null, line)
                            : solid(walk(e, scope), line));
                }
                return new Expr.ArrayOf(elements, line);
            }
            case "binary_expression" -> {
                Expr left = walk(n.child("left"), scope);
                Expr right = walk(n.child("right"), scope);
                return switch (n.child("operator").text()) {
                    case "+" -> new Expr.Concat(solid(left, line), solid(right, line), line);
                    case "||", "??" -> n.child("left").is("string", "number") ? left : choice(line, left, right);
                    case "&&" -> right;
                    default -> new Expr.Unknown("a calculation", line);
                };
            }
            case "ternary_expression" -> {
                walk(n.child("condition"), scope);
                return choice(line, walk(n.child("consequence"), scope), walk(n.child("alternative"), scope));
            }
            case "assignment_expression" -> {
                return assignment(n, scope);
            }
            case "augmented_assignment_expression" -> {
                Expr before = walk(n.child("left"), scope);
                Expr right = walk(n.child("right"), scope);
                Expr after = switch (n.child("operator").text()) {
                    case "+=" -> new Expr.Concat(solid(before, line), solid(right, line), line);
                    case "||=", "??=", "&&=" -> choice(line, before, right);
                    default -> new Expr.Unknown("a calculation", line);
                };
                assign(n.child("left"), after, scope);
                return after;
            }
            case "sequence_expression" -> {
                Expr last = null;
                for (Node c : n.children()) {
                    last = walk(c, scope);
                }
                return last;
            }
            case "member_expression" -> {
                return member(n, scope);
            }
            case "subscript_expression" -> {
                return subscript(n, scope);
            }
            case "new_expression" -> {
                return construct(n, scope);
            }
            case "call_expression" -> {
                return call(n, scope);
            }
            default -> {
                n.forEach(c -> walk(c, scope));
                return new Expr.Unknown("a " + n.type().replace('_', ' '), line);
            }
        }
    }

    private static Expr solid(Expr e, int line) {
        return e == null ? new Expr.Unknown("a value", line) : e;
    }

    private Expr assignment(Node n, Scope scope) {
        Node left = n.child("left");
        Node right = n.child("right");
        String chain = left.text().replaceAll("\\s", "");
        if (scope.file() && left.is("member_expression") && chain.matches("(module\\.)?exports(\\.[\\w$]+)?")) {
            Node value = right.is("assignment_expression") ? right.child("right") : right;
            String name = chain.equals("module.exports") ? "exports" : chain.substring(chain.lastIndexOf('.') + 1);
            if (chain.equals("module.exports") && value.is("object")) {
                object(value, "", scope);
                for (Node m : value.children()) {
                    if (m.is("pair") && !m.child("value").is(FUNCTIONS) && home(key(m.child("key")), scope) == null) {
                        String field = key(m.child("key"));
                        field(file, field, m.line());
                        // Walked again only to have its value under this name. The first walk recorded the calls.
                        Scope quiet = new Scope(scope, file, new CodeUnit.Method(file, START, List.of(), false, m.line(), null));
                        scope.method.assignments.add(new Assignment(field, true, solid(walk(m.child("value"), quiet), m.line()), scope.here(), m.line()));
                    }
                }
            } else if (home(name, scope) == null || value.is(FUNCTIONS) || value.is("class")) {
                named(name, value, scope, n.line());
            } else {
                walk(value, scope);
            }
            return null;
        }
        if (right.is(FUNCTIONS) && left.is("member_expression") && scope.file()) {
            String[] parts = chain.split("\\.");
            if (parts.length == 3 && parts[1].equals("prototype")) {
                String owner = file.name + "$" + parts[0];
                CodeUnit unit = units.stream().filter(u -> u.name.equals(owner)).findFirst().orElseGet(() -> kind(owner, parts[0], List.of(), n.line()));
                Scope inside = new Scope(scope, unit, unit.methods.getFirst());
                inside.owner = owner;
                function(right, parts[2], unit, inside, null);
            } else {
                function(right, chain, file, scope, null);
            }
            return null;
        }
        Expr value = solid(walk(right, scope), n.line());
        assign(left, value, scope);
        return value;
    }

    private Expr template(Node n, Scope scope) {
        Expr all = null;
        for (Node part : n.children()) {
            Expr next = part.is("template_substitution") ? solid(walk(part.children().getFirst(), scope), n.line())
                    : new Expr.Literal(unescape(part.text()), n.line());
            all = all == null ? next : new Expr.Concat(all, next, n.line());
        }
        return all == null ? new Expr.Literal(n.text().length() < 2 ? "" : n.text().substring(1, n.text().length() - 1), n.line()) : all;
    }

    /** @param name the variable that holds it, so that functions inside can be called by name; null when there is none */
    private Expr object(Node n, String name, Scope scope) {
        List<Expr.Member> members = new ArrayList<>();
        for (Node m : n.children()) {
            int line = m.line();
            switch (m.type()) {
                case "pair" -> {
                    Node key = m.child("key");
                    Node value = m.child("value");
                    Expr label = key.is("computed_property_name") ? solid(walk(key.children().getFirst(), scope), line)
                            : new Expr.Literal(key(key), line);
                    if (value.is(FUNCTIONS) && name != null) {
                        function(value, name.isEmpty() ? key(key) : name + "." + key(key), scope.unit, scope, null);
                    } else {
                        members.add(new Expr.Member(label, solid(walk(value, scope), line)));
                    }
                }
                case "shorthand_property_identifier" -> members.add(new Expr.Member(new Expr.Literal(m.text(), line), solid(walk(m, scope), line)));
                case "spread_element" -> members.add(new Expr.Member(null, solid(walk(m.children().getFirst(), scope), line)));
                case "method_definition" -> function(m, name == null ? nameless(scope) : name.isEmpty() ? key(m.child("name"))
                        : name + "." + key(m.child("name")), scope.unit, scope, null);
                default -> {
                }
            }
        }
        return new Expr.Dict(members, n.line());
    }

    private Expr member(Node n, Scope scope) {
        int line = n.line();
        Node object = n.child("object");
        String name = n.child("property").text();
        if (n.text().replaceAll("[\\s?]", "").startsWith("process.env.") || object.text().equals("import.meta.env")) {
            return new Expr.Unknown("the environment variable " + name, line);
        }
        Ref ref = ref(n, scope);
        if (ref instanceof Ref.Lib(String p) && !p.contains("()")) {
            return library(p, scope, line);
        }
        if (object.is("this") && scope.owner != null) {
            return new Expr.Field(new Expr.This(scope.owner, line), scope.owner, name, true, line);
        }
        if (ref instanceof Ref.Variable(String unit, String field)) {
            Expr target = ref(object, scope) instanceof Ref.Instance ? walk(object, scope) : null;
            return new Expr.Field(target instanceof Expr.Unknown ? null : target, unit, field, true, line);
        }
        Expr target = solid(walk(object, scope), line);
        return name.equals("length") ? new Expr.Unknown("a length", line) : new Expr.Field(target, null, name, false, line);
    }

    private Expr subscript(Node n, Scope scope) {
        int line = n.line();
        Expr index = solid(walk(n.child("index"), scope), line);
        if (n.child("object").text().equals("process.env")) {
            return new Expr.Unknown("an environment variable", line);
        }
        if (ref(n, scope) instanceof Ref.Lib(String p) && !p.contains("()")) {
            return library(p, scope, line);
        }
        return new Expr.Element(solid(walk(n.child("object"), scope), line), index, line);
    }

    private List<Expr> arguments(Node n, Scope scope) {
        List<Expr> args = new ArrayList<>();
        Node list = n.child("arguments");
        if (list != null && list.is("template_string")) { // a tagged template
            return List.of(template(list, scope));
        }
        if (list != null) {
            for (Node a : list.children()) {
                args.add(a.is("spread_element") ? spread(a, scope) : solid(walk(a, scope), a.line()));
            }
        }
        return args;
    }

    private Expr spread(Node a, Scope scope) {
        walk(a.children().getFirst(), scope);
        return new Expr.Unknown("a list of arguments", a.line());
    }

    private Expr construct(Node n, Scope scope) {
        int line = n.line();
        Node constructor = n.child("constructor");
        List<Expr> args = arguments(n, scope);
        Ref ref = ref(constructor, scope);
        if (ref instanceof Ref.Lib(String p)) {
            return record(new Expr.New(p, args, true, line), scope);
        }
        if (ref instanceof Ref.Kind(String unit)) {
            return record(new Expr.New(unit, args, true, line), scope);
        }
        if (constructor.text().equals("Map") && args.size() == 1 && args.getFirst() instanceof Expr.ArrayOf pairs) {
            List<Expr.Member> members = new ArrayList<>();
            for (Expr pair : pairs.elements()) {
                if (pair instanceof Expr.ArrayOf p && p.elements().size() == 2) {
                    members.add(new Expr.Member(p.elements().getFirst(), p.elements().getLast()));
                }
            }
            return new Expr.Dict(members, line);
        }
        if (constructor.text().equals("Set") && args.size() == 1) {
            return args.getFirst();
        }
        if (!constructor.is("identifier")) {
            walk(constructor, scope);
        }
        return new Expr.Unknown("an object of " + constructor.text(), line);
    }

    private Expr call(Node n, Scope scope) {
        int line = n.line();
        Node function = n.child("function");
        String said = function.text();
        if (function.is("super")) {
            List<Expr> args = arguments(n, scope);
            Modules.ClassInfo info = scope.owner == null ? null : modules.info(scope.owner);
            return info != null && !info.supers.isEmpty() && modules.settle(info.supers.getFirst()) instanceof Ref.Kind(String above)
                    ? record(new Expr.New(above, args, true, line), scope) : null;
        }
        if (said.equals("require") && home("require", scope) == null) {
            return new Expr.Unknown("a module", line);
        }
        // Several calls in a chain start on the same line, so the line of the called name says more.
        int at = function.is("member_expression") ? function.child("property").line() : line;
        if (function.is("member_expression") && EACH.contains(function.child("property").text()) && ref(function, scope) == null) {
            Node callback = n.child("arguments").children().isEmpty() ? null : n.child("arguments").children().getFirst();
            if (callback != null && callback.is(FUNCTIONS)) {
                Expr all = solid(walk(function.child("object"), scope), line);
                function(callback, nameless(scope), scope.unit, scope, new Expr.Element(all, null, line));
                return new Expr.Unknown("a changed list", line);
            }
        }
        Ref callee = ref(function, scope);
        List<Expr> args = arguments(n, scope);
        if (function.is("subscript_expression") && callee == null && ref(function.child("object"), scope) instanceof Ref.Lib(String p)) {
            List<Expr> named = new ArrayList<>(List.of(solid(walk(function.child("index"), scope), line)));
            named.addAll(args);
            return call(new Ref.Lib(p + ".[]"), null, "[]", named, line, scope); // crypto["create" + x](...)
        }
        switch (said) {
            case "Object.freeze", "Object.seal", "String", "structuredClone" -> {
                return args.isEmpty() ? null : args.getFirst();
            }
            case "Object.assign" -> {
                return new Expr.Dict(args.stream().map(a -> new Expr.Member(null, a)).toList(), line);
            }
            default -> {
            }
        }
        Expr target = null;
        if (function.is("member_expression")) {
            Node object = function.child("object");
            Ref owner = ref(object, scope);
            boolean plain = owner instanceof Ref.Module || owner instanceof Ref.Kind || owner instanceof Ref.Lib(String p) && !p.contains("()");
            // Walking the object also records the calls inside it, as in createHash("md5").update(x).digest().
            target = plain ? null : walk(object, scope);
        } else if (!function.is("identifier")) {
            walk(function, scope);
        }
        return call(callee, target, function.is("member_expression") ? function.child("property").text() : null, args, at, scope);
    }

    // ---------------------------------------------------------------- text

    static String key(Node n) {
        return n == null ? "" : n.is("string") ? unquote(n) : n.is("computed_property_name") ? "[" + n.text() + "]" : n.text();
    }

    static String unquote(Node n) {
        String t = n.text();
        return t.length() >= 2 && (t.charAt(0) == '"' || t.charAt(0) == '\'' || t.charAt(0) == '`') ? unescape(t.substring(1, t.length() - 1)) : t;
    }

    static String unescape(String t) {
        if (t.indexOf('\\') < 0) {
            return t;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c != '\\' || i + 1 == t.length()) {
                out.append(c);
                continue;
            }
            char e = t.charAt(++i);
            int digits = e == 'x' ? 2 : e == 'u' && (i + 1 >= t.length() || t.charAt(i + 1) != '{') ? 4 : 0;
            if (digits > 0 && i + digits < t.length() && t.substring(i + 1, i + 1 + digits).matches("[0-9a-fA-F]+")) {
                out.append((char) Integer.parseInt(t.substring(i + 1, i + 1 + digits), 16));
                i += digits;
            } else if (e != '\n') {
                out.append(switch (e) {
                    case 'n' -> '\n';
                    case 't' -> '\t';
                    case 'r' -> '\r';
                    default -> e;
                });
            }
        }
        return out.toString();
    }
}
