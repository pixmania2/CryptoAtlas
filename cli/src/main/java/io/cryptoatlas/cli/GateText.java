package io.cryptoatlas.cli;

import io.cryptoatlas.collector.git.ChangeCheck;
import io.cryptoatlas.core.drift.Gate;
import io.cryptoatlas.core.drift.Policy.Exemption;
import io.cryptoatlas.core.drift.Use;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Words for the answer of the gate, for the console, GitHub's summary page and the lines of a pull request. */
final class GateText {

    static final String HELP = "Choose an algorithm that the policy allows. If that is not possible yet, add an exception to atlas.yaml:";

    private GateText() {
    }

    static String headline(ChangeCheck check) {
        Gate gate = check.gate();
        String since = " since " + check.from().shortHash() + ".";
        if (!gate.passes()) {
            return "Blocked: this change adds " + count(gate.blocked().size(), "use") + " of cryptography that the policy does not allow" + since;
        }
        int added = gate.comparison().added().size();
        return added == 0 ? "Passed: no new cryptography" + since : "Passed: " + count(added, "new use") + " of cryptography, none against the policy" + since;
    }

    static String unchanged(Gate gate) {
        int moved = gate.comparison().moved().size();
        return count(gate.comparison().same() + moved, "use") + " from before " + (gate.comparison().same() + moved == 1 ? "stays" : "stay") + (moved == 0 ? "" : ", " + moved + " of them in another place") + ".";
    }

    static String verdict(Use u) {
        return switch (u.verdict()) {
            case WEAK -> "weak today";
            case QUANTUM -> "quantum risk";
            case WITHDRAWN -> "withdrawn";
            case UNKNOWN -> "not known";
            case OK -> "no problem";
        };
    }

    static String terms(Exemption e) {
        return e.owner() + ", until " + e.until() + ": " + e.reason();
    }

    static String example(Use u) {
        return """
                exceptions:
                  - id: %s
                    algorithm: %s
                    owner: who answers for it
                    reason: why it is needed, and what will replace it
                    until: %s
                """.formatted(u.id(), quoted(u.algorithm()), LocalDate.now().plusMonths(3));
    }

    private static String quoted(String text) {
        return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    static String markdown(ChangeCheck check) {
        Gate gate = check.gate();
        StringBuilder text = new StringBuilder("## Crypto Atlas\n\n**" + headline(check) + "**\n");
        table(text, "Not allowed", gate.blocked());
        if (!gate.excused().isEmpty()) {
            text.append("\n### Allowed by an exception\n\n");
            gate.excused().forEach(e -> text.append("- ").append(code(e.use().algorithm())).append(" in ").append(code(e.use().place())).append(". ").append(plain(terms(e.by()))).append('\n'));
        }
        table(text, "Look at these: the algorithm is not known", gate.unclear());
        table(text, "New, with no objection", gate.allowed());
        table(text, "Gone", gate.comparison().removed());
        text.append('\n').append(unchanged(gate)).append('\n');
        List<String> remarks = new ArrayList<>();
        check.newExceptions().forEach(e -> remarks.add("**Reviewer: this change adds an exception.** " + plain(e.subject() + ", " + terms(e))));
        gate.overdue().forEach(e -> remarks.add("**Overdue:** the exception for " + plain(e.subject()) + " ended, and the code is still there. " + plain(terms(e))));
        check.notes().forEach(n -> remarks.add(plain(n)));
        if (!remarks.isEmpty()) {
            text.append('\n');
            remarks.forEach(r -> text.append("- ").append(r).append('\n'));
        }
        if (!gate.passes()) {
            text.append('\n').append(HELP).append("\n\n```yaml\n").append(example(gate.blocked().getFirst())).append("```\n");
        }
        return text.toString();
    }

    private static void table(StringBuilder text, String title, List<Use> uses) {
        if (uses.isEmpty()) {
            return;
        }
        text.append("\n### ").append(title).append("\n\n| Algorithm | Why | Where | Finding |\n|---|---|---|---|\n");
        for (Use u : uses) {
            text.append("| ").append(code(u.algorithm())).append(" | ").append(verdict(u)).append(" | ").append(code(u.place())).append(" | ").append(code(u.id())).append(" |\n");
        }
    }

    /** Names come from the code under review, so none of them may become a link, a mention or a table cell. */
    private static String code(String text) {
        return "`" + text.replaceAll("[`|\\p{Cntrl}]", " ") + "`";
    }

    private static String plain(String text) {
        return text.replaceAll("\\p{Cntrl}+", " ").replaceAll("([\\\\`*_{}\\[\\]<>#|@!])", "\\\\$1");
    }

    /** @param prefix folder of the project in its repository, because GitHub wants paths from there */
    static List<String> annotations(ChangeCheck check, String prefix) {
        List<String> all = new ArrayList<>();
        for (Use u : check.gate().blocked()) {
            all.add("::error file=" + property(prefix.isEmpty() ? u.path() : prefix + "/" + u.path()) + ",line=" + Math.max(1, u.line()) + ",title=" + property("New cryptography that the policy does not allow") + "::"
                    + data(u.algorithm() + " (" + verdict(u) + ") through " + u.api() + ". " + HELP + "\n" + example(u)));
        }
        for (Exemption e : check.newExceptions()) {
            all.add("::notice title=This change adds an exception::" + data(e.subject() + ", " + terms(e)));
        }
        for (Exemption e : check.gate().overdue()) {
            all.add("::warning title=An exception ended::" + data(e.subject() + ", " + terms(e)));
        }
        return all;
    }

    private static String data(String text) {
        return text.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A");
    }

    private static String property(String text) {
        return data(text).replace(":", "%3A").replace(",", "%2C");
    }

    static String count(int n, String word) {
        return n + " " + word + (n == 1 ? "" : "s");
    }
}
