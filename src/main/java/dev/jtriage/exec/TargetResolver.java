package dev.jtriage.exec;

/** Picks the execution target from the CLI inputs (PID → local, --host → SSH, --pod → K8s). */
public final class TargetResolver {

    private TargetResolver() {
    }

    public static ExecutionTarget resolve(String host, String pod, String namespace, String container) {
        if (host != null && pod != null) {
            throw new IllegalArgumentException("Specify either --host or --pod, not both.");
        }
        if (host != null) {
            return new SshExecutionTarget(host);
        }
        if (pod != null) {
            return new KubernetesExecutionTarget(pod, namespace == null ? "default" : namespace, container);
        }
        return new LocalExecutionTarget();
    }
}
