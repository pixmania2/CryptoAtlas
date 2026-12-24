package io.cryptoatlas.cli;

import io.cryptoatlas.collector.java.JavaCollector;
import io.cryptoatlas.collector.java.LocalLibraries;
import io.cryptoatlas.core.model.ScanResult;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** What to scan. Shared by the commands that run a scan. */
final class ScanOptions {

    @Spec(Spec.Target.MIXEE)
    private CommandSpec spec;

    @Parameters(index = "0", paramLabel = "FOLDER", description = "Folder with Java source to scan.")
    private Path folder;

    @Option(names = "--classpath", paramLabel = "JARS", split = "[;:](?![\\\\/])",
            description = "Extra library jars, for more exact type information.")
    private List<Path> classpath = List.of();

    @Option(names = "--maven-repo", paramLabel = "FOLDER", defaultValue = "${sys:user.home}/.m2/repository",
            description = "Local Maven repository to look for declared libraries in. Default: ${DEFAULT-VALUE}")
    private Path mavenRepository;

    ScanResult run() throws IOException {
        if (!Files.isDirectory(folder)) {
            throw new ParameterException(spec.commandLine(), "Not a folder: " + folder);
        }
        List<Path> libraries = new ArrayList<>(classpath);
        libraries.addAll(LocalLibraries.find(folder, mavenRepository));
        return new JavaCollector(libraries, System.err::println).scan(folder, Atlas.VERSION);
    }
}
