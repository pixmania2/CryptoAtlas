package io.cryptoatlas.cli;

import io.cryptoatlas.core.Product;
import picocli.CommandLine;
import picocli.CommandLine.Command;

@Command(name = "atlas", mixinStandardHelpOptions = true, version = "Crypto Atlas " + Product.VERSION,
        description = "Finds the cryptography in your software and shows what a quantum computer would break.",
        subcommands = {ScanCommand.class, ExplainCommand.class, PlanCommand.class, FixCommand.class, GateCommand.class, HistoryCommand.class, RecordCommand.class,
        McpCommand.class})
public final class Atlas {

    public static void main(String[] args) {
        System.exit(commandLine().execute(args));
    }

    static CommandLine commandLine() {
        return new CommandLine(new Atlas()).setCaseInsensitiveEnumValuesAllowed(true);
    }
}
