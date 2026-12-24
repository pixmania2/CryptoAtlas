package io.cryptoatlas.collector.bytecode;

import io.cryptoatlas.collector.code.CodeUnit;
import io.cryptoatlas.collector.code.CodeUnit.Assignment;
import io.cryptoatlas.collector.code.CodeUnit.Constant;
import io.cryptoatlas.collector.code.CodeUnit.FieldDef;
import io.cryptoatlas.collector.code.CodeUnit.Method;
import io.cryptoatlas.collector.code.CodeUnit.Param;
import io.cryptoatlas.collector.code.Expr;
import io.cryptoatlas.collector.code.Position;

import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attributes;
import java.lang.classfile.AttributedElement;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.ArrayLoadInstruction;
import java.lang.classfile.instruction.ArrayStoreInstruction;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.ConvertInstruction;
import java.lang.classfile.instruction.ExceptionCatch;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.IncrementInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.classfile.instruction.LineNumber;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.LocalVariable;
import java.lang.classfile.instruction.LookupSwitchInstruction;
import java.lang.classfile.instruction.MonitorInstruction;
import java.lang.classfile.instruction.NewMultiArrayInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.classfile.instruction.NewPrimitiveArrayInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.lang.classfile.instruction.OperatorInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.classfile.instruction.StackInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.classfile.instruction.TableSwitchInstruction;
import java.lang.classfile.instruction.ThrowInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns a compiled class into the same small language that source is lowered to, by running each method on
 * symbolic values. Locals and the operand stack hold {@link Expr}s instead of numbers and objects.
 */
final class BytecodeLowering {

    private static final Position ANYWHERE = new Position(Integer.MAX_VALUE, List.of());
    private static final Set<String> SPREAD_OWNERS = Set.of("java.util.List", "java.util.Set", "java.util.Map",
            "java.lang.String", "java.util.Arrays", "java.util.stream.Stream");

    private final CodeUnit unit;
    private final ClassModel model;
    private final boolean isEnum;
    private final List<Method> entries = new ArrayList<>();
    private int skipped;

    private BytecodeLowering(ClassModel model, String path, boolean test) {
        this.model = model;
        this.unit = new CodeUnit(name(model.thisClass().asSymbol()), path, test);
        this.isEnum = model.flags().has(AccessFlag.ENUM);
    }

    /** @param entries methods a framework or the JVM calls, if this class belongs to the application */
    record Lowered(CodeUnit unit, List<Method> entries, int skippedMethods) {
    }

    static Lowered lower(ClassModel model, String path, boolean test) {
        BytecodeLowering lowering = new BytecodeLowering(model, path, test);
        lowering.run();
        return new Lowered(lowering.unit, lowering.entries, lowering.skipped);
    }

    static String name(ClassDesc type) {
        if (type.isArray()) {
            return name(type.componentType()) + "[]";
        }
        String pkg = type.packageName();
        if (type.isPrimitive()) {
            return type.displayName();
        }
        String simple = type.descriptorString().substring(1, type.descriptorString().length() - 1);
        return pkg.isEmpty() ? simple : pkg + "." + simple.substring(pkg.length() + 1);
    }

    private void run() {
        model.superclass().map(c -> name(c.asSymbol())).filter(n -> !n.equals("java.lang.Object")).ifPresent(unit.supertypes::add);
        model.interfaces().forEach(i -> unit.supertypes.add(name(i.asSymbol())));
        annotation(model, "Lorg/springframework/boot/context/properties/ConfigurationProperties;")
                .ifPresent(prefix -> unit.configPrefix = prefix);
        for (FieldModel f : model.fields()) {
            Expr initial = f.findAttribute(Attributes.constantValue())
                    .map(v -> (Expr) literal(v.constant().constantValue(), 0)).orElse(null);
            unit.fields.add(new FieldDef(f.fieldName().stringValue(), initial, value(f), 0));
        }
        boolean managed = fromFramework(model) || unit.supertypes.stream().anyMatch(BytecodeLowering::isFramework);
        boolean initializer = false;
        for (MethodModel m : model.methods()) {
            Method method = new Method(unit, m.methodName().stringValue(), params(m), false, firstLine(m), null);
            unit.methods.add(method);
            boolean main = method.name.equals("main") && m.flags().has(AccessFlag.STATIC);
            if (main || !m.flags().has(AccessFlag.PRIVATE) && (managed || fromFramework(m))) {
                entries.add(method);
            }
            initializer |= method.name.equals("<clinit>");
            m.code().ifPresent(code -> {
                try {
                    new Body(method, m, code).run();
                } catch (RuntimeException e) {
                    skipped++; // unusual bytecode, such as from an obfuscator; the rest of the class is still useful
                }
            });
        }
        if (!initializer) {
            unit.methods.add(new Method(unit, "<clinit>", List.of(), false, 0, null));
        }
    }

