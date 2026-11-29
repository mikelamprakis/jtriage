package dev.jtriage.evidence;

public record GcEvidence(
        Long youngGcCount,
        Double youngGcTotalSec,
        Long fullGcCount,
        Double fullGcTotalSec,
        Double avgYoungPauseMs,
        Double avgFullPauseMs,
        Double totalGcTimeSec) {
}
