package dev.jtriage.evidence;

import java.util.List;

public record MemoryEvidence(
        Double heapUsedMb,
        Double heapTotalMb,
        Double heapUsedPct,
        Double metaspaceUsedMb,
        List<ClassStat> topClasses) {

    public record ClassStat(String className, long instances, double sizeMb) {
    }
}
