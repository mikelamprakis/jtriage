package dev.jtriage.exec;

/**
 * A place where JVM diagnostic commands can be executed:
 * the local machine, an SSH-accessible host, or a Kubernetes pod.
 */
public interface ExecutionTarget {

    /**
     * Runs a shell command on the target and returns its stdout.
     *
     * @throws CommandFailedException if the command cannot be started, times out,
     *                                or exits with a non-zero status.
     */
    String execute(String command);

    /** Human-readable description for reports, e.g. "ssh user@host". */
    String description();

    /** Target type identifier: "local", "ssh" or "kubernetes". */
    String type();
}
