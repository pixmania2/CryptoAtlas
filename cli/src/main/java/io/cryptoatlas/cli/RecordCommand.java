package io.cryptoatlas.cli;

import io.cryptoatlas.collector.runtime.JvmRecorder;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;

@Command(name = "record", mixinStandardHelpOptions = true,
        description = "Records which algorithms a running Java program uses. Without an ID it lists the programs you can record.")
final class RecordCommand implements Callable<Integer> {

    @Parameters(index = "0", arity = "0..1", paramLabel = "ID", description = "Process id of the program.")
    private String id;

    @Option(names = "--seconds", defaultValue = "60", description = "How long to record. Default: ${DEFAULT-VALUE}")
    private int seconds;

    @Option(names = {"-o", "--out"}, paramLabel = "FILE", defaultValue = "atlas.jfr", description = "Where to write the recording. Default: ${DEFAULT-VALUE}")
    private Path out;

    @Override
    public Integer call() throws InterruptedException {
        if (id == null) {
            List<JvmRecorder.Program> programs = JvmRecorder.programs();
            programs.forEach(p -> System.out.printf("%8s  %s%n", p.id(), p.name()));
            System.out.println(programs.isEmpty() ? "No Java programs of yours are running." : "Run \"atlas record ID\" to record one of them.");
            return 0;
        }
        System.err.println("Recording process " + id + " for " + seconds + " seconds. Use the program now, because only code that runs is seen.");
        try {
            List<String> missing = JvmRecorder.record(id, Duration.ofSeconds(seconds), out);
            if (missing.contains("jdk.SecurityProviderService")) {
                System.err.println("This program's Java version does not record algorithm requests, so only TLS connections and certificates were captured.");
            }
        } catch (IOException e) {
            System.err.println("Could not record process " + id + ": " + e.getMessage());
            return 1;
        }
        System.out.println("Recording written to " + out.toAbsolutePath().normalize());
        System.out.println("Pass it to a scan with --recording " + out);
        return 0;
    }
}