    /** Spring, Jakarta and similar containers create annotated classes and call their methods themselves. */
    private static boolean fromFramework(AttributedElement element) {
        return element.findAttribute(Attributes.runtimeVisibleAnnotations()).map(all -> all.annotations().stream()
                .anyMatch(a -> isFramework(name(a.classSymbol())))).orElse(false);
    }

    private static boolean isFramework(String type) {
        return type.startsWith("org.springframework.") || type.startsWith("jakarta.") || type.startsWith("javax.servlet.")
                || type.startsWith("javax.ws.rs.") || type.startsWith("javax.inject.") || type.startsWith("io.quarkus.")
                || type.startsWith("io.micronaut.");
    }

    private static int firstLine(MethodModel m) {
        return m.code().flatMap(c -> c.elementStream().filter(LineNumber.class::isInstance).findFirst())
                .map(e -> ((LineNumber) e).line()).orElse(0);
    }

    private static List<Param> params(MethodModel m) {
        MethodTypeDesc type = m.methodTypeSymbol();
        Map<Integer, String> names = new HashMap<>();
        m.code().ifPresent(code -> code.elementStream().forEach(e -> {
            if (e instanceof LocalVariable v) {
                names.putIfAbsent(v.slot(), v.name().stringValue());
            }
        }));
        List<List<Annotation>> annotations = m.findAttribute(Attributes.runtimeVisibleParameterAnnotations())
                .map(a -> a.parameterAnnotations()).orElse(List.of());
        List<Param> params = new ArrayList<>();
        int slot = m.flags().has(AccessFlag.STATIC) ? 0 : 1;
        for (int i = 0; i < type.parameterCount(); i++) {
            String value = i < annotations.size() ? annotations.get(i).stream().filter(a -> isValue(a))
                    .map(BytecodeLowering::text).findFirst().orElse(null) : null;
            // The slot keeps two parameters apart if a compiler or obfuscator gave them the same name.
            String name = names.getOrDefault(slot, "arg" + i);
            boolean taken = params.stream().anyMatch(p -> p.name().equals(name));
            params.add(new Param(taken ? name + slot : name, value));
            slot += TypeKind.from(type.parameterType(i)).slotSize();
        }
        return params;
    }

    private static boolean isValue(Annotation a) {
        return a.className().stringValue().equals("Lorg/springframework/beans/factory/annotation/Value;");
    }

    private static String value(FieldModel f) {
        return annotation(f, "Lorg/springframework/beans/factory/annotation/Value;").orElse(null);
    }

    private static java.util.Optional<String> annotation(AttributedElement on, String type) {
        return on.findAttribute(Attributes.runtimeVisibleAnnotations()).flatMap(all -> all.annotations().stream()
                .filter(a -> a.className().stringValue().equals(type)).map(BytecodeLowering::text)
                .filter(java.util.Objects::nonNull).findFirst());
    }

    private static String text(Annotation a) {
        return a.elements().stream().filter(e -> e.name().stringValue().equals("value") || e.name().stringValue().equals("prefix"))
                .map(e -> e.value() instanceof AnnotationValue.OfString s ? s.stringValue() : null)
                .filter(java.util.Objects::nonNull).findFirst().orElse(null);
    }

    private static Expr literal(ConstantDesc value, int line) {
        return switch (value) {
            case String s -> new Expr.Literal(s, line);
            case Integer i -> new Expr.Literal(i, line);
            case Long l -> new Expr.Literal(l, line);
            case Float f -> new Expr.Literal(f, line);
            case Double d -> new Expr.Literal(d, line);
            case ClassDesc c -> new Expr.Literal(name(c), line);
            case null, default -> new Expr.Unknown("a constant", line);
        };
    }

