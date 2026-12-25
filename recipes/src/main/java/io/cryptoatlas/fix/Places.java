package io.cryptoatlas.fix;

import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.Step;
import org.openrewrite.java.tree.J;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds where the name of an algorithm is written, which is often far from the call that uses it. */
final class Places {

    private Places() {
    }

    /** The place where the value itself is written: the last step of the trail, or the call. */
    static Location origin(Finding finding) {
        return finding.trail().isEmpty() ? finding.location() : finding.trail().getLast().location();
    }

    /** Every method on the way from the value to the call, as {@code package.Type#method}. */
    static List<String> methods(Finding finding, Workspace project) {
        Set<Location> all = new LinkedHashSet<>();
        finding.trail().reversed().stream().map(Step::location).forEach(all::add);
        all.add(finding.location());
        Set<String> names = new LinkedHashSet<>();
        for (Location l : all) {
            if (l.path().endsWith(".java") && l.symbol() != null && l.symbol().contains("#")) {
                names.add(qualified(l, project));
            }
        }
        return List.copyOf(names);
    }

    private static String qualified(Location l, Workspace project) {
        try {
            Matcher m = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE).matcher(project.read(l.path()));
            return (m.find() ? m.group(1) + "." : "") + l.symbol();
        } catch (NotAutomatic e) {
            return l.symbol();
        }
    }

    /**
     * Replaces the written value of a finding, in Java or in a settings file.
     *
     * @return the new text of the one file that changes
     */
    static Map<String, String> replaceValue(Finding finding, Workspace project, String replacement) throws NotAutomatic {
        String raw = finding.rawValue();
        Location origin = origin(finding);
        shared(finding, project, origin);
        if (origin.path().endsWith(".java")) {
            JavaSource java = JavaSource.read(project, origin.path());
            Pattern fallback = Pattern.compile("(\\$\\{[^:}]+:)" + Pattern.quote(raw) + "}"); // ${name:value}
            List<J.Literal> literals = near(java, origin.line(), java.find(J.Literal.class, l -> l.getValue() instanceof String s
                    && (s.equals(raw) || fallback.matcher(s).matches())));
            if (literals.isEmpty()) {
                throw new NotAutomatic("The name " + raw + " is put together from pieces in " + origin + ", so there is no single value to replace.");
            }
            return Map.of(origin.path(), java.with(literals, n -> {
                J.Literal old = (J.Literal) n;
                return JavaSource.withText(old, ((String) old.getValue()).replace(raw, replacement));
            }));
        }
        return Map.of(origin.path(), replaceOnLine(project.read(origin.path()), origin, raw, replacement));
    }

    static String replaceOnLine(String text, Location where, String old, String replacement) throws NotAutomatic {
        String line = line(text, where.line());
        Matcher m = Pattern.compile("(?<![\\w.-])" + Pattern.quote(old) + "(?![\\w.-])").matcher(line);
        if (!m.find()) {
            throw new NotAutomatic("The value " + old + " is not written on " + where + ".");
        }
        return withLine(text, where.line(), m.replaceAll(Matcher.quoteReplacement(replacement)));
    }

    /** A line without its line break, counted from 1. */
    static String line(String text, int number) throws NotAutomatic {
        int[] range = range(text, number);
        return text.substring(range[0], range[1]);
    }

    static String withLine(String text, int number, String line) throws NotAutomatic {
        int[] range = range(text, number);
        return text.substring(0, range[0]) + line + text.substring(range[1]);
    }

    private static int[] range(String text, int number) throws NotAutomatic {
        int start = 0;
        for (int i = 1; i < number; i++) {
            start = text.indexOf('\n', start) + 1;
            if (start == 0) {
                throw new NotAutomatic("The file has no line " + number + ".");
            }
        }
        int end = text.indexOf('\n', start);
        end = end < 0 ? text.length() : end;
        return new int[] {start, end > start && text.charAt(end - 1) == '\r' ? end - 1 : end};
    }

    /** Matches on the line itself, or else the only one close by, such as in an annotation above it or further down a long statement. */
    static <T extends J> List<T> near(JavaSource java, int line, List<T> found) {
        List<T> exact = found.stream().filter(n -> java.line(n) == line).toList();
        if (!exact.isEmpty()) {
            return exact;
        }
        List<T> close = found.stream().filter(n -> java.line(n) >= line - 2 && java.line(n) <= line + 4).toList();
        return close.size() == 1 ? close : List.of();
    }

    /** One constant can name the algorithm of several calls. Changing it is only right when all of them are of one kind. */
    private static void shared(Finding finding, Workspace project, Location origin) throws NotAutomatic {
        Set<String> others = new HashSet<>();
        for (Finding f : project.findings()) {
            Location o = origin(f);
            if (o.path().equals(origin.path()) && o.line() == origin.line() && finding.rawValue().equals(f.rawValue()) && !f.api().equals(finding.api())) {
                others.add(f.api().replaceFirst(".*\\.(\\w+\\.\\w+)$", "$1") + " in " + f.location());
            }
        }
        if (!others.isEmpty()) {
            throw new NotAutomatic("The value at " + origin + " is also used by " + String.join(" and ", others) + ", which needs a different change.");
        }
    }

    /** Findings that one edit also changes, because they read the same written value. */
    static List<Finding> sharing(Finding finding, Workspace project) {
        Location origin = origin(finding);
        List<Finding> all = new ArrayList<>();
        for (Finding f : project.findings()) {
            Location o = origin(f);
            if (o.path().equals(origin.path()) && o.line() == origin.line() && java.util.Objects.equals(f.rawValue(), finding.rawValue())) {
                all.add(f);
            }
        }
        return all;
    }

    static Map<String, String> files(String path, String text) {
        Map<String, String> files = new LinkedHashMap<>();
        files.put(path, text);
        return files;
    }
}
