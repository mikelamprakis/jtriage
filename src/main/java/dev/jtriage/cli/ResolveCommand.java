package dev.jtriage.cli;

import dev.jtriage.collect.JvmDiscovery;
import dev.jtriage.collect.JvmProcess;
import dev.jtriage.exec.ExecutionTarget;
import dev.jtriage.exec.TargetResolver;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;

@Command(name = "resolve", mixinStandardHelpOptions = true,
        description = "Resolve a JVM main-class name (substring match) to PID(s) on the target.")
public class ResolveCommand implements Callable<Integer> {

    @Parameters(index = "0", paramLabel = "<name>",
            description = "Main class or jar name to look for (case-insensitive substring).")
    String name;

    @Option(names = "--host", description = "SSH target, e.g. user@ec2-instance.") String host;
    @Option(names = "--pod", description = "Kubernetes pod name.") String pod;
    @Option(names = "--namespace", defaultValue = "default",
            description = "Kubernetes namespace (default: ${DEFAULT-VALUE}).") String namespace;
    @Option(names = "--container", description = "Kubernetes container name (optional).") String container;

    @Override
    public Integer call() {
        ExecutionTarget target = TargetResolver.resolve(host, pod, namespace, container);
        String needle = name.toLowerCase(Locale.ROOT);
        List<JvmProcess> matches = JvmDiscovery.listJvms(target).stream()
                .filter(jvm -> jvm.mainClass().toLowerCase(Locale.ROOT).contains(needle))
                .toList();
        if (matches.isEmpty()) {
            System.err.println("No JVM matching '" + name + "' found on " + target.description() + ".");
            return 1;
        }
        for (JvmProcess jvm : matches) {
            System.out.printf("%-8d %s%n", jvm.pid(), jvm.mainClass());
        }
        return 0;
    }
}