    /** One entry on the operand stack. Long and double entries are wide, which changes what dup and pop do. */
    private record Slot(Expr value, boolean wide) {
    }

    private record State(Expr[] locals, List<Slot> stack) {
        State copy() {
            return new State(locals.clone(), new ArrayList<>(stack));
        }
    }

    /** A straight run of instructions. */
    private static final class Block {
        final int index;
        final List<CodeElement> body = new ArrayList<>();
        final List<Block> next = new ArrayList<>();
        final List<Block> handlers = new ArrayList<>();
        final List<State> arriving = new ArrayList<>();
        /** Loop variables of a loop header, by local slot. */
        Map<Integer, Expr.Local> loop;
        boolean header;
        boolean handler;
        int order = -1;
        int line;

        Block(int index) {
            this.index = index;
        }
    }

    /** Runs one method. */
    private final class Body {

        private final Method method;
        private final MethodModel source;
        private final CodeModel code;
        private final Map<Expr, Integer> uninitialized = new IdentityHashMap<>();
        private Expr[] locals;
        private List<Slot> stack;
        private int line;
        private int serial;

        Body(Method method, MethodModel source, CodeModel code) {
            this.method = method;
            this.source = source;
            this.code = code;
        }

        void run() {
            List<Block> blocks = blocks();
            if (blocks.isEmpty()) {
                return;
            }
            List<Block> order = order(blocks);
            Block entry = blocks.getFirst();
            entry.arriving.add(entryState());
            for (Block b : order) {
                if (b.arriving.isEmpty()) {
                    continue; // code that nothing jumps to
                }
                State in = arrive(b);
                locals = in.locals;
                stack = in.stack;
                line = b.line;
                for (Block h : b.handlers) {
                    leaveTo(h, b, new State(locals.clone(), exception()));
                }
                for (CodeElement e : b.body) {
                    if (e instanceof LineNumber n) {
                        line = n.line();
                    } else if (e instanceof Instruction i) {
                        step(i);
                    }
                }
                for (Block h : b.handlers) {
                    leaveTo(h, b, new State(locals.clone(), exception()));
                }
                for (Block n : b.next) {
                    leaveTo(n, b, new State(locals, stack).copy());
                }
            }
        }

        private List<Slot> exception() {
            return new ArrayList<>(List.of(new Slot(new Expr.Unknown("an exception", line), false)));
        }

        private State entryState() {
            Expr[] start = new Expr[code.elementStream().mapToInt(e -> switch (e) {
                case LoadInstruction l -> l.slot() + 1;
                case StoreInstruction s -> s.slot() + 1;
                case IncrementInstruction i -> i.slot() + 1;
                default -> 0;
            }).max().orElse(0) + 2 + 2 * method.params.size() + 1];
            int slot = 0;
            if (!source.flags().has(AccessFlag.STATIC)) {
                start[slot++] = new Expr.This(unit.name, 0);
            }
            MethodTypeDesc type = source.methodTypeSymbol();
            for (int i = 0; i < type.parameterCount(); i++) {
                start[slot] = new Expr.Local(method.params.get(i).name(), ANYWHERE, 0);
                slot += TypeKind.from(type.parameterType(i)).slotSize();
            }
            return new State(start, new ArrayList<>());
        }

        // ------------------------------------------------------------ blocks

