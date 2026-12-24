package io.cryptoatlas.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;

@Command(name = "atlas", mixinStandardHelpOptions = true, version = "Crypto Atlas " + Atlas.VERSION,
        description = "Finds the cryptography in your software and shows what a quantum computer would break.",
        subcommands = {ScanCommand.class, ExplainCommand.class, RecordCommand.class})
public final class Atlas {

    static final String VERSION = "0.2.0";

    public static void main(String[] args) {
        System.exit(new CommandLine(new Atlas()).execute(args));
    }
}
