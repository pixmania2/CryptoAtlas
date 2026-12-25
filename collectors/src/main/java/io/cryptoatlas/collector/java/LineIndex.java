package io.cryptoatlas.collector.java;

import org.openrewrite.PrintOutputCapture;
import org.openrewrite.Tree;
import org.openrewrite.java.JavaPrinter;
import org.openrewrite.java.tree.Comment;
import org.openrewrite.java.tree.J;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Finds the line of every syntax tree node. OpenRewrite trees do not store positions, but they print back to
 * the original text, so counting line breaks while printing gives them. A few comments come back with different
 * spacing, but never with different line breaks.
 */
public final class LineIndex extends JavaPrinter<Integer> {

    private final Map<UUID, Integer> lines = new HashMap<>();
    private final Counter counter = new Counter();

    public static Map<UUID, Integer> of(J.CompilationUnit cu) {
        LineIndex index = new LineIndex();
        index.visit(cu, index.counter);
        return index.lines;
    }

    @Override
    public J visit(Tree tree, PrintOutputCapture<Integer> p) {
        if (tree instanceof J j) {
            int before = breaks(j.getPrefix().getWhitespace());
            for (Comment comment : j.getPrefix().getComments()) {
                before += breaks(comment.printComment(getCursor())) + breaks(comment.getSuffix());
            }
            lines.put(j.getId(), 1 + counter.breaks + before);
        }
        return super.visit(tree, p);
    }

    private static int breaks(String text) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                count++;
            }
        }
        return count;
    }

    private static final class Counter extends PrintOutputCapture<Integer> {
        private int breaks;

        Counter() {
            super(0);
        }

        @Override
        public PrintOutputCapture<Integer> append(String text) {
            breaks += text == null ? 0 : LineIndex.breaks(text);
            return this;
        }

        @Override
        public PrintOutputCapture<Integer> append(char c) {
            breaks += c == '\n' ? 1 : 0;
            return this;
        }
    }
}
