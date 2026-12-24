package io.cryptoatlas.cli;

import io.cryptoatlas.core.model.Evidence;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Step;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Parameters;

import java.util.List;
import java.util.concurrent.Callable;

@Command(name = "explain", mixinStandardHelpOptions = true,
        description = "Shows how a finding was worked out, step by step.")
final class ExplainCommand implements Callable<Integer> {

    @Mixin
    private ScanOptions target;

    @Parameters(index = "1", paramLabel = "ID", description = "Finding id, such as CA-1a2b3c4d5e6f.")
    private String id;

    @Override
    public Integer call() throws Exception {
        List<Finding> matches = target.run().findings().stream().filter(f -> f.id().equalsIgnoreCase(id)).toList();
        if (matches.isEmpty()) {
            System.err.println("No finding with id " + id + ". Ids are listed by \"atlas scan\".");
            return 1;
        }
        for (Finding f : matches) {
            System.out.println(f.algorithm().displayName() + "  " + f.id());
            System.out.println("  used by     " + f.api());
            System.out.println("  at          " + f.location() + " in " + f.location().symbol());
            System.out.println("  quantum     " + f.algorithm().quantum() + ", today " + f.algorithm().classical());
            System.out.println("  certainty   " + f.resolution() + (f.typeConfidence() ? "" : ", type taken from imports"));
            if (f.rawValue() != null) {
                System.out.println("  written as  \"" + f.rawValue() + "\"");
            }
            if (f.reachable() != null) {
                System.out.println("  reachable   " + (f.reachable() ? "yes, from the application's entry points" : "no path found from the application's entry points"));
            }
            if (f.seenRunning() != null) {
                System.out.println("  running     " + (f.seenRunning() ? "seen in a recording" : "not seen in any recording, which does not prove it is unused"));
            }
            System.out.println("  evidence");
            for (Evidence e : f.proof()) {
                System.out.printf("    %-10s %s  (%s)%n", e.level().name().toLowerCase(), e.detail(), e.location());
            }
            for (Step step : f.trail()) {
                System.out.println("  <- " + step.description() + "  " + step.location());
            }
        }
        return 0;
    }
}