        private List<Block> blocks() {
            Set<Label> targets = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
            List<ExceptionCatch> catches = new ArrayList<>();
            for (CodeElement e : code) {
                switch (e) {
                    case BranchInstruction b -> targets.add(b.target());
                    case TableSwitchInstruction s -> {
                        targets.add(s.defaultTarget());
                        s.cases().forEach(c -> targets.add(c.target()));
                    }
                    case LookupSwitchInstruction s -> {
                        targets.add(s.defaultTarget());
                        s.cases().forEach(c -> targets.add(c.target()));
                    }
                    case ExceptionCatch c -> {
                        catches.add(c);
                        targets.add(c.handler());
                        targets.add(c.tryStart());
                        targets.add(c.tryEnd());
                    }
                    default -> {
                    }
                }
            }
            List<Block> blocks = new ArrayList<>();
            Map<Label, Block> at = new IdentityHashMap<>();
            Block current = new Block(0);
            blocks.add(current);
            boolean ended = false;
            int lastLine = 0;
            for (CodeElement e : code) {
                if (e instanceof LabelTarget t) {
                    if (targets.contains(t.label())) {
                        if (!current.body.isEmpty()) {
                            Block following = new Block(blocks.size());
                            following.line = lastLine;
                            blocks.add(following);
                            if (!ended) {
                                current.next.add(following);
                            }
                            current = following;
                            ended = false;
                        }
                        at.put(t.label(), current);
                    }
                    continue;
                }
                if (e instanceof LineNumber n) {
                    lastLine = n.line();
                }
                if (ended && e instanceof Instruction) {
                    current = new Block(blocks.size());
                    current.line = lastLine;
                    blocks.add(current);
                    ended = false;
                }
                current.body.add(e);
                boolean jump = e instanceof BranchInstruction || e instanceof TableSwitchInstruction || e instanceof LookupSwitchInstruction;
                if (jump || e instanceof ReturnInstruction || e instanceof ThrowInstruction) {
                    boolean fallsThrough = e instanceof BranchInstruction b && b.opcode() != java.lang.classfile.Opcode.GOTO
                            && b.opcode() != java.lang.classfile.Opcode.GOTO_W;
                    if (fallsThrough) {
                        Block following = new Block(blocks.size());
                        following.line = lastLine;
                        blocks.add(following);
                        current.next.add(following);
                        current = following;
                    } else {
                        ended = true;
                    }
                }
            }
            for (Block b : blocks) {
                if (b.body.isEmpty()) {
                    continue;
                }
                CodeElement last = b.body.getLast();
                switch (last) {
                    case BranchInstruction j -> link(b, at.get(j.target()));
                    case TableSwitchInstruction s -> {
                        link(b, at.get(s.defaultTarget()));
                        for (SwitchCase c : s.cases()) {
                            link(b, at.get(c.target()));
                        }
                    }
                    case LookupSwitchInstruction s -> {
                        link(b, at.get(s.defaultTarget()));
                        for (SwitchCase c : s.cases()) {
                            link(b, at.get(c.target()));
                        }
                    }
                    default -> {
                    }
                }
            }
            for (ExceptionCatch c : catches) {
                Block from = at.get(c.tryStart());
                Block to = at.get(c.tryEnd());
                Block handler = at.get(c.handler());
                if (from == null || handler == null) {
                    continue;
                }
                handler.handler = true;
                int end = to == null ? blocks.size() : to.index;
                for (int i = from.index; i < end; i++) {
                    if (blocks.get(i) != handler && !blocks.get(i).handlers.contains(handler)) {
                        blocks.get(i).handlers.add(handler);
                    }
                }
            }
            return blocks;
        }

        private static void link(Block from, Block to) {
            if (to != null && !from.next.contains(to)) {
                from.next.add(to);
            }
        }

        /** Reverse post-order, so every block comes after the blocks that lead to it, except around a loop. */
        private static List<Block> order(List<Block> blocks) {
            List<Block> post = new ArrayList<>();
            boolean[] seen = new boolean[blocks.size()];
            java.util.ArrayDeque<Object[]> work = new java.util.ArrayDeque<>();
            work.push(new Object[] {blocks.getFirst(), 0});
            seen[0] = true;
            while (!work.isEmpty()) {
                Object[] top = work.peek();
                Block b = (Block) top[0];
                int i = (Integer) top[1];
                if (i < b.next.size() + b.handlers.size()) {
                    top[1] = i + 1;
                    Block n = i < b.next.size() ? b.next.get(i) : b.handlers.get(i - b.next.size());
                    if (!seen[n.index]) {
                        seen[n.index] = true;
                        work.push(new Object[] {n, 0});
                    }
                } else {
                    post.add(b);
                    work.pop();
                }
            }
            List<Block> order = post.reversed();
            for (int i = 0; i < order.size(); i++) {
                order.get(i).order = i;
            }
            for (Block b : order) {
                b.next.stream().filter(n -> n.order <= b.order).forEach(n -> n.header = true);
                b.handlers.stream().filter(n -> n.order <= b.order).forEach(n -> n.header = true);
            }
            return order;
        }

