package dev.jtriage.ai;

import dev.jtriage.evidence.Evidence;
import dev.jtriage.evidence.GcEvidence;
import dev.jtriage.evidence.MemoryEvidence;
import dev.jtriage.evidence.ThreadEvidence;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class HeuristicAnalyzerTest {

    private static final Evidence.TargetInfo TARGET =
            new Evidence.TargetInfo("local", "local machine", 12345, "2026-07-06T12:00:00+03:00");

    @Test
    void deadlockWinsOverEverything() {
        Evidence evidence = new Evidence(TARGET,
                new ThreadEvidence(10, 2, 8, 0, 0, 1, List.of()),
                new MemoryEvidence(950.0, 1000.0, 95.0, 50.0, List.of()),
                new GcEvidence(100L, 2.0, 50L, 60.0, 20.0, 1200.0, 62.0));
        Diagnosis d = HeuristicAnalyzer.analyze(evidence);
        assertTrue(d.rootCause().toLowerCase().contains("deadlock"));
        assertTrue(d.confidence() >= 90);
    }

    @Test
    void detectsMemoryPressure() {
        Evidence evidence = new Evidence(TARGET,
                new ThreadEvidence(10, 8, 0, 2, 0, 0, List.of()),
                new MemoryEvidence(950.0, 1000.0, 95.0, 50.0,
                        List.of(new MemoryEvidence.ClassStat("java.lang.Object[]", 12_000_000, 1800.0))),
                new GcEvidence(100L, 2.0, 23L, 27.6, 20.0, 1200.0, 29.6));
        Diagnosis d = HeuristicAnalyzer.analyze(evidence);
        assertTrue(d.rootCause().toLowerCase().contains("memory"));
    }

    @Test
    void detectsLockContention() {
        Evidence evidence = new Evidence(TARGET,
                new ThreadEvidence(20, 5, 12, 2, 1, 0,
                        List.of(new ThreadEvidence.BlockedThread("worker-1", "java.lang.Object <0x1>"))),
                null, null);
        Diagnosis d = HeuristicAnalyzer.analyze(evidence);
        assertTrue(d.rootCause().toLowerCase().contains("contention"));
    }

    @Test
    void healthyJvmGetsLowConfidenceNoIssue() {
        Evidence evidence = new Evidence(TARGET,
                new ThreadEvidence(10, 5, 0, 3, 2, 0, List.of()),
                new MemoryEvidence(200.0, 1000.0, 20.0, 50.0, List.of()),
                new GcEvidence(50L, 0.5, 2L, 0.1, 10.0, 50.0, 0.6));
        Diagnosis d = HeuristicAnalyzer.analyze(evidence);
        assertTrue(d.confidence() <= 50);
    }
}
