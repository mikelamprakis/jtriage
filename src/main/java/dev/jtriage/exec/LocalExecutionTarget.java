package dev.jtriage.exec;

import java.util.List;

/** Executes JVM diagnostic commands on the local machine. */
public final class LocalExecutionTarget implements ExecutionTarget {

    @Override
    public String execute(String command) {
        return ProcessRunner.run(List.of("/bin/sh", "-c", command));
    }

    @Override
    public String description() {
        return "local machine";
    }

    @Override
    public String type() {
        return "local";
    }
}
