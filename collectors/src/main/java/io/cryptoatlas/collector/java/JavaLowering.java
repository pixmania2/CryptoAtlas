package io.cryptoatlas.collector.java;

import io.cryptoatlas.collector.code.CodeUnit;
import io.cryptoatlas.collector.code.CodeUnit.Assignment;
import io.cryptoatlas.collector.code.CodeUnit.Constant;
import io.cryptoatlas.collector.code.CodeUnit.FieldDef;
import io.cryptoatlas.collector.code.CodeUnit.Method;
import io.cryptoatlas.collector.code.CodeUnit.Param;
import io.cryptoatlas.collector.code.Expr;
import io.cryptoatlas.collector.code.Position;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.Statement;
import org.openrewrite.java.tree.TypeTree;
import org.openrewrite.java.tree.TypeUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Turns one parsed Java file into {@link CodeUnit}s. Types come from the compiler when it has them. When a library
 * is missing from the classpath, names are worked out from imports and declared types instead, and the affected
 * expressions are marked as untyped.
 */
final class JavaLowering {

    private final String path;
    private final boolean test;
    private final Map<UUID, Integer> lines;
    private final Set<String> libraryTypes;
    private final List<CodeUnit> units = new ArrayList<>();
    private final Map<String, String> imports = new HashMap<>();
    private final Map<String, String> staticImports = new HashMap<>();
    private final List<String> starImports = new ArrayList<>();
    private String packageName = "";

    private Scope scope;
    private int order;
    private int nextBlock = 2;
    private int nextLoop = -1;
    private int anonymous;
    private final Deque<Integer> blocks = new ArrayDeque<>();
    private boolean missingTypes;

    /** The class and method being read, and the declared types of its locals. */
    private static final class Scope {
        final CodeUnit unit;
        final Method method;
        final Scope outer;
        final Map<String, String> locals = new HashMap<>();
        final Map<String, String> fieldTypes;

        Scope(CodeUnit unit, Method method, Scope outer, Map<String, String> fieldTypes) {
            this.unit = unit;
            this.method = method;
            this.outer = outer;
            this.fieldTypes = fieldTypes;
        }
    }

    JavaLowering(String path, boolean test, Map<UUID, Integer> lines, Set<String> libraryTypes) {
        this.path = path;
        this.test = test;
        this.lines = lines;
        this.libraryTypes = libraryTypes;
    }

    boolean missingTypes() {
        return missingTypes;
    }

    List<CodeUnit> lower(J.CompilationUnit cu) {
        if (cu.getPackageDeclaration() != null) {
            packageName = cu.getPackageDeclaration().getPackageName();
        }
        for (J.Import i : cu.getImports()) {
            String type = i.getTypeName();
            String member = i.getQualid().getSimpleName();
            if (i.isStatic()) {
                staticImports.put(member, type);
            } else if (member.equals("*")) {
                starImports.add(i.getPackageName());
            } else {
                imports.put(member, type);
            }
        }
        for (J.ClassDeclaration c : cu.getClasses()) {
            classDeclaration(c);
        }
        return units;
    }

    // ---------------------------------------------------------------- declarations

    private void classDeclaration(J.ClassDeclaration c) {
        String name = c.getType() != null ? c.getType().getFullyQualifiedName()
                : (scope != null ? scope.unit.name + "$" : packageName.isEmpty() ? "" : packageName + ".") + c.getSimpleName();
        CodeUnit unit = new CodeUnit(name, path, test);
        if (c.getExtends() != null) {
            addSupertype(unit, c.getExtends());
        }
        if (c.getImplements() != null) {
            c.getImplements().forEach(t -> addSupertype(unit, t));
        }
        for (J.Annotation a : c.getLeadingAnnotations()) {
            if (a.getSimpleName().equals("ConfigurationProperties")) {
                unit.configPrefix = annotationText(a);
            }
        }
        List<Param> components = c.getPrimaryConstructor() == null ? null : params(c.getPrimaryConstructor());
        classBody(unit, c.getBody(), components, line(c));
    }

