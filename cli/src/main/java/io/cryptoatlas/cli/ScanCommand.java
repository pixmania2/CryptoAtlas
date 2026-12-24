package io.cryptoatlas.cli;

import io.cryptoatlas.core.algorithm.ClassicalStatus;
import io.cryptoatlas.core.algorithm.QuantumStatus;
import io.cryptoatlas.core.export.CbomWriter;
import io.cryptoatlas.core.export.ReportWriter;
import io.cryptoatlas.core.export.SarifWriter;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Conflict;
import io.cryptoatlas.core.model.Coverage;
import io.cryptoatlas.core.model.EvidenceLevel;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.LibraryUse;
import io.cryptoatlas.core.model.Resolution;
import io.cryptoatlas.core.model.ScanResult;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static picocli.CommandLine.Help.Ansi.AUTO;

@Command(name = "scan", mixinStandardHelpOptions = true,
        description = "Scans a folder and writes a CycloneDX CBOM, a SARIF report and a full JSON report.")
final class ScanCommand implements Callable<Integer> {

    @Mixin
    private ScanOptions target;

    @Option(names = {"-o", "--out"}, paramLabel = "FOLDER", defaultValue = "atlas-out",
            description = "Where to write the reports. Default: ${DEFAULT-VALUE}")
    private Path out;

    @Option(names = "--include-tests", description = "Also report cryptography that only test code uses.")
    private boolean includeTests;

    @Option(names = "--all", description = "List every finding, not only the ones that need attention.")
    private boolean all;

    @Override
    public Integer call() throws Exception {
        ScanResult scanned = target.run();
        ScanResult result = includeTests ? scanned : scanned.withFindings(scanned.findings().stream()
                .filter(f -> f.context() == CodeContext.PRODUCTION).toList());
        Files.createDirectories(out);
        Files.writeString(out.resolve("cbom.json"), CbomWriter.write(result));
        Files.writeString(out.resolve("findings.sarif"), SarifWriter.write(result));
        Files.writeString(out.resolve("report.json"), ReportWriter.write(result));

        PrintWriter console = new PrintWriter(System.out, true);
        print(console, result, scanned.findings().size() - result.findings().size());
        return 0;
    }

    private void print(PrintWriter console, ScanResult result, int hiddenTests) {
        Predicate<Finding> weak = f -> f.algorithm().classical() == ClassicalStatus.BROKEN;
        Predicate<Finding> quantum = weak.negate().and(f -> f.algorithm().quantum() == QuantumStatus.VULNERABLE);
        Predicate<Finding> old = weak.negate().and(quantum.negate()).and(f -> f.algorithm().classical() == ClassicalStatus.DEPRECATED);
        Predicate<Finding> unknown = f -> f.algorithm().quantum() == QuantumStatus.UNKNOWN;
        Predicate<Finding> rest = weak.or(quantum).or(old).or(unknown).negate();

        section(console, result, "@|bold,red Weak today|@", weak);
        section(console, result, "@|bold,yellow Breakable by a quantum computer|@", quantum);
        section(console, result, "@|bold,yellow Withdrawn by current standards|@", old);
        section(console, result, "@|bold,magenta Algorithm not known|@", unknown);
        if (all) {
            section(console, result, "@|bold,green No known problem|@", rest);
        }

        conflicts(console, result);
        long classes = result.coverage().classesScanned();
        console.println(AUTO.string("@|bold " + result.findings().size() + " uses of cryptography|@ in "
                + result.coverage().filesScanned() + " Java files" + (classes == 0 ? "" : " and " + classes + " compiled classes") + ", " + String.format("%.1f", result.durationMillis() / 1000.0) + " s"));
        console.println("  weak today " + count(result, weak) + ", quantum-breakable " + count(result, quantum)
                + ", withdrawn " + count(result, old) + ", not known " + count(result, unknown)
                + ", no known problem " + count(result, rest));
        console.println("  evidence: " + Arrays.stream(EvidenceLevel.values())
                .map(l -> l.name().toLowerCase() + " " + count(result, f -> f.evidence() == l)).collect(Collectors.joining(", ")));
        long asked = count(result, f -> f.seenRunning() != null);
        if (asked > 0) {
            console.println("  seen running " + count(result, f -> Boolean.TRUE.equals(f.seenRunning())) + ", not seen "
                    + count(result, f -> Boolean.FALSE.equals(f.seenRunning())));
        }
        if (hiddenTests > 0) {
            console.println("  " + hiddenTests + " more in test code only (--include-tests shows them)");
        }
        blindSpots(console, result.coverage());
        console.println("Reports written to " + out.toAbsolutePath().normalize());
        console.println("Run \"atlas explain FOLDER ID\" to see how a finding was worked out.");
    }

    private static void section(PrintWriter console, ScanResult result, String title, Predicate<Finding> filter) {
        List<Finding> findings = result.findings().stream().filter(filter).toList();
        if (findings.isEmpty()) {
            return;
        }
        console.println(AUTO.string(title + " (" + findings.size() + ")"));
        for (Finding f : findings) {
            String partial = f.resolution() == Resolution.PARTIAL ? " (others possible)" : "";
            console.printf("  %-34s %s  %s%n", f.algorithm().displayName() + partial, f.id(), f.location());
        }
        console.println();
    }

    private static void conflicts(PrintWriter console, ScanResult result) {
        if (result.conflicts().isEmpty()) {
            return;
        }
        console.println(AUTO.string("@|bold,red Evidence that disagrees|@ (" + result.conflicts().size() + ")"));
        for (Conflict c : result.conflicts()) {
            console.println("  " + c.title());
            console.println("    " + c.detail());
            c.sides().forEach(e -> console.println("    " + e.level().name().toLowerCase() + ": " + e.detail() + "  " + e.location()));
        }
        console.println();
    }

    private static long count(ScanResult result, Predicate<Finding> filter) {
        return result.findings().stream().filter(filter).count();
    }

    private static void blindSpots(PrintWriter console, Coverage coverage) {
        if (!coverage.failedFiles().isEmpty()) {
            console.println("  could not read " + coverage.failedFiles().size() + " files, first: " + coverage.failedFiles().getFirst());
        }
        if (!coverage.reducedConfidence().isEmpty()) {
            console.println("  " + coverage.reducedConfidence().size() + (coverage.reducedConfidence().size() == 1 ? " file uses" : " files use") + " libraries that were not available, so imports were used instead of types");
        }
        List<LibraryUse> libraries = coverage.libraries();
        if (!libraries.isEmpty()) {
            console.println("  libraries with cryptography: " + libraries.stream().sorted(Comparator.comparing(LibraryUse::reached).reversed())
                    .limit(6).map(l -> l.library() + " (" + l.reached() + " of " + l.calls() + " calls reachable)").collect(Collectors.joining(", "))
                    + (libraries.size() > 6 ? " and " + (libraries.size() - 6) + " more" : ""));
        }
        coverage.notes().forEach(n -> console.println("  note: " + n));
        if (!coverage.notScanned().isEmpty()) {
            console.println("  not read by this version: " + coverage.notScanned().entrySet().stream()
                    .map(e -> e.getValue() + " ." + e.getKey()).collect(Collectors.joining(", ")));
        }
    }
}
