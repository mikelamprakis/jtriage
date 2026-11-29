package dev.jtriage;

import dev.jtriage.cli.AnalyzeCommand;
import dev.jtriage.cli.ListCommand;
import dev.jtriage.cli.ResolveCommand;
import dev.jtriage.cli.VersionCommand;
import picocli.CommandLine;
import picocli.CommandLine.Command;

@Command(
        name = "jtriage",
        mixinStandardHelpOptions = true,
        version = JTriage.VERSION,
        description = "jtriage: diagnoses running JVMs (local, SSH, Kubernetes) "
                + "and produces a root-cause HTML report.",
        subcommands = {AnalyzeCommand.class, ListCommand.class, ResolveCommand.class, VersionCommand.class})
public class JTriage implements Runnable {

    public static final String VERSION = "jtriage 0.1.0";

    @Override
    public void run() {
        CommandLine.usage(this, System.out);
    }

    public static void main(String[] args) {
        int exitCode = new CommandLine(new JTriage())
                .setExecutionExceptionHandler((ex, cmd, parseResult) -> {
                    cmd.getErr().println(cmd.getColorScheme().errorText(
                            "error: " + (ex.getMessage() == null ? ex.toString() : ex.getMessage())));
                    return 1;
                })
                .execute(args);
        System.exit(exitCode);
    }
}