        private void leaveTo(Block to, Block from, State state) {
            if (to.order > from.order) {
                to.arriving.add(state);
            } else if (to.loop != null) {
                to.loop.forEach((slot, variable) -> assign(variable, state.locals[slot]));
            }
        }

        private void assign(Expr.Local variable, Expr value) {
            if (value != null && value != variable) {
                method.assignments.add(new Assignment(variable.name(), false, value,
                        new Position(++serial, List.of(2 * serial + 2)), line));
            }
        }

        private State arrive(Block b) {
            State first = b.arriving.getFirst();
            Expr[] merged = first.locals.clone();
            for (int slot = 0; slot < merged.length; slot++) {
                for (State s : b.arriving) {
                    merged[slot] = either(merged[slot], s.locals[slot]);
                }
            }
            List<Slot> mergedStack = new ArrayList<>(first.stack);
            for (State s : b.arriving) {
                for (int i = 0; i < mergedStack.size() && i < s.stack.size(); i++) {
                    mergedStack.set(i, new Slot(either(mergedStack.get(i).value, s.stack.get(i).value), mergedStack.get(i).wide));
                }
            }
            if (b.header) {
                b.loop = new HashMap<>();
                for (int slot = 0; slot < merged.length; slot++) {
                    if (merged[slot] != null && !(merged[slot] instanceof Expr.This)) {
                        Expr.Local variable = new Expr.Local("#" + method.assignments.size() + "." + b.index + "." + slot, ANYWHERE, b.line);
                        assign(variable, merged[slot]);
                        b.loop.put(slot, variable);
                        merged[slot] = variable;
                    }
                }
            }
            return new State(merged, mergedStack);
        }

        private Expr either(Expr a, Expr b) {
            if (a == b || b == null) {
                return a;
            }
            if (a == null) {
                return b;
            }
            List<Expr> options = new ArrayList<>();
            for (Expr side : List.of(a, b)) {
                List<Expr> parts = side instanceof Expr.Choice c && c.selector() == null
                        ? c.cases().stream().map(Expr.Case::value).toList() : List.of(side);
                for (Expr p : parts) {
                    if (options.stream().noneMatch(o -> o == p || o instanceof Expr.Literal x && x.equals(p))) {
                        options.add(p);
                    }
                }
            }
            return options.size() == 1 ? options.getFirst()
                    : new Expr.Choice(null, options.stream().map(o -> new Expr.Case(List.of(), o)).toList(), line);
        }

        // ------------------------------------------------------------ instructions

        private void push(Expr value) {
            stack.add(new Slot(value, false));
        }

        private void push(Expr value, ClassDesc type) {
            TypeKind kind = TypeKind.from(type);
            if (kind != TypeKind.VOID) {
                stack.add(new Slot(value, kind.slotSize() == 2));
            }
        }

        private Expr pop() {
            return stack.removeLast().value;
        }

        private List<Expr> pop(int count) {
            List<Expr> values = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                values.addFirst(pop());
            }
            return values;
        }

        private void unknown(String why, boolean wide) {
            stack.add(new Slot(new Expr.Unknown(why, line), wide));
        }

