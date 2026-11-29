package dev.jtriage.exec;

import java.util.ArrayList;
import java.util.List;

/** Executes JVM diagnostic commands inside a Kubernetes pod via kubectl exec. */
public final class KubernetesExecutionTarget implements ExecutionTarget {

    private final String pod;
    private final String namespace;
    private final String container;

    public KubernetesExecutionTarget(String pod, String namespace, String container) {
        this.pod = pod;
        this.namespace = namespace;
        this.container = container;
    }

    @Override
    public String execute(String command) {
        List<String> argv = new ArrayList<>(List.of("kubectl", "exec", "-n", namespace, pod));
        if (container != null && !container.isBlank()) {
            argv.add("-c");
            argv.add(container);
        }
        argv.addAll(List.of("--", "sh", "-c", command));
        return ProcessRunner.run(argv);
    }

    @Override
    public String description() {
        String base = "pod " + pod + " (namespace " + namespace + ")";
        return container == null || container.isBlank() ? base : base + " container " + container;
    }

    @Override
    public String type() {
        return "kubernetes";
    }
}
