package io.cryptoatlas.collector.script;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * One piece of a parsed file, copied out of the parser's own memory. Comments are left out, and so are plain marks such
 * as brackets.
 *
 * @param source the whole file, which every piece shares
 * @param field what this piece is to its parent, such as {@code left}; null when the grammar gives no name
 */
record Node(String type, String field, byte[] source, int start, int end, int line, List<Node> children) {

    String text() {
        return new String(source, start, end - start, StandardCharsets.UTF_8);
    }

    Node child(String name) {
        for (Node c : children) {
            if (name.equals(c.field)) {
                return c;
            }
        }
        return null;
    }

    List<Node> all(String name) {
        return children.stream().filter(c -> name.equals(c.field)).toList();
    }

    List<Node> ofType(String... types) {
        List<Node> found = new ArrayList<>();
        for (Node c : children) {
            for (String t : types) {
                if (c.type.equals(t)) {
                    found.add(c);
                }
            }
        }
        return found;
    }

    Node first(String... types) {
        List<Node> found = ofType(types);
        return found.isEmpty() ? null : found.getFirst();
    }

    boolean is(String... types) {
        for (String t : types) {
            if (type.equals(t)) {
                return true;
            }
        }
        return false;
    }

    void forEach(Consumer<Node> action) {
        children.forEach(action);
    }
}