        private void step(Instruction instruction) {
            switch (instruction) {
                case ConstantInstruction c -> stack.add(new Slot(c.typeKind() == TypeKind.REFERENCE && c.constantValue() == java.lang.constant.ConstantDescs.NULL
                        ? new Expr.Literal(null, line) : literal(c.constantValue(), line), c.typeKind().slotSize() == 2));
                case LoadInstruction l -> stack.add(new Slot(locals[l.slot()] == null
                        ? new Expr.Unknown("a variable", line) : locals[l.slot()], l.typeKind().slotSize() == 2));
                case StoreInstruction s -> locals[s.slot()] = pop();
                case IncrementInstruction i -> locals[i.slot()] = new Expr.Unknown("a counter", line);
                case FieldInstruction f -> field(f);
                case InvokeInstruction i -> invoke(i);
                case InvokeDynamicInstruction d -> dynamic(d);
                case NewObjectInstruction n -> {
                    Expr placeholder = new Expr.Unknown("an object", line);
                    uninitialized.put(placeholder, line);
                    push(placeholder);
                }
                case NewReferenceArrayInstruction a -> array();
                case NewPrimitiveArrayInstruction a -> array();
                case NewMultiArrayInstruction a -> {
                    pop(a.dimensions());
                    push(new Expr.ArrayOf(new ArrayList<>(), line));
                }
                case ArrayStoreInstruction a -> {
                    Expr value = pop();
                    pop();
                    if (pop() instanceof Expr.ArrayOf array && array.elements().stream().noneMatch(e -> e == value)) {
                        array.elements().add(value);
                    }
                }
                case ArrayLoadInstruction a -> {
                    Expr index = pop();
                    Expr array = pop();
                    stack.add(new Slot(new Expr.Element(array, index, line), a.typeKind().slotSize() == 2));
                }
                case TypeCheckInstruction t -> {
                    if (t.opcode() == java.lang.classfile.Opcode.INSTANCEOF) {
                        pop();
                        unknown("a type check", false);
                    }
                }
                case ConvertInstruction c -> {
                    Expr value = pop();
                    stack.add(new Slot(value, c.toType().slotSize() == 2));
                }
                case OperatorInstruction o -> operator(o);
                case BranchInstruction b -> {
                    switch (b.opcode()) {
                        case GOTO, GOTO_W -> {
                        }
                        case IFEQ, IFNE, IFLT, IFGE, IFGT, IFLE, IFNULL, IFNONNULL -> pop();
                        case IF_ACMPEQ, IF_ACMPNE -> {
                            // "algorithm == RS512" asks about an algorithm and does not use it
                            List<Expr> compared = pop(2);
                            method.sites.removeIf(s -> s instanceof Expr.Field && compared.stream().anyMatch(c -> c == s));
                        }
                        default -> pop(2);
                    }
                }
                case TableSwitchInstruction s -> pop();
                case LookupSwitchInstruction s -> pop();
                case ReturnInstruction r -> {
                    if (r.typeKind() != TypeKind.VOID) {
                        method.returns.add(pop());
                    }
                }
                case ThrowInstruction t -> pop();
                case MonitorInstruction m -> pop();
                case StackInstruction s -> shuffle(s);
                default -> {
                }
            }
        }

        private void array() {
            Expr size = pop();
            // A byte or int array of known size and no written values is a buffer, not a list of names.
            push(new Expr.ArrayOf(new ArrayList<>(), size.line()));
        }

        private void operator(OperatorInstruction o) {
            boolean unary = switch (o.opcode()) {
                case INEG, LNEG, FNEG, DNEG, ARRAYLENGTH -> true;
                default -> false;
            };
            List<Expr> operands = pop(unary ? 1 : 2);
            Expr result = new Expr.Unknown("a calculation", line);
            if (!unary && operands.get(0) instanceof Expr.Literal(Integer a, int l) && operands.get(1) instanceof Expr.Literal(Integer b, int r)) {
                Integer value = switch (o.opcode()) {
                    case IADD -> a + b;
                    case ISUB -> a - b;
                    case IMUL -> a * b;
                    case IDIV -> b == 0 ? null : a / b;
                    default -> null;
                };
                result = value == null ? result : new Expr.Literal(value, line);
            }
            stack.add(new Slot(result, o.opcode() != java.lang.classfile.Opcode.ARRAYLENGTH && o.typeKind().slotSize() == 2
                    && !o.opcode().name().contains("CMP")));
        }

