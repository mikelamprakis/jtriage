package dev.jtriage.exec;

import java.util.List;

/** Executes JVM diagnostic commands on a remote host over SSH (e.g. user@ec2-instance). */
public final class SshExecutionTarget implements ExecutionTarget {

    private final String host;

    public SshExecutionTarget(String host) {
        this.host = host;
    }

    @Override
    public String execute(String command) {
        return ProcessRunner.run(List.of(
                "ssh", "-o", "BatchMode=yes", "-o", "ConnectTimeout=10", host, command));
    }

    @Override
    public String description() {
        return "ssh " + host;
    }

    @Override
    public String type() {
        return "ssh";
    }
}
