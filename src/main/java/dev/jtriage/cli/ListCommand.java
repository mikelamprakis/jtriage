package dev.jtriage.cli;

import dev.jtriage.collect.JvmDiscovery;
import dev.jtriage.collect.JvmProcess;
import dev.jtriage.exec.ExecutionTarget;
import dev.jtriage.exec.TargetResolver;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.util.List;
import java.util.concurrent.Callable;

@Command(name = "list", mixinStandardHelpOptions = true,
        description = "List JVM processes on the target (local by default).")
public class ListCommand implements Callable<Integer> {

    @Option(names = "--host", description = "SSH target, e.g. user@ec2-instance.") String host;
    @Option(names = "--pod", description = "Kubernetes pod name.") String pod;
    @Option(names = "--namespace", defaultValue = "default",
            description = "Kubernetes namespace (default: ${DEFAULT-VALUE}).") String namespace;
    @Option(names = "--container", description = "Kubernetes container name (optional).") String container;

    @Override
    public Integer call() {
        ExecutionTarget target = TargetResolver.resolve(host, pod, namespace, container);
        List<JvmProcess> jvms = JvmDiscovery.listJvms(target);
        if (jvms.isEmpty()) {
            System.out.println("No JVM processes found on " + target.description() + ".");
            return 0;
        }
        System.out.printf("%-8s %s%n", "PID", "MAIN CLASS");
        for (JvmProcess jvm : jvms) {
            System.out.printf("%-8d %s%n", jvm.pid(), jvm.mainClass());
        }
        return 0;
    }
}