        private void shuffle(StackInstruction s) {
            int n = stack.size();
            Slot top = stack.getLast();
            switch (s.opcode()) {
                case POP -> stack.removeLast();
                case POP2 -> {
                    stack.removeLast();
                    if (!top.wide) {
                        stack.removeLast();
                    }
                }
                case DUP -> stack.add(top);
                case DUP_X1 -> stack.add(n - 2, top);
                case DUP_X2 -> stack.add(stack.get(n - 2).wide ? n - 2 : n - 3, top);
                case DUP2 -> {
                    if (top.wide) {
                        stack.add(top);
                    } else {
                        stack.addAll(List.of(stack.get(n - 2), top));
                    }
                }
                case DUP2_X1 -> {
                    if (top.wide) {
                        stack.add(n - 2, top);
                    } else {
                        stack.addAll(n - 3, List.of(stack.get(n - 2), top));
                    }
                }
                case DUP2_X2 -> {
                    if (top.wide) {
                        stack.add(stack.get(n - 2).wide ? n - 2 : n - 3, top);
                    } else {
                        stack.addAll(stack.get(n - 3).wide ? n - 3 : n - 4, List.of(stack.get(n - 2), top));
                    }
                }
                case SWAP -> {
                    stack.removeLast();
                    stack.add(n - 2, top);
                }
                default -> throw new IllegalStateException("Unexpected " + s.opcode());
            }
        }

        private void field(FieldInstruction f) {
            String owner = name(f.owner().asSymbol());
            String field = f.name().stringValue();
            switch (f.opcode()) {
                case GETSTATIC, GETFIELD -> {
                    Expr target = f.opcode() == java.lang.classfile.Opcode.GETFIELD ? pop() : null;
                    Expr site = new Expr.Field(target, owner, field, true, line);
                    method.sites.add(site);
                    push(site, f.typeSymbol());
                }
                default -> {
                    Expr value = pop();
                    Expr target = f.opcode() == java.lang.classfile.Opcode.PUTFIELD ? pop() : null;
                    if (isEnum && method.name.equals("<clinit>") && owner.equals(unit.name) && value instanceof Expr.New made
                            && f.typeSymbol().equals(model.thisClass().asSymbol())) {
                        String body = made.type().equals(unit.name) ? null : made.type();
                        unit.constants.add(new Constant(field, made.args(), body, line));
                    } else if (owner.equals(unit.name) && (target == null || target instanceof Expr.This)) {
                        method.assignments.add(new Assignment(field, true, value, new Position(++serial, List.of(2 * serial + 2)), line));
                    }
                }
            }
        }

        private void invoke(InvokeInstruction i) {
            MethodTypeDesc type = i.typeSymbol();
            String owner = name(i.owner().asSymbol());
            String called = i.name().stringValue();
            List<Expr> args = pop(type.parameterCount());
            for (int a = 0; a < args.size(); a++) {
                boolean character = type.parameterType(a).descriptorString().equals("C")
                        || a == 0 && owner.equals("java.lang.String") && (called.equals("indexOf") || called.equals("lastIndexOf"));
                if (character && args.get(a) instanceof Expr.Literal(Integer c, int at)) {
                    args.set(a, new Expr.Literal(String.valueOf((char) c.intValue()), at)); // compiled code keeps characters as numbers
                }
            }
            if (called.equals("<init>")) {
                args = callbacks(args, null, owner, called);
                Expr object = pop();
                Expr made = new Expr.New(owner, args, true, uninitialized.getOrDefault(object, line));
                method.sites.add(made);
                if (uninitialized.remove(object) != null) {
                    replace(object, made);
                }
                return;
            }
            Expr target = i.opcode() == java.lang.classfile.Opcode.INVOKESTATIC ? null : pop();
            args = callbacks(args, target, owner, called);
            if (i.opcode() == java.lang.classfile.Opcode.INVOKESPECIAL && !owner.equals(unit.name)) {
                target = new Expr.This(owner, line);
            }
            if (SPREAD_OWNERS.contains(owner) && !args.isEmpty() && args.getLast() instanceof Expr.ArrayOf rest
                    && type.parameterType(type.parameterCount() - 1).isArray()) {
                args = new ArrayList<>(args.subList(0, args.size() - 1));
                args.addAll(rest.elements());
            }
            Expr site = new Expr.Call(target, owner, called, args, true, line, target == null ? null : owner);
            method.sites.add(site);
            push(site, type.returnType());
        }

        private void replace(Expr before, Expr after) {
            for (int s = 0; s < stack.size(); s++) {
                if (stack.get(s).value == before) {
                    stack.set(s, new Slot(after, false));
                }
            }
            for (int s = 0; s < locals.length; s++) {
                if (locals[s] == before) {
                    locals[s] = after;
                }
            }
        }

