package io.cryptoatlas.cli;

import io.cryptoatlas.collector.git.ChangeCheck;
import io.cryptoatlas.collector.git.GitProject;
import io.cryptoatlas.core.drift.Gate;
import io.cryptoatlas.core.drift.Policy.Exemption;
import io.cryptoatlas.core.drift.Use;
import io.cryptoatlas.core.export.SarifWriter;
import io.cryptoatlas.core.model.CodeContext;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

@Command(name = "gate", exitCodeOnExecutionException = 2, mixinStandardHelpOptions = true, description = {
        "Checks a change: fails when it adds cryptography that your policy does not allow. What was there before never fails it.",
        "Ends with 0 when the change may go in, 1 when it may not, and 2 when it could not be checked. Needs Git."})
final class GateCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Parameters(index = "0", paramLabel = "FOLDER", description = "Project folder, in a Git repository.")
    private Path folder;

    @Option(names = "--base", required = true, paramLabel = "COMMIT", description = "Branch or commit that the change is meant for, such as origin/main.")
    private String base;

    @Option(names = "--head", paramLabel = "COMMIT", defaultValue = "HEAD", description = "The change. Default: the current commit.")
    private String head;

    @Option(names = "--working", description = "Check the files as they are now, before you commit them.")
    private boolean working;

    @Option(names = "--sarif", paramLabel = "FILE", description = "Also write every finding for GitHub code scanning.")
    private Path sarif;

    @Option(names = "--summary", paramLabel = "FILE", description = "Also write the answer as Markdown.")
    private Path summary;

    @Option(names = "--maven-repo", paramLabel = "FOLDER", defaultValue = "${sys:user.home}/.m2/repository",
            description = "Local Maven repository to look for declared libraries in. Default: ${DEFAULT-VALUE}")
    private Path mavenRepository;

    @Override
    public Integer call() throws Exception {
        if (!Files.isDirectory(folder)) {
            throw new ParameterException(spec.commandLine(), "Not a folder: " + folder);
        }
        ChangeCheck check;
        try {
            check = ChangeCheck.run(folder, base, working ? null : head, mavenRepository, LocalDate.now());
        } catch (IOException e) {
            System.err.println("The change could not be checked. " + e.getMessage());
            return 2;
        }
        print(check);
        String prefix = GitProject.open(folder).prefix();
        if (sarif != null) {
            write(sarif, SarifWriter.write(check.result().withFindings(check.result().findings().stream()
                    .filter(f -> f.context() == CodeContext.PRODUCTION).toList()), prefix));
        }
        String markdown = GateText.markdown(check);
        if (summary != null) {
            write(summary, markdown);
        }
        Map<String, String> environment = System.getenv();
        if ("true".equals(environment.get("GITHUB_ACTIONS"))) {
            GateText.annotations(check, prefix).forEach(System.out::println);
            if (environment.get("GITHUB_STEP_SUMMARY") != null) {
                Files.writeString(Path.of(environment.get("GITHUB_STEP_SUMMARY")), markdown, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        }
        return check.gate().passes() ? 0 : 1;
    }

    private static void write(Path file, String text) throws IOException {
        if (file.toAbsolutePath().getParent() != null) {
            Files.createDirectories(file.toAbsolutePath().getParent());
        }
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private static void print(ChangeCheck check) {
        Gate gate = check.gate();
        System.out.println(GateText.headline(check));
        list("Not allowed", gate.blocked());
        if (!gate.excused().isEmpty()) {
            System.out.println("Allowed by an exception (" + gate.excused().size() + ")");
            gate.excused().forEach(e -> System.out.println(line(e.use()) + "\n    " + GateText.terms(e.by())));
        }
        list("Look at these: the algorithm is not known", gate.unclear());
        list("New, with no objection", gate.allowed());
        list("Gone", gate.comparison().removed());
        System.out.println(GateText.unchanged(gate));
        for (Exemption e : check.newExceptions()) {
            System.out.println("Reviewer: this change adds an exception. " + e.subject() + ", " + GateText.terms(e));
        }
        for (Exemption e : gate.overdue()) {
            System.out.println("Overdue: the exception for " + e.subject() + " ended, and the code is still there. " + GateText.terms(e));
        }
        check.notes().forEach(n -> System.out.println("Note: " + n));
        if (!gate.passes()) {
            System.out.println();
            System.out.println(GateText.HELP);
            System.out.print(GateText.example(gate.blocked().getFirst()).indent(2));
        }
    }

    private static void list(String title, List<Use> uses) {
        if (!uses.isEmpty()) {
            System.out.println(title + " (" + uses.size() + ")");
            uses.forEach(u -> System.out.println(line(u)));
        }
    }

    private static String line(Use u) {
        return String.format("  %-28s %-13s %s  %s", u.algorithm(), GateText.verdict(u), u.id(), u.place());
    }
}