    private void addSupertype(CodeUnit unit, TypeTree tree) {
        String name = typeName(tree);
        if (name != null) {
            unit.supertypes.add(name);
        }
    }

    private void classBody(CodeUnit unit, J.Block body, List<Param> recordComponents, int line) {
        units.add(unit);
        Scope outer = scope;
        Deque<Integer> outerBlocks = new ArrayDeque<>(blocks);
        blocks.clear();
        Map<String, String> fieldTypes = new HashMap<>();
        Method enclosing = outer == null ? null : outer.method;

        if (recordComponents != null) {
            Method constructor = new Method(unit, "<init>", recordComponents, false, line, enclosing);
            unit.methods.add(constructor);
            for (Param p : recordComponents) {
                unit.fields.add(new FieldDef(p.name(), null, p.configValue(), line));
                constructor.assignments.add(new Assignment(p.name(), true,
                        new Expr.Local(p.name(), new Position(1, List.of()), line), new Position(2, List.of()), line));
                Method accessor = new Method(unit, p.name(), List.of(), false, line, enclosing);
                accessor.returns.add(new Expr.Field(new Expr.This(unit.name, line), unit.name, p.name(), true, line));
                unit.methods.add(accessor);
            }
        }
        // Field names first, so that a method above a field still sees it.
        for (Statement s : body.getStatements()) {
            if (s instanceof J.VariableDeclarations v) {
                v.getVariables().forEach(n -> fieldTypes.put(n.getSimpleName(), declaredType(v, n)));
            }
        }

        Method initializer = new Method(unit, "<clinit>", List.of(), false, line, enclosing);
        unit.methods.add(initializer);
        Scope classScope = new Scope(unit, initializer, outer, fieldTypes);
        for (Statement s : body.getStatements()) {
            scope = classScope;
            switch (s) {
                case J.EnumValueSet set -> set.getEnums().forEach(this::enumConstant);
                case J.VariableDeclarations v -> {
                    String value = valueAnnotation(v.getLeadingAnnotations());
                    for (J.VariableDeclarations.NamedVariable n : v.getVariables()) {
                        Expr init = n.getInitializer() == null ? null : lower(n.getInitializer());
                        unit.fields.add(new FieldDef(n.getSimpleName(), init, value, line(n)));
                    }
                }
                case J.MethodDeclaration m -> method(m, unit, enclosing, fieldTypes, outer);
                case J.ClassDeclaration c -> classDeclaration(c);
                case J.Block b -> statement(b);
                default -> {
                }
            }
        }
        scope = outer;
        blocks.clear();
        blocks.addAll(outerBlocks);
    }

    private void enumConstant(J.EnumValue e) {
        List<Expr> args = List.of();
        String bodyName = null;
        if (e.getInitializer() != null) {
            args = args(e.getInitializer().getArguments());
            if (e.getInitializer().getBody() != null) {
                CodeUnit body = new CodeUnit(scope.unit.name + "$" + ++anonymous, path, test);
                body.supertypes.add(scope.unit.name);
                body.constantOf = scope.unit.name;
                body.constantName = e.getName().getSimpleName();
                classBody(body, e.getInitializer().getBody(), null, line(e));
                bodyName = body.name;
            }
        }
        scope.unit.constants.add(new Constant(e.getName().getSimpleName(), args, bodyName, line(e)));
    }

    private void method(J.MethodDeclaration m, CodeUnit unit, Method enclosing, Map<String, String> fieldTypes, Scope outer) {
        List<Statement> declared = m.getParameters();
        List<Param> params = params(declared);
        boolean varargs = declared.stream().anyMatch(p -> p instanceof J.VariableDeclarations v && v.getVarargs() != null);
        boolean compact = m.isConstructor() && m.getParameters().isEmpty() && m.getMethodType() != null
                && !m.getMethodType().getParameterNames().isEmpty();
        if (compact) {
            return; // compact record constructor: the synthetic one already assigns every component
        }
        Method method = new Method(unit, m.isConstructor() ? "<init>" : m.getSimpleName(), params, varargs, line(m), enclosing);
        unit.methods.add(method);
        scope = new Scope(unit, method, outer, fieldTypes);
        for (Statement p : declared) {
            if (p instanceof J.VariableDeclarations v) {
                v.getVariables().forEach(n -> scope.locals.put(n.getSimpleName(), declaredType(v, n)));
            }
        }
        if (m.getBody() != null) {
            order = 0;
            statement(m.getBody());
        }
    }

