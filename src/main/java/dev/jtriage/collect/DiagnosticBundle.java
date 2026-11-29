package dev.jtriage.collect;

import java.util.List;

/**
 * Raw JVM diagnostic outputs collected from a target.
 * Any field may be null if that collection step failed (see warnings).
 */
public record DiagnosticBundle(
        String threadDump,
        String classHistogram,
        String heapInfo,
        String gcStats,
        String nativeMemory,
        String heapDumpPath,
        List<String> warnings) {
}
