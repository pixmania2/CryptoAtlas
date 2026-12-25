package io.cryptoatlas.fix;

import io.cryptoatlas.fix.FixReport.Check;
import io.cryptoatlas.fix.FixReport.Result;
import io.cryptoatlas.fix.FixReport.Stage;

/** Writes a fix report for people, as Markdown and as the message of a commit. */
public final class Evidence {

    private Evidence() {
    }

    public static String markdown(FixReport r) {
        StringBuilder t = new StringBuilder("# ").append(r.title()).append("\n\n");
        t.append(r.algorithm()).append(" in `").append(r.place()).append("` (finding ").append(r.findingId()).append(")\n\n");
        t.append("**").append(headline(r)).append("**\n\n");
        if (r.plan() != null) {
            t.append(r.plan().why()).append("\n\n");
            int n = 0;
            for (String step : r.plan().steps()) {
                t.append(++n).append(". ").append(step).append('\n');
            }
            return t.toString();
        }
        t.append(r.summary()).append("\n");
        for (Stage s : r.stages()) {
            t.append("\n## ").append(s.name()).append(": ").append(words(s.outcome())).append("\n\n").append(s.summary()).append("\n");
            if (!s.checks().isEmpty()) {
                t.append('\n');
            }
            for (Check c : s.checks()) {
                t.append("- ").append(words(c.outcome())).append(": ").append(c.name()).append(". ").append(c.detail()).append('\n');
            }
        }
        list(t, "Read before you merge", r.caveats());
        list(t, "Findings that this solves", r.solved());
        if (!r.diff().isEmpty()) {
            String fence = r.diff().contains("```") ? "~~~~" : "```";
            t.append("\n## Change\n\n").append(fence).append("diff\n").append(r.diff()).append(r.diff().endsWith("\n") ? "" : "\n").append(fence).append("\n");
        }
        t.append("\n---\nCrypto Atlas ").append(r.toolVersion()).append(", ").append(Math.round(r.seconds())).append(" s");
        if (r.commit() != null) {
            t.append(", tested on commit ").append(r.commit());
        }
        if (!r.images().isEmpty()) {
            t.append(", in containers of ").append(String.join(", ", r.images()));
        }
        return t.append('\n').toString();
    }

    public static String commitMessage(FixReport r) {
        StringBuilder t = new StringBuilder(r.title()).append("\n\n").append(r.summary()).append("\n\nTested by Crypto Atlas ").append(r.toolVersion()).append(":\n");
        for (Stage s : r.stages()) {
            t.append("- ").append(s.name()).append(": ").append(s.summary()).append('\n');
        }
        if (!r.caveats().isEmpty()) {
            t.append("\nRead before you merge:\n");
            r.caveats().forEach(c -> t.append("- ").append(c).append('\n'));
        }
        return t.toString();
    }

    public static String headline(FixReport r) {
        return switch (r.result()) {
            case PASSED -> "All six steps passed";
            case FAILED -> "Do not use this change: " + firstNot(r, FixReport.Outcome.FAILED);
            case INCOMPLETE -> "Not proven: " + firstNot(r, FixReport.Outcome.NOT_SHOWN);
            case PLAN -> "Written plan, because there is no safe automatic change here";
        };
    }

    private static String firstNot(FixReport r, FixReport.Outcome outcome) {
        return r.stages().stream().filter(s -> s.outcome() == outcome).map(s -> "\"" + s.name() + "\" " + (r.result() == Result.FAILED ? "failed" : "could not be shown")).findFirst().orElse("a step is missing");
    }

    static String words(FixReport.Outcome o) {
        return switch (o) {
            case PASSED -> "passed";
            case FAILED -> "failed";
            case NOT_SHOWN -> "not shown";
            case NOT_RUN -> "not run";
        };
    }

    private static void list(StringBuilder t, String title, java.util.List<String> lines) {
        if (!lines.isEmpty()) {
            t.append("\n## ").append(title).append("\n\n");
            lines.forEach(l -> t.append("- ").append(l).append('\n'));
        }
    }
}
