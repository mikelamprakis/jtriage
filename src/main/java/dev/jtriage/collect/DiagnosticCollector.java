package dev.jtriage.collect;

import dev.jtriage.exec.CommandFailedException;
import dev.jtriage.exec.ExecutionTarget;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Collects raw JVM diagnostics (thread dump, class histogram, heap info, GC stats) from a target. */
public final class DiagnosticCollector {

    public DiagnosticBundle collect(ExecutionTarget target, long pid, boolean nativeMemory, boolean heapDump) {
        List<String> warnings = new ArrayList<>();

        String threadDump = tryCollect("thread dump (jstack)", () -> target.execute("jstack " + pid), warnings);
        if (threadDump == null) {
            threadDump = tryCollect("thread dump (jcmd Thread.print)", () -> target.execute("jcmd " + pid + " Thread.print"), warnings);
        }
        String classHistogram = tryCollect("class histogram (jcmd GC.class_histogram)", () -> target.execute("jcmd " + pid + " GC.class_histogram"), warnings);
        String heapInfo = tryCollect("heap info (jcmd GC.heap_info)", () -> target.execute("jcmd " + pid + " GC.heap_info"), warnings);
        String gcStats = tryCollect("GC stats (jstat -gc)", () -> target.execute("jstat -gc " + pid), warnings);

        String nmt = null;
        if (nativeMemory) {
            nmt = tryCollect("native memory (jcmd VM.native_memory summary)", () -> target.execute("jcmd " + pid + " VM.native_memory summary"), warnings);
        }

        String heapDumpPath = null;
        if (heapDump) {
            String path = "local".equals(target.type())
                    ? Path.of("heapdump-" + pid + ".hprof").toAbsolutePath().toString()
                    : "/tmp/heapdump-" + pid + ".hprof";
            String result = tryCollect("heap dump (jcmd GC.heap_dump)", () -> target.execute("jcmd " + pid + " GC.heap_dump " + path), warnings);
            
            if (result != null) {
                heapDumpPath = path;
                if (!"local".equals(target.type())) {
                    warnings.add("Heap dump was written on the remote target at " + path + " and was not transferred.");
                }
            }
        }

        if (threadDump == null && classHistogram == null && heapInfo == null && gcStats == null) {
            throw new CommandFailedException(
                    "Could not collect any diagnostics for PID " + pid + " on " + target.description() + ". Is it a running JVM, and are JDK tools (jstack/jcmd) available on the target?");
        }
        return new DiagnosticBundle(threadDump, classHistogram, heapInfo, gcStats, nmt, heapDumpPath, warnings);
    }

    private String tryCollect(String what, Supplier<String> action, List<String> warnings) {
        System.err.println("  collecting " + what + " ...");
        try {
            return action.get();
        } catch (RuntimeException e) {
            warnings.add("Could not collect " + what + ": " + firstLine(e.getMessage()));
            return null;
        }
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "unknown error";
        }
        int nl = message.indexOf('\n');
        return nl < 0 ? message : message.substring(0, nl);
    }
}
