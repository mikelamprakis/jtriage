package dev.jtriage.collect;

import dev.jtriage.exec.ExecutionTarget;

import java.util.ArrayList;
import java.util.List;

/** Lists JVM processes on a target using jps. */
public final class JvmDiscovery {

    private JvmDiscovery() {
    }

    public static List<JvmProcess> listJvms(ExecutionTarget target) {
        String output = target.execute("jps -l");
        List<JvmProcess> jvms = new ArrayList<>();
        for (String line : output.lines().toList()) {
            String[] parts = line.strip().split("\\s+", 2);
            if (parts.length == 0 || !parts[0].matches("\\d+")) {
                continue;
            }
            String mainClass = parts.length > 1 ? parts[1] : "(unknown)";
            if (mainClass.contains("sun.tools.jps") || mainClass.endsWith(".Jps")) {
                continue; // the jps process itself
            }
            jvms.add(new JvmProcess(Long.parseLong(parts[0]), mainClass));
        }
        return jvms;
    }
}
