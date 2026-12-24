package io.cryptoatlas.collector.code;

import java.util.ArrayList;
import java.util.List;

/** One class, interface, enum or record, reduced to what value tracking needs. */
public final class CodeUnit {

    public final String name;
    public final String path;
    public final boolean test;
    /** The jar this class came from, or an empty text for the project's own code. */
    public String origin = "";
    public final List<String> supertypes = new ArrayList<>();
    public final List<FieldDef> fields = new ArrayList<>();
    public final List<Constant> constants = new ArrayList<>();
    public final List<Method> methods = new ArrayList<>();
    /** Prefix from {@code @ConfigurationProperties}, or null. */
    public String configPrefix;
    /** For the body of an enum constant: the enum and the constant. Null for every other class. */
    public String constantOf;
    public String constantName;

    public CodeUnit(String name, String path, boolean test) {
        this.name = name;
        this.path = path;
        this.test = test;
    }

    /** @param configValue text of a Spring {@code @Value} annotation, or null */
    public record FieldDef(String name, Expr initializer, String configValue, int line) {
    }

    /** An enum constant and its constructor arguments. {@code body} is the class of a constant with its own methods. */
    public record Constant(String name, List<Expr> args, String body, int line) {
    }

    /** @param configValue text of a Spring {@code @Value} annotation, or null */
    public record Param(String name, String configValue) {
    }

    /** @param field true when {@code target} is a field of the enclosing class rather than a local */
    public record Assignment(String target, boolean field, Expr value, Position position, int line) {
    }

    public static final class Method {
        public final CodeUnit owner;
        public final String name;
        public final List<Param> params;
        public final boolean varargs;
        public final int line;
        public final List<Assignment> assignments = new ArrayList<>();
        public final List<Expr> returns = new ArrayList<>();
        /** Every call, constructor and field read in the body, in reading order. */
        public final List<Expr> sites = new ArrayList<>();
        /** For local and anonymous classes: the method they were written in. */
        public final Method enclosing;

        public Method(CodeUnit owner, String name, List<Param> params, boolean varargs, int line, Method enclosing) {
            this.owner = owner;
            this.name = name;
            this.params = params;
            this.varargs = varargs;
            this.line = line;
            this.enclosing = enclosing;
        }

        public boolean accepts(int argumentCount) {
            return varargs ? argumentCount >= params.size() - 1 : argumentCount == params.size();
        }

        public String symbol() {
            String type = owner.name.substring(owner.name.lastIndexOf('.') + 1).replace('$', '.');
            return name.equals("<clinit>") ? type : type + "#" + (name.equals("<init>") ? "new" : name);
        }
    }
}
