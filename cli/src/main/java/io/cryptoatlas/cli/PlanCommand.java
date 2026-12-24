package io.cryptoatlas.cli;

import io.cryptoatlas.core.plan.Plan;
import io.cryptoatlas.core.plan.Plan.Step;
import io.cryptoatlas.core.plan.Planner;
import io.cryptoatlas.core.plan.Scenario;
import io.cryptoatlas.core.risk.Assumptions;
import io.cryptoatlas.core.risk.Subject;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

@Command(name = "plan", mixinStandardHelpOptions = true,
        description = "Shows what to change first, in waves of work. The web app shows the same plan and lets you change it.")
final class PlanCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Mixin
    private ScanOptions target;

    @Option(names = "--q-day", paramLabel = "YEAR", defaultValue = "2038",
            description = "Year by which a quantum computer that breaks RSA is as likely as not. Default: ${DEFAULT-VALUE}")
    private double qDay;

    @Option(names = "--days-per-month", paramLabel = "DAYS", defaultValue = "20",
            description = "Working days the team can give to it each month. Default: ${DEFAULT-VALUE}")
    private double daysPerMonth;

    @Option(names = "--months-per-wave", paramLabel = "MONTHS", defaultValue = "3", description = "Length of a wave. Default: ${DEFAULT-VALUE}")
    private int monthsPerWave;

    @Override
    public Integer call() throws IOException {
        Scenario scenario;
        try {
            Assumptions start = Assumptions.START;
            scenario = new Scenario(new Assumptions(qDay, start.migrationYears(), start.exposureWeight(), start.withdrawn()),
                    daysPerMonth, monthsPerWave, null, null, null);
        } catch (IllegalArgumentException e) {
            throw new ParameterException(spec.commandLine(), e.getMessage());
        }
        List<Subject> subjects = Subject.of("project", target.run(), Map.of());
        Plan plan = Planner.plan(subjects, scenario, LocalDate.now());
        int wave = 0;
        for (Step s : plan.steps()) {
            if (s.wave() != wave) {
                wave = s.wave();
                System.out.printf("%nWave %d, from month %d%n", wave, (wave - 1) * monthsPerWave + 1);
            }
            List<String> parts = s.parts().stream().map(p -> p.substring(p.indexOf('/') + 1)).toList();
            System.out.printf("  %5.1f days  %s%s%n              %s%n", s.days(), s.title(), parts.isEmpty() ? "" : " in " + String.join(", ", parts), s.reason());
        }
        if (plan.steps().isEmpty()) {
            System.out.println("Nothing to change.");
        } else {
            System.out.printf("%n%d steps, %.0f days of work, done in %.1f years. The days are starting guesses.%n",
                    plan.steps().size(), plan.days(), plan.years());
        }
        if (plan.unknown() > 0) {
            System.out.printf("%d uses are not in the plan, because their algorithm could not be read.%n", plan.unknown());
        }
        return 0;
    }
}
