package dev.jtriage.cli;

import dev.jtriage.JTriage;
import picocli.CommandLine.Command;

@Command(name = "version", description = "Print the jtriage version.")
public class VersionCommand implements Runnable {

    @Override
    public void run() {
        System.out.println(JTriage.VERSION);
    }
}