    private List<Param> params(List<Statement> declared) {
        List<Param> params = new ArrayList<>();
        for (Statement s : declared) {
            if (s instanceof J.VariableDeclarations v) {
                String value = valueAnnotation(v.getLeadingAnnotations());
                v.getVariables().forEach(n -> params.add(new Param(n.getSimpleName(), value)));
            }
        }
        return params;
    }

    private static String valueAnnotation(List<J.Annotation> annotations) {
        for (J.Annotation a : annotations) {
            if (a.getSimpleName().equals("Value")) {
                return annotationText(a);
            }
        }
        return null;
    }

    private static String annotationText(J.Annotation a) {
        if (a.getArguments() == null) {
            return null;
        }
        for (Expression e : a.getArguments()) {
            if (e instanceof J.Assignment assignment) {
                String key = assignment.getVariable().toString();
                if (!key.equals("value") && !key.equals("prefix")) {
                    continue;
                }
                e = assignment.getAssignment();
            }
            if (e instanceof J.Literal l && l.getValue() instanceof String s) {
                return s;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- statements

    private void statement(Statement s) {
        switch (s) {
            case null -> {
            }
            case J.Block b -> b.getStatements().forEach(this::statement);
            case J.VariableDeclarations v -> {
                for (J.VariableDeclarations.NamedVariable n : v.getVariables()) {
                    scope.locals.put(n.getSimpleName(), declaredType(v, n));
                    if (n.getInitializer() != null) {
                        assign(n.getSimpleName(), false, lower(n.getInitializer()), line(n));
                    }
                }
            }
            case J.If i -> {
                lower(i.getIfCondition().getTree());
                int block = nextBlock;
                nextBlock += 2;
                inBlock(block, () -> statement(i.getThenPart()));
                if (i.getElsePart() != null) {
                    inBlock(block + 1, () -> statement(i.getElsePart().getBody()));
                }
            }
            case J.WhileLoop w -> inBlock(nextLoop--, () -> {
                lower(w.getCondition().getTree());
                statement(w.getBody());
            });
            case J.DoWhileLoop d -> inBlock(nextLoop--, () -> {
                statement(d.getBody());
                lower(d.getWhileCondition().getTree());
            });
            case J.ForLoop f -> {
                f.getControl().getInit().forEach(this::statement);
                inBlock(nextLoop--, () -> {
                    lower(f.getControl().getCondition());
                    statement(f.getBody());
                    f.getControl().getUpdate().forEach(this::statement);
                });
            }
            case J.ForEachLoop f -> {
                Expr items = lower(f.getControl().getIterable());
                inBlock(nextLoop--, () -> {
                    if (f.getControl().getVariable() instanceof J.VariableDeclarations v) {
                        J.VariableDeclarations.NamedVariable n = v.getVariables().getFirst();
                        scope.locals.put(n.getSimpleName(), declaredType(v, n));
                        assign(n.getSimpleName(), false, new Expr.Element(items, null, line(n)), line(n));
                    }
                    statement(f.getBody());
                });
            }
            case J.Try t -> {
                if (t.getResources() != null) {
                    for (J.Try.Resource r : t.getResources()) {
                        if (r.getVariableDeclarations() instanceof Statement declaration) {
                            statement(declaration);
                        }
                    }
                }
                // The body can stop half way, so what it assigns is not certain afterwards.
                conditional(() -> statement(t.getBody()));
                t.getCatches().forEach(c -> conditional(() -> statement(c.getBody())));
                statement(t.getFinally());
            }
            case J.Switch sw -> {
                Expr selector = lower(sw.getSelector().getTree());
                for (Statement c : sw.getCases().getStatements()) {
                    ((J.Case) c).getCaseLabels().stream().filter(l -> l instanceof J.VariableDeclarations)
                            .forEach(l -> patternVariable(l, selector, line(c)));
                    conditional(() -> caseBody((J.Case) c));
                }
            }
            case J.Return r -> {
                if (r.getExpression() != null) {
                    Expr value = lower(r.getExpression());
                    if (lambdaResults.isEmpty()) {
                        scope.method.returns.add(value);
                    } else {
                        lambdaResults.peek().add(value);
                    }
                }
            }
            case J.Yield y -> {
                Expr value = lower(y.getValue());
                if (!yields.isEmpty()) {
                    yields.peek().add(value);
                }
            }
            case J.Throw t -> lower(t.getException());
            case J.Synchronized sy -> {
                lower(sy.getLock().getTree());
                statement(sy.getBody());
            }
            case J.Label l -> statement(l.getStatement());
            case J.Assert a -> lower(a.getCondition());
            case J.ClassDeclaration c -> {
                Scope here = scope;
                int savedOrder = order;
                classDeclaration(c);
                scope = here;
                order = savedOrder;
            }
            case Expression e -> lower(e);
            default -> {
            }
        }
    }

    /** Return values of the lambdas being read, innermost first. */
    private Deque<List<Expr>> lambdaResults = new ArrayDeque<>();
    /** The object whose method is receiving the arguments being read, as in {@code names.forEach(...)}. */
    private Expr receiver;
    /** The call whose arguments are being read, and the position of the current argument. */
    private Expr.Supplied callback;
    private final Deque<List<Expr>> yields = new ArrayDeque<>();

    private void caseBody(J.Case c) {
        if (c.getBody() instanceof Statement body) {
            statement(body);
        } else if (c.getBody() instanceof Expression body) {
            lower(body);
        } else {
            c.getStatements().forEach(this::statement);
        }
    }

    private void conditional(Runnable body) {
        int block = nextBlock;
        nextBlock += 2;
        inBlock(block, body);
    }

    private void inBlock(int id, Runnable body) {
        blocks.addLast(id);
        body.run();
        blocks.removeLast();
    }

    private Position here() {
        return new Position(++order, List.copyOf(blocks));
    }

    private void assign(String name, boolean field, Expr value, int line) {
        scope.method.assignments.add(new Assignment(name, field, value, here(), line));
    }

    // ---------------------------------------------------------------- expressions

    private Expr lower(J tree) {
        int line = line(tree);
        return switch (tree) {
            case null -> new Expr.Unknown("nothing", 0);
            case J.Literal l -> new Expr.Literal(l.getValue(), line);
            case J.Parentheses<?> p -> lower(p.getTree());
            case J.ControlParentheses<?> p -> lower(p.getTree());
            case J.TypeCast c -> lower(c.getExpression());
            case J.Identifier i -> identifier(i);
            case J.FieldAccess f -> fieldAccess(f);
            case J.MethodInvocation m -> call(m);
            case J.NewClass n -> newClass(n);
            case J.NewArray a -> {
                if (a.getDimensions() != null) {
                    a.getDimensions().forEach(d -> lower(d.getIndex()));
                }
                yield a.getInitializer() == null ? new Expr.Unknown("an empty array", line)
                        : new Expr.ArrayOf(args(a.getInitializer()), line);
            }
            case J.ArrayAccess a -> new Expr.Element(lower(a.getIndexed()), lower(a.getDimension().getIndex()), line);
            case J.Assignment a -> {
                Expr value = lower(a.getAssignment());
                assignTo(a.getVariable(), value, line);
                yield value;
            }
            case J.AssignmentOperation a -> {
                Expr before = lower(a.getVariable());
                Expr change = lower(a.getAssignment());
                Expr value = a.getOperator() == J.AssignmentOperation.Type.Addition
                        ? new Expr.Concat(before, change, line) : new Expr.Unknown("arithmetic", line);
                assignTo(a.getVariable(), value, line);
                yield value;
            }
            case J.Binary b -> binary(b, line);
            case J.Unary u -> {
                lower(u.getExpression());
                yield new Expr.Unknown("arithmetic", line);
            }
            case J.Ternary t -> {
                lower(t.getCondition());
                yield new Expr.Choice(null, List.of(new Expr.Case(List.of(), lower(t.getTruePart())),
                        new Expr.Case(List.of(), lower(t.getFalsePart()))), line);
            }
            case J.SwitchExpression s -> switchExpression(s, line);
            case J.InstanceOf i -> {
                patternVariable(i.getPattern(), lower(i.getExpression()), line);
                yield new Expr.Unknown("a type check", line);
            }
            case J.Lambda l -> lambda(l, line);
            case J.MemberReference r -> memberReference(r, line);
            case J.AnnotatedType a -> lower(a.getTypeExpression());
            default -> new Expr.Unknown("an expression this version does not read", line);
        };
    }

    private Expr binary(J.Binary b, int line) {
        boolean comparison = b.getOperator() == J.Binary.Type.Equal || b.getOperator() == J.Binary.Type.NotEqual;
        int before = scope.method.sites.size();
        Expr left = lower(b.getLeft());
        Expr right = lower(b.getRight());
        if (comparison) {
            // "alg == RS256" asks about an algorithm but does not use it.
            List<Expr> sites = scope.method.sites;
            sites.subList(before, sites.size()).removeIf(e -> e instanceof Expr.Field);
        }
        return b.getOperator() == J.Binary.Type.Addition
                ? new Expr.Concat(left, right, line) : new Expr.Unknown("arithmetic", line);
    }

    private void assignTo(Expression target, Expr value, int line) {
        if (target instanceof J.Identifier i) {
            assign(i.getSimpleName(), !isLocal(i.getSimpleName()), value, line);
        } else if (target instanceof J.FieldAccess f) {
            boolean self = f.getTarget() instanceof J.Identifier t && t.getSimpleName().equals("this");
            if (self) {
                assign(f.getSimpleName(), true, value, line);
            } else {
                lower(f.getTarget());
            }
        } else if (target instanceof J.ArrayAccess a) {
            lower(a.getDimension().getIndex());
        }
    }

    /** {@code x instanceof Foo f} and {@code case Foo f} give the same object a second name. */
    private void patternVariable(J pattern, Expr value, int line) {
        if (pattern instanceof J.VariableDeclarations v) {
            for (J.VariableDeclarations.NamedVariable n : v.getVariables()) {
                scope.locals.put(n.getSimpleName(), declaredType(v, n));
                assign(n.getSimpleName(), false, value, line);
            }
        } else if (pattern instanceof J.Identifier i) {
            String type = fqn(i.getType());
            scope.locals.put(i.getSimpleName(), type);
            assign(i.getSimpleName(), false, value, line);
        }
    }

    private Expr switchExpression(J.SwitchExpression s, int line) {
        Expr selector = lower(s.getSelector().getTree());
        List<Expr.Case> cases = new ArrayList<>();
        for (Statement statement : s.getCases().getStatements()) {
            J.Case c = (J.Case) statement;
            List<Expr> labels = new ArrayList<>();
            boolean isDefault = false;
            for (J label : c.getCaseLabels()) {
                if (label instanceof J.Identifier i) {
                    isDefault |= i.getSimpleName().equals("default");
                    labels.add(new Expr.Literal(i.getSimpleName(), line));
                } else if (label instanceof J.Literal l) {
                    labels.add(new Expr.Literal(l.getValue(), line));
                } else {
                    labels.add(new Expr.Unknown("a pattern", line));
                }
            }
            List<Expr> labelsOrDefault = isDefault ? List.of() : labels;
            c.getCaseLabels().stream().filter(l -> l instanceof J.VariableDeclarations)
                    .forEach(l -> patternVariable(l, selector, line));
            if (c.getBody() instanceof Expression e && !(c.getBody() instanceof J.Block)) {
                conditional(() -> cases.add(new Expr.Case(labelsOrDefault, lower(e))));
            } else {
                yields.push(new ArrayList<>());
                conditional(() -> caseBody(c));
                yields.pop().forEach(v -> cases.add(new Expr.Case(labelsOrDefault, v)));
            }
        }
        return new Expr.Choice(selector, cases, line);
    }

    private Expr lambda(J.Lambda l, int line) {
        Expr source = receiver;
        Expr.Supplied host = callback;
        List<J> params = l.getParameters().getParameters();
        List<Expr> results = new ArrayList<>();
        lambdaResults.push(results);
        conditional(() -> {
            int index = 0;
            for (J p : params) {
                if (p instanceof J.VariableDeclarations v) {
                    for (J.VariableDeclarations.NamedVariable n : v.getVariables()) {
                        scope.locals.put(n.getSimpleName(), declaredType(v, n));
                        if (host != null && !host.owner().startsWith("java.")) {
                            assign(n.getSimpleName(), false, new Expr.Supplied(host.owner(), host.method(),
                                    host.argumentCount(), host.argument(), index++, line), line);
                        } else if (params.size() == 1 && source != null) {
                            // names.forEach(name -> ...): the parameter is one of the names.
                            assign(n.getSimpleName(), false, new Expr.Element(source, null, line), line);
                        }
                    }
                }
            }
            if (l.getBody() instanceof Expression body) {
                results.add(lower(body));
            } else if (l.getBody() instanceof Statement body) {
                statement(body);
            }
        });
        lambdaResults.pop();
        return new Expr.Lambda(results, line);
    }

    private Expr memberReference(J.MemberReference r, int line) {
        Expr argument = receiver != null ? new Expr.Element(receiver, null, line) : new Expr.Unknown("a method reference", line);
        Expr target = null;
        String owner;
        String type = r.getContaining() instanceof J.Identifier || r.getContaining() instanceof J.FieldAccess
                ? staticType(r.getContaining()) : null;
        if (type != null) {
            owner = type;
        } else {
            target = lower(r.getContaining());
            owner = fqn(r.getContaining().getType());
        }
        if (r.getReference().getSimpleName().equals("new")) {
            Expr made = new Expr.New(owner, List.of(argument), type != null, line);
            scope.method.sites.add(made);
            return new Expr.Lambda(List.of(made), line);
        }
        Expr site = new Expr.Call(target, owner, r.getReference().getSimpleName(),
                List.of(argument), r.getMethodType() != null, line, null);
        scope.method.sites.add(site);
        return new Expr.Lambda(List.of(site), line);
    }

    private Expr identifier(J.Identifier i) {
        String name = i.getSimpleName();
        int line = line(i);
        if (name.equals("this") || name.equals("super")) {
            boolean parent = name.equals("super") && !scope.unit.supertypes.isEmpty();
            return new Expr.This(parent ? scope.unit.supertypes.getFirst() : scope.unit.name, line);
        }
        if (isLocal(name)) {
            return new Expr.Local(name, here(), line);
        }
        String owner = i.getFieldType() == null ? null : fqn(i.getFieldType().getOwner());
        boolean typed = owner != null;
        if (owner == null) {
            for (Scope s = scope; s != null && owner == null; s = s.outer) {
                owner = s.fieldTypes.containsKey(name) ? s.unit.name : null;
            }
        }
        if (owner == null) {
            owner = staticImports.get(name);
        }
        Expr site = new Expr.Field(null, owner == null ? scope.unit.name : owner, name, typed, line);
        scope.method.sites.add(site);
        return site;
    }

    private Expr fieldAccess(J.FieldAccess f) {
        int line = line(f.getName());
        String name = f.getSimpleName();
        String type = staticType(f.getTarget());
        Expr site;
        if (type != null) {
            if (name.equals("class")) {
                return new Expr.Unknown("a class literal", line);
            }
            JavaType.Variable variable = f.getName().getFieldType();
            String owner = variable == null ? null : fqn(variable.getOwner());
            site = new Expr.Field(null, owner == null ? type : owner, name, owner != null, line);
        } else {
            Expr target = lower(f.getTarget());
            String owner = fqn(f.getTarget().getType());
            if (owner == null && target instanceof Expr.This t) {
                owner = t.type();
            }
            site = new Expr.Field(target, owner, name, owner != null, line);
        }
        scope.method.sites.add(site);
        return site;
    }

    private Expr call(J.MethodInvocation m) {
        int line = line(m.getName());
        String name = m.getSimpleName();
        JavaType.Method methodType = m.getMethodType();
        String owner = methodType == null ? null : fqn(methodType.getDeclaringType());
        Expr target = null;
        Expression select = m.getSelect();
        if (select != null) {
            String type = staticType(select);
            if (type == null) {
                target = lower(select);
                if (owner == null) {
                    owner = receiverType(select, target);
                }
            } else if (owner == null) {
                owner = type;
            }
        } else if (owner == null) {
            owner = staticImports.getOrDefault(name, scope.unit.name);
        }
        Expr outerReceiver = receiver;
        receiver = target;
        Expr.Supplied outerCallback = callback;
        List<Expr> args = new ArrayList<>();
        List<Expression> given = m.getArguments().stream().filter(a -> !(a instanceof J.Empty)).toList();
        for (Expression argument : given) {
            callback = owner == null ? null : new Expr.Supplied(owner, name, given.size(), args.size(), 0, line);
            args.add(lower(argument));
        }
        callback = outerCallback;
        receiver = outerReceiver;
        if (select == null && (name.equals("this") || name.equals("super"))) {
            String type = name.equals("this") || scope.unit.supertypes.isEmpty() ? scope.unit.name : scope.unit.supertypes.getFirst();
            Expr site = new Expr.New(type, args, true, line);
            scope.method.sites.add(site);
            return site;
        }
        missingTypes |= methodType == null;
        Expr site = new Expr.Call(target, owner, name, args, methodType != null, line, target == null ? null : fqn(select.getType()));
        scope.method.sites.add(site);
        return site;
    }

    /** Best guess at a receiver's type when the compiler has none. */
    private String receiverType(Expression select, Expr lowered) {
        String type = fqn(select.getType());
        if (type != null) {
            return type;
        }
        if (select instanceof J.Identifier i) {
            for (Scope s = scope; s != null; s = s.outer) {
                String declared = s.locals.containsKey(i.getSimpleName())
                        ? s.locals.get(i.getSimpleName()) : s.fieldTypes.get(i.getSimpleName());
                if (declared != null) {
                    return declared;
                }
            }
        }
        // X.getInstance(..).foo() and X.builder().foo(): assume the factory returns its own type.
        return switch (lowered) {
            case Expr.New n -> n.type();
            case Expr.Call c -> c.owner();
            default -> null;
        };
    }

    private Expr newClass(J.NewClass n) {
        int line = line(n);
        String type = fqn(n.getType());
        boolean typed = type != null;
        if (type == null && n.getClazz() != null) {
            type = typeName(n.getClazz());
            missingTypes = true;
        }
        if (n.getEnclosing() != null) {
            lower(n.getEnclosing());
        }
        List<Expr> args = args(n.getArguments());
        if (n.getBody() != null) {
            String base = n.getClazz() == null ? type : typeName(n.getClazz());
            CodeUnit body = new CodeUnit(scope.unit.name + "$" + ++anonymous, path, test);
            if (base != null) {
                body.supertypes.add(base);
            }
            Scope here = scope;
            int savedOrder = order;
            Deque<List<Expr>> savedResults = lambdaResults;
            Expr savedReceiver = receiver;
            lambdaResults = new ArrayDeque<>();
            receiver = null;
            classBody(body, n.getBody(), null, line);
            lambdaResults = savedResults;
            receiver = savedReceiver;
            scope = here;
            order = savedOrder;
            type = base;
        }
        Expr site = new Expr.New(type, args, typed, line);
        scope.method.sites.add(site);
        return site;
    }

    private List<Expr> args(List<Expression> expressions) {
        if (expressions == null) {
            return List.of();
        }
        List<Expr> args = new ArrayList<>();
        for (Expression e : expressions) {
            if (!(e instanceof J.Empty)) {
                args.add(lower(e));
            }
        }
        return args;
    }

    // ---------------------------------------------------------------- names and types

    private boolean isLocal(String name) {
        for (Scope s = scope; s != null; s = s.outer) {
            if (s.locals.containsKey(name)) {
                return true;
            }
            if (s.fieldTypes.containsKey(name)) {
                return false;
            }
        }
        return false;
    }

    /** The type's name if this expression names a type, as in {@code Cipher.getInstance}; otherwise null. */
    private String staticType(J tree) {
        if (tree instanceof J.Identifier i) {
            String name = i.getSimpleName();
            if (name.equals("this") || name.equals("super") || i.getFieldType() != null || isLocal(name)) {
                return null;
            }
            for (Scope s = scope; s != null; s = s.outer) {
                if (s.fieldTypes.containsKey(name)) {
                    return null;
                }
            }
            String known = fqn(i.getType());
            return known != null ? known : Character.isUpperCase(name.charAt(0)) ? resolve(name) : null;
        }
        if (tree instanceof J.FieldAccess f && f.getName().getFieldType() == null) {
            String known = fqn(f.getType());
            if (known != null && Character.isUpperCase(f.getSimpleName().charAt(0))) {
                return known;
            }
            if (!Character.isUpperCase(f.getSimpleName().charAt(0))) {
                return null;
            }
            String outer = staticType(f.getTarget());
            if (outer != null) {
                return outer + "$" + f.getSimpleName();
            }
            String text = f.toString().replaceAll("\\s", "");
            return text.matches("[a-z][\\w.]*\\.[A-Z]\\w*") ? text : null;
        }
        return null;
    }

    private String declaredType(J.VariableDeclarations v, J.VariableDeclarations.NamedVariable n) {
        String known = fqn(n.getType());
        if (known != null) {
            return known;
        }
        String named = v.getTypeExpression() == null ? null : typeName(v.getTypeExpression());
        if ((named == null || named.endsWith(".var")) && n.getInitializer() instanceof J.MethodInvocation m
                && m.getSelect() != null) {
            return staticType(m.getSelect());
        }
        if ((named == null || named.endsWith(".var")) && n.getInitializer() instanceof J.NewClass c && c.getClazz() != null) {
            return typeName(c.getClazz());
        }
        return named;
    }

    private String typeName(TypeTree tree) {
        String known = fqn(tree.getType());
        if (known != null) {
            return known;
        }
        return switch (tree) {
            case J.Identifier i -> resolve(i.getSimpleName());
            case J.ParameterizedType p when p.getClazz() instanceof TypeTree t -> typeName(t);
            case J.FieldAccess f -> staticType(f);
            case J.AnnotatedType a -> typeName(a.getTypeExpression());
            default -> null;
        };
    }

    private String resolve(String simpleName) {
        if (imports.containsKey(simpleName)) {
            return imports.get(simpleName);
        }
        for (String star : starImports) {
            if (libraryTypes.contains(star + "." + simpleName)) {
                return star + "." + simpleName;
            }
        }
        return packageName.isEmpty() ? simpleName : packageName + "." + simpleName;
    }

    private static String fqn(JavaType type) {
        if (type instanceof JavaType.Unknown || type instanceof JavaType.Primitive) {
            return null;
        }
        JavaType.FullyQualified known = TypeUtils.asFullyQualified(type);
        return known == null || known instanceof JavaType.Unknown ? null : known.getFullyQualifiedName();
    }

    private int line(J tree) {
        return tree == null ? 0 : lines.getOrDefault(tree.getId(), 0);
    }
}
