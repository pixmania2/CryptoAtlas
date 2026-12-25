package io.cryptoatlas.fix;

import io.cryptoatlas.collector.java.LineIndex;
import org.openrewrite.ExecutionContext;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.SourceFile;
import org.openrewrite.Tree;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/** One Java file as a syntax tree that prints back exactly, so that a change touches nothing but itself. */
final class JavaSource {

    final String path;
    private final J.CompilationUnit cu;
    private final Map<UUID, Integer> lines;

    private JavaSource(String path, J.CompilationUnit cu) {
        this.path = path;
        this.cu = cu;
        this.lines = LineIndex.of(cu);
    }

    static JavaSource read(Workspace project, String path) throws NotAutomatic {
        String text = project.read(path);
        ExecutionContext context = new InMemoryExecutionContext(error -> { });
        SourceFile source = JavaParser.fromJavaVersion().logCompilationWarningsAndErrors(false).build()
                .parse(context, text).findFirst().orElse(null);
        // The parser reports a file that it cannot print back exactly as unreadable.
        if (!(source instanceof J.CompilationUnit unit) || !unit.printAll().equals(text)) {
            throw new NotAutomatic(path + " cannot be changed without also changing its formatting.");
        }
        return new JavaSource(path, unit);
    }

    J.CompilationUnit tree() {
        return cu;
    }

    int line(J node) {
        return lines.getOrDefault(node.getId(), 0);
    }

    String packageName() {
        return cu.getPackageDeclaration() == null ? "" : cu.getPackageDeclaration().getPackageName();
    }

    <T extends J> List<T> find(Class<T> type, Predicate<T> wanted) {
        return find(cu, type, wanted);
    }

    static <T extends J> List<T> find(J start, Class<T> type, Predicate<T> wanted) {
        List<T> found = new ArrayList<>();
        new JavaVisitor<Integer>() {
            @Override
            public J preVisit(J tree, Integer p) {
                if (type.isInstance(tree) && wanted.test(type.cast(tree))) {
                    found.add(type.cast(tree));
                }
                return tree;
            }
        }.visit(start, 0);
        return found;
    }

    /** The text of the file with some nodes replaced. */
    String with(List<? extends J> nodes, UnaryOperator<J> replacement) {
        Set<UUID> ids = new HashSet<>();
        nodes.forEach(n -> ids.add(n.getId()));
        return ((J.CompilationUnit) new JavaVisitor<Integer>() {
            @Override
            public J postVisit(J tree, Integer p) {
                return ids.contains(tree.getId()) ? replacement.apply(tree) : tree;
            }
        }.visitNonNull(cu, 0)).printAll();
    }

    static J.Literal text(String value) {
        return new J.Literal(Tree.randomId(), org.openrewrite.java.tree.Space.EMPTY, org.openrewrite.marker.Markers.EMPTY, value,
                "\"" + value + "\"", null, JavaType.Primitive.String);
    }

    static J.Literal withText(J.Literal old, String value) {
        return old.withValue(value).withValueSource("\"" + value + "\"");
    }

    static boolean isText(J node, String value) {
        return node instanceof J.Literal literal && value.equals(literal.getValue());
    }
}
