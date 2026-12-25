package io.cryptoatlas.collector.code;

import java.util.List;

/**
 * A small expression language that keeps only what value tracking needs. Source is lowered into it file by file,
 * so the parser's much larger syntax trees can be thrown away. The bytecode collector will produce the same form.
 */
public sealed interface Expr {

    int line();

    /** A string, number, boolean or null. */
    record Literal(Object value, int line) implements Expr {
    }

    /** A local variable or parameter, read at a known position. Fields are always {@link Field}. */
    record Local(String name, Position position, int line) implements Expr {
    }

    /**
     * @param target the object, or null for a static field or an implicit {@code this}
     * @param owner  type that declares the field; null if it could not be worked out
     */
    record Field(Expr target, String owner, String name, boolean typed, int line) implements Expr {
    }

    /**
     * @param target the object, or null for a static call or an implicit {@code this}
     * @param owner  type that declares the method; null if it could not be worked out
     * @param typed  false when {@code owner} was guessed from imports
     * @param on     declared type of the object, which can be narrower than {@code owner}; null if not known
     */
    record Call(Expr target, String owner, String name, List<Expr> args, boolean typed, int line, String on) implements Expr {
    }

    record New(String type, List<Expr> args, boolean typed, int line) implements Expr {
    }

    record Concat(Expr left, Expr right, int line) implements Expr {
    }

    /** One of several values: a ternary, a switch expression or a cast in between. */
    record Choice(Expr selector, List<Case> cases, int line) implements Expr {
    }

    /** @param labels constants that select this case; empty for a default or for a ternary branch */
    record Case(List<Expr> labels, Expr value) {
    }

    record ArrayOf(List<Expr> elements, int line) implements Expr {
    }

    /** An element of an array or collection. {@code index} is null when any element is possible, as in a for loop. */
    record Element(Expr collection, Expr index, int line) implements Expr {
    }

    /** Code passed around as a value. {@code results} are the expressions it can return. */
    record Lambda(List<Expr> results, int line) implements Expr {
    }

    /**
     * A parameter of a lambda that was passed to a method: whatever that method calls the lambda with.
     *
     * @param argument  position of the lambda among the method's arguments
     * @param parameter position among the lambda's own parameters
     */
    record Supplied(String owner, String method, int argumentCount, int argument, int parameter, int line) implements Expr {
    }

    record This(String type, int line) implements Expr {
    }

    record Unknown(String reason, int line) implements Expr {
    }

    /** An object literal or dictionary: values under names, in the order they are written. */
    record Dict(List<Member> members, int line) implements Expr {
    }

    /** @param key null when {@code value} is another dictionary whose members are copied in */
    record Member(Expr key, Expr value) {
    }

    /** An argument passed by name, as in {@code sign(data, algorithm="RS256")}. */
    record Named(String name, Expr value, int line) implements Expr {
    }
}
