package io.cryptoatlas.cli;

import io.cryptoatlas.collector.git.GitProject;
import io.cryptoatlas.collector.git.Replay;
import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.drift.Point;
import io.cryptoatlas.core.drift.Point.Arrival;
import io.cryptoatlas.core.drift.Revision;
import io.cryptoatlas.core.drift.Use;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.Callable;

@Command(name = "history", mixinStandardHelpOptions = true, description = {
        "Scans past releases or commits of a project, and shows what came, what went and which commit brought it.",
        "Your folder and its branches are not touched. Needs Git."})
final class HistoryCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Parameters(index = "0", paramLabel = "FOLDER", description = "Project folder, in a Git repository.")
    private Path folder;

    @Option(names = "--steps", paramLabel = "KIND", defaultValue = "AUTO", description = "releases, commits or auto. Auto takes releases when there are at least two tags.")
    private Replay.Steps steps;

    @Option(names = "--most", paramLabel = "N", defaultValue = "12", description = "How many moments to look at, evenly spread. Default: ${DEFAULT-VALUE}")
    private int most;

    @Option(names = "--all", description = "Also list algorithms with no known problem.")
    private boolean all;

    @Option(names = "--maven-repo", paramLabel = "FOLDER", defaultValue = "${sys:user.home}/.m2/repository",
            description = "Local Maven repository to look for declared libraries in. Default: ${DEFAULT-VALUE}")
    private Path mavenRepository;

    @Override
    public Integer call() throws Exception {
        if (!Files.isDirectory(folder)) {
            throw new ParameterException(spec.commandLine(), "Not a folder: " + folder);
        }
        GitProject project = GitProject.open(folder);
        Replay replay = new Replay(project, mavenRepository, null);
        List<Revision> revisions = replay.choose(steps, most);
        System.out.printf("%-12s %-20s %6s %8s %10s %8s %6s%n", "Date", "Commit", "Weak", "Quantum", "Withdrawn", "Unknown", "Fine");
        replay.run(revisions, (point, number, total) -> {
            print(point, number == 1);
            return true;
        });
        if (project.isShallow()) {
            System.out.println("Note: this copy has only the newest commits. \"git fetch --unshallow\" fetches the others.");
        }
        return 0;
    }

    private void print(Point p, boolean first) {
        System.out.printf("%-12s %-20s %6d %8d %10d %8d %6d%n", day(p.revision()), p.revision().name(), count(p, Verdict.WEAK), count(p, Verdict.QUANTUM),
                count(p, Verdict.WITHDRAWN), count(p, Verdict.UNKNOWN), count(p, Verdict.OK));
        for (Arrival a : p.added()) {
            if (all || a.use().verdict() != Verdict.OK) {
                String by = a.by() == null ? "" : "  by " + a.by().shortHash() + " " + day(a.by()) + " " + a.by().subject();
                System.out.println("    " + (first ? "=" : "+") + " " + a.use().algorithm() + "  " + a.use().place() + by);
            }
        }
        for (Use u : p.removed()) {
            if (all || u.verdict() != Verdict.OK) {
                System.out.println("    - " + u.algorithm() + "  " + u.place());
            }
        }
    }

    private static LocalDate day(Revision r) {
        return LocalDate.ofInstant(r.at(), ZoneId.systemDefault());
    }

    private static long count(Point p, Verdict verdict) {
        return p.uses().stream().filter(u -> u.verdict() == verdict).count();
    }
}
