package io.cryptoatlas.cli;

import io.cryptoatlas.collector.ProjectScan;
import io.cryptoatlas.collector.git.Git;
import io.cryptoatlas.core.Product;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.fix.Evidence;
import io.cryptoatlas.fix.FixLab;
import io.cryptoatlas.fix.FixLab.Offer;
import io.cryptoatlas.fix.FixOptions;
import io.cryptoatlas.fix.FixReport;
import io.cryptoatlas.fix.FixReport.Outcome;
import io.cryptoatlas.fix.FixReport.Result;
import io.cryptoatlas.fix.Repository;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

@Command(name = "fix", mixinStandardHelpOptions = true, description = {
        "Tests a fix for a finding in a container and shows the result of each step. Your folder is not changed.",
        "Without an ID it lists what can be fixed. Needs Git and Docker."})
final class FixCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Parameters(index = "0", paramLabel = "FOLDER", description = "Project folder.")
    private Path folder;

    @Parameters(index = "1..*", paramLabel = "ID", description = "Findings to fix, such as CA-2f83d79b2fef.")
    private List<String> ids = List.of();

    @Option(names = "--each-recipe", description = "Try the first finding of every recipe that fits.")
    private boolean eachRecipe;

    @Option(names = "--preview", description = "Only show the change. Builds and tests nothing, and needs no Docker.")
    private boolean preview;

    @Option(names = "--branch", description = "Add a branch with the change to your repository when all six steps pass. Nothing is checked out or pushed.")
    private boolean branch;

    @Option(names = {"-o", "--out"}, paramLabel = "FOLDER", defaultValue = "atlas-out",
            description = "Where to write the evidence reports. Default: ${DEFAULT-VALUE}")
    private Path out;

    @Option(names = "--home", paramLabel = "FOLDER", defaultValue = "${sys:user.home}/.crypto-atlas/fix-cli",
            description = "Where temporary copies are made. Default: ${DEFAULT-VALUE}")
    private Path home;

    @Override
    public Integer call() throws Exception {
        if (!Files.isDirectory(folder)) {
            throw new ParameterException(spec.commandLine(), "Not a folder: " + folder);
        }
        FixOptions options = FixOptions.fromEnvironment(home);
        if (ids.isEmpty()) {
            Map<String, List<Finding>> byRecipe = list(options);
            if (!eachRecipe) {
                return 0;
            }
            ids = byRecipe.values().stream().map(l -> l.getFirst().id()).toList();
        }
        Files.createDirectories(out);
        List<FixReport> reports = new ArrayList<>();
        for (String id : ids) {
            FixLab lab = new FixLab(options, System.err::println);
            Thread onCtrlC = new Thread(lab::stop);
            Runtime.getRuntime().addShutdownHook(onCtrlC);
            FixReport report = preview ? lab.preview(folder, id) : lab.run(folder, id);
            Runtime.getRuntime().removeShutdownHook(onCtrlC);
            reports.add(report);
            print(report);
            Path file = out.resolve("fix-" + id + ".md");
            Files.writeString(file, Evidence.markdown(report));
            System.out.println("  Evidence: " + file.toAbsolutePath().normalize());
            if (report.result() == Result.PASSED) {
                Files.writeString(out.resolve("fix-" + id + ".diff"), report.diff());
                if (branch) {
                    System.out.println("  Branch: " + createBranch(options, report));
                }
            }
        }
        if (reports.size() > 1) {
            System.out.println();
            for (FixReport r : reports) {
                System.out.printf("%-10s %-22s %s, %s%n", r.result().name().toLowerCase(), r.recipe() == null ? "written plan" : r.recipe(), r.algorithm(), r.place());
            }
        }
        return reports.stream().allMatch(r -> r.result() == Result.PASSED || r.result() == Result.PLAN) ? 0 : 1;
    }

    private Map<String, List<Finding>> list(FixOptions options) throws IOException {
        ProjectScan.Options source = new ProjectScan.Options(List.of(), options.mavenRepository(), false, List.of(), false);
        Map<String, List<Finding>> byRecipe = new LinkedHashMap<>();
        int plans = 0;
        for (Finding f : new ProjectScan(source, System.err::println).run(folder, Product.VERSION).findings()) {
            Offer offer = FixLab.offer(f).orElse(null);
            if (offer != null && offer.recipe() != null) {
                byRecipe.computeIfAbsent(offer.recipe(), r -> new ArrayList<>()).add(f);
            } else if (offer != null) {
                plans++;
            }
        }
        byRecipe.forEach((recipe, all) -> {
            System.out.println(recipe);
            all.forEach(f -> System.out.printf("  %-16s %-24s %s%n", f.id(), f.algorithm().displayName(), f.location()));
        });
        System.out.printf("%d findings may have an automatic fix. %d more have a written plan; give their ID to read it.%n",
                byRecipe.values().stream().mapToInt(List::size).sum(), plans);
        return byRecipe;
    }

    private void print(FixReport r) {
        System.out.printf("%n%s: %s in %s%n  %s%n", r.title(), r.algorithm(), r.place(), Evidence.headline(r));
        if (r.plan() != null) {
            System.out.println("  " + r.plan().why());
            r.plan().steps().forEach(s -> System.out.println("  - " + s));
            return;
        }
        for (FixReport.Stage s : r.stages()) {
            System.out.printf("  %-9s %s: %s%n", mark(s.outcome()), s.name(), s.summary());
            s.checks().stream().filter(c -> c.outcome() != Outcome.PASSED).forEach(c -> System.out.printf("            %s %s: %s%n", mark(c.outcome()), c.name(), c.detail()));
        }
        if (preview) {
            System.out.println(r.diff().indent(2));
        }
        r.caveats().forEach(c -> System.out.println("  Note: " + c));
    }

    private static String mark(Outcome o) {
        return o.name().toLowerCase().replace('_', ' ');
    }

    private String createBranch(FixOptions options, FixReport report) throws IOException, InterruptedException {
        Path parent = Files.createTempDirectory(Files.createDirectories(options.home().resolve("copies")), "branch");
        try {
            return Repository.createBranch(folder, report, parent.resolve("copy"));
        } finally {
            Git.delete(parent);
        }
    }
}
