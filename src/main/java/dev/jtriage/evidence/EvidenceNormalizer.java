package dev.jtriage.evidence;

import dev.jtriage.collect.DiagnosticBundle;
import dev.jtriage.evidence.Evidence.TargetInfo;
import dev.jtriage.evidence.MemoryEvidence.ClassStat;
import dev.jtriage.exec.ExecutionTarget;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Converts a raw DiagnosticBundle into structured Evidence for AI analysis. */
public final class EvidenceNormalizer {

    private static final int TOP_CLASSES = 15;

    private EvidenceNormalizer() {
    }

    public static Evidence normalize(ExecutionTarget target, long pid, DiagnosticBundle bundle) {
        ThreadEvidence threads = ThreadDumpParser.parse(bundle.threadDump());
        List<ClassStat> topClasses = HistogramParser.parse(bundle.classHistogram(), TOP_CLASSES);
        HeapInfoParser.HeapStats heap = HeapInfoParser.parse(bundle.heapInfo());
        GcEvidence gc = GcStatsParser.parse(bundle.gcStats());

        MemoryEvidence memory = null;
        if (heap != null || !topClasses.isEmpty()) {
            Double usedPct = null;
            if (heap != null && heap.heapUsedMb() != null && heap.heapTotalMb() != null
                    && heap.heapTotalMb() > 0) {
                usedPct = Math.round(heap.heapUsedMb() / heap.heapTotalMb() * 100.0 * 10.0) / 10.0;
            }
            memory = new MemoryEvidence(
                    heap == null ? null : heap.heapUsedMb(),
                    heap == null ? null : heap.heapTotalMb(),
                    usedPct,
                    heap == null ? null : heap.metaspaceUsedMb(),
                    topClasses);
        }

        TargetInfo info = new TargetInfo(target.type(), target.description(), pid,
                ZonedDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        return new Evidence(info, threads, memory, gc);
    }
}
