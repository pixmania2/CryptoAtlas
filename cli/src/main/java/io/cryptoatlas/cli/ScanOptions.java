package io.cryptoatlas.cli;

import io.cryptoatlas.collector.ProjectScan;
import io.cryptoatlas.core.Product;
import io.cryptoatlas.core.model.ScanResult;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** What to scan. Shared by the commands that run a scan. */
final class ScanOptions {

    @Spec(Spec.Target.MIXEE)
    private CommandSpec spec;

    @Parameters(index = "0", paramLabel = "FOLDER", description = "Project folder to scan.")
    private Path folder;

    @Option(names = "--classpath", paramLabel = "JARS", split = "[;:](?![\\\\/])",
            description = "Extra library jars, for more exact type information.")
    private List<Path> classpath = List.of();

    @Option(names = "--maven-repo", paramLabel = "FOLDER", defaultValue = "${sys:user.home}/.m2/repository",
            description = "Local Maven repository to look for declared libraries in. Default: ${DEFAULT-VALUE}")
    private Path mavenRepository;

    @Option(names = "--recording", paramLabel = "FILE",
            description = "Flight Recorder file of the running program. Files ending in .jfr inside FOLDER are found on their own.")
    private List<Path> recordings = List.of();

    @Option(names = "--probe", description = "Ask the servers listed in FOLDER/atlas.yaml which algorithms they accept. "
            + "List only servers you are allowed to test.")
    private boolean probe;

    @Option(names = "--source-only", description = "Skip compiled classes and jars.")
    private boolean sourceOnly;

    ScanResult run() throws IOException {
        if (!Files.isDirectory(folder)) {
            throw new ParameterException(spec.commandLine(), "Not a folder: " + folder);
        }
        for (Path recording : recordings) {
            if (!Files.exists(recording)) {
                throw new ParameterException(spec.commandLine(), "No such recording: " + recording);
            }
        }
        ProjectScan.Options options = new ProjectScan.Options(classpath, mavenRepository, !sourceOnly, recordings, probe);
        return new ProjectScan(options, System.err::println).run(folder, Product.VERSION);
    }
}