        private void dynamic(InvokeDynamicInstruction d) {
            MethodTypeDesc type = d.typeSymbol();
            List<Expr> args = pop(type.parameterCount());
            String factory = d.bootstrapMethod().owner().displayName();
            if (factory.equals("StringConcatFactory")) {
                push(concat(d, args));
            } else if (factory.equals("LambdaMetafactory") && d.bootstrapArgs().size() > 1
                    && d.bootstrapArgs().get(1) instanceof DirectMethodHandleDesc target) {
                push(new Lambda(target, args, line).pending());
            } else {
                push(new Expr.Unknown("the result of " + d.name().stringValue(), line), type.returnType());
            }
        }

        private Expr concat(InvokeDynamicInstruction d, List<Expr> args) {
            Expr text = new Expr.Literal("", line);
            if (d.bootstrapArgs().isEmpty() || !(d.bootstrapArgs().getFirst() instanceof String recipe)) {
                for (Expr a : args) {
                    text = new Expr.Concat(text, a, line);
                }
                return text;
            }
            int arg = 0;
            int constant = 1;
            StringBuilder plain = new StringBuilder();
            for (char c : recipe.toCharArray()) {
                if (c != '\1' && c != '\2') {
                    plain.append(c);
                    continue;
                }
                text = new Expr.Concat(text, new Expr.Literal(plain.toString(), line), line);
                plain.setLength(0);
                text = new Expr.Concat(text, c == '\1' ? args.get(arg++) : literal(d.bootstrapArgs().get(constant++), line), line);
            }
            return new Expr.Concat(text, new Expr.Literal(plain.toString(), line), line);
        }

        // ------------------------------------------------------------ lambdas

        private final Map<Expr, Lambda> lambdas = new IdentityHashMap<>();

        /** A lambda or method reference. What it is called with is known only once it is passed to a method. */
        private final class Lambda {
            private final DirectMethodHandleDesc target;
            private final List<Expr> captured;
            private final int at;

            Lambda(DirectMethodHandleDesc target, List<Expr> captured, int at) {
                this.target = target;
                this.captured = captured;
                this.at = at;
            }

            Expr pending() {
                Expr made = with(null, null, null, 0, 0);
                lambdas.put(made, this);
                return made;
            }

            Expr with(Expr receiver, String owner, String called, int argumentCount, int argument) {
                MethodTypeDesc type = target.invocationType();
                List<Expr> values = new ArrayList<>(captured);
                for (int i = values.size(); i < type.parameterCount(); i++) {
                    // names.forEach(name -> ...): the parameter is one of the names.
                    boolean element = receiver != null && owner.startsWith("java.") && type.parameterCount() == captured.size() + 1;
                    values.add(element ? new Expr.Element(receiver, null, at) : owner == null ? new Expr.Unknown("the argument of a lambda", at)
                            : new Expr.Supplied(owner, called, argumentCount, argument, i - captured.size(), at));
                }
                String on = name(target.owner());
                Expr body;
                if (target.kind() == DirectMethodHandleDesc.Kind.CONSTRUCTOR) {
                    body = new Expr.New(on, values, true, at);
                } else {
                    boolean isStatic = switch (target.kind()) {
                        case STATIC, INTERFACE_STATIC -> true;
                        default -> false;
                    };
                    body = isStatic ? new Expr.Call(null, on, target.methodName(), values, true, at, null)
                            : new Expr.Call(values.getFirst(), on, target.methodName(), values.subList(1, values.size()), true, at, on);
                }
                if (owner != null) {
                    method.sites.removeIf(s -> s == lastBody);
                }
                lastBody = body;
                method.sites.add(body);
                return new Expr.Lambda(List.of(body), at);
            }

            private Expr lastBody;
        }

        private List<Expr> callbacks(List<Expr> args, Expr receiver, String owner, String called) {
            if (lambdas.isEmpty()) {
                return args;
            }
            List<Expr> out = new ArrayList<>(args);
            for (int i = 0; i < out.size(); i++) {
                Lambda lambda = lambdas.get(out.get(i));
                if (lambda != null) {
                    out.set(i, lambda.with(receiver, owner, called, args.size(), i));
                }
            }
            return out;
        }
    }
}
