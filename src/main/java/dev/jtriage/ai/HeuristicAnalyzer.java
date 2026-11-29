package dev.jtriage.ai;

import dev.jtriage.evidence.Evidence;
import dev.jtriage.evidence.GcEvidence;
import dev.jtriage.evidence.MemoryEvidence;
import dev.jtriage.evidence.ThreadEvidence;

import java.util.ArrayList;
import java.util.List;

/**
 * Rule-based fallback diagnosis used when no AI backend is configured or reachable.
 * Deliberately conservative: it flags the classic pathologies and nothing else.
 */
public final class HeuristicAnalyzer {

    private HeuristicAnalyzer() {
    }

    public static Diagnosis analyze(Evidence e) {
        ThreadEvidence t = e.threads();
        MemoryEvidence m = e.memory();
        GcEvidence g = e.gc();
        long pid = e.target().pid();
        List<String> evidence = describe(t, m, g);

        if (t != null && t.deadlocks() > 0) {
            String example = t.blockedDetails().isEmpty() ? "" :
                    " (e.g. \"" + t.blockedDetails().getFirst().thread() + "\" waiting to lock "
                            + t.blockedDetails().getFirst().waitingToLock() + ")";
            return new Diagnosis(
                    "The JVM has " + t.deadlocks() + " Java-level deadlock(s). The threads involved are "
                            + "permanently stuck, and any request routed to them will hang indefinitely.",
                    "Deadlock: threads are waiting on locks held by each other" + example,
                    95, evidence,
                    List.of("Inspect the deadlocked threads' stacks in the thread dump and enforce a single, consistent lock acquisition order",
                            "Replace nested synchronized blocks with a single lock, or use ReentrantLock.tryLock with a timeout",
                            "Consider lock-free structures (java.util.concurrent) for the contended state"),
                    List.of("jstack " + pid + "    # confirm the same deadlock is still present",
                            "jcmd " + pid + " Thread.print -l    # includes ownable synchronizers"));
        }

        boolean heapNearlyFull = m != null && m.heapUsedPct() != null && m.heapUsedPct() >= 85;
        boolean frequentFullGc = g != null && g.fullGcCount() != null && g.fullGcCount() >= 10;
        if (heapNearlyFull && frequentFullGc) {
            String biggest = (m.topClasses() == null || m.topClasses().isEmpty()) ? "" :
                    " The largest consumer is " + m.topClasses().getFirst().className()
                            + " (" + m.topClasses().getFirst().sizeMb() + " MB).";
            return new Diagnosis(
                    "The heap is nearly full (" + m.heapUsedPct() + "%) and the JVM has already run "
                            + g.fullGcCount() + " Full GCs. The application is likely spending most of its "
                            + "time collecting garbage instead of doing work." + biggest,
                    "Memory pressure: probable memory leak or undersized heap causing GC thrashing",
                    75, evidence,
                    List.of("Take a heap dump and inspect the dominator tree for the top classes listed in the evidence",
                            "Look for unbounded collections/caches; replace with bounded caches (e.g. Caffeine with a maximum size)",
                            "If the working set is legitimately large, increase -Xmx"),
                    List.of("jcmd " + pid + " GC.heap_dump /tmp/heap.hprof",
                            "jstat -gcutil " + pid + " 1000 10    # watch GC behavior live",
                            "jcmd " + pid + " GC.class_histogram    # re-check growth of top classes"));
        }

        if (t != null && t.totalThreads() > 0
                && (t.blockedThreads() >= 5 || t.blockedThreads() * 100 / t.totalThreads() >= 25)) {
            String hotLock = t.blockedDetails().isEmpty() ? "" :
                    " Most blocked threads are waiting on " + t.blockedDetails().getFirst().waitingToLock() + ".";
            return new Diagnosis(
                    t.blockedThreads() + " of " + t.totalThreads() + " threads are BLOCKED waiting for "
                            + "monitors, which points to heavy lock contention limiting throughput." + hotLock,
                    "Lock contention: many threads serialized behind a shared monitor",
                    65, evidence,
                    List.of("Identify the contended lock from the blocked-thread details and shorten or split the critical section",
                            "Replace coarse synchronized blocks with finer-grained locks or concurrent data structures",
                            "Move slow I/O out of synchronized sections"),
                    List.of("jstack " + pid + "    # take 3-4 dumps a few seconds apart and compare",
                            "jcmd " + pid + " Thread.print -l"));
        }

        if (g != null && g.avgFullPauseMs() != null && g.avgFullPauseMs() >= 1000) {
            return new Diagnosis(
                    "Full GC pauses average " + g.avgFullPauseMs() + " ms, long enough to cause visible "
                            + "latency spikes and timeouts even though the heap is not exhausted.",
                    "Long GC pauses: heap sizing or collector choice is inadequate for the workload",
                    60, evidence,
                    List.of("Switch to a low-pause collector (G1 is the default; consider ZGC for large heaps)",
                            "Right-size the heap so Full GCs become rare",
                            "Reduce allocation rate in hot paths"),
                    List.of("jstat -gcutil " + pid + " 1000 10",
                            "jcmd " + pid + " VM.flags    # check current GC and heap flags"));
        }

        return new Diagnosis(
                "No obvious pathology detected: no deadlocks, heap usage and GC activity look unremarkable, "
                        + "and thread states are within normal ranges. If the application still misbehaves, the "
                        + "issue is likely outside this JVM snapshot (I/O, downstream services, or intermittent load).",
                "No clear JVM-level root cause in the collected evidence",
                30, evidence,
                List.of("Capture diagnostics again while the problem is actively occurring",
                        "Enable GC logging (-Xlog:gc*) and JFR recording for a longitudinal view"),
                List.of("jcmd " + pid + " JFR.start duration=120s filename=/tmp/rec.jfr",
                        "jstat -gcutil " + pid + " 1000 30"));
    }

    private static List<String> describe(ThreadEvidence t, MemoryEvidence m, GcEvidence g) {
        List<String> evidence = new ArrayList<>();
        if (t != null) {
            evidence.add(t.totalThreads() + " threads: " + t.runnableThreads() + " RUNNABLE, "
                    + t.blockedThreads() + " BLOCKED, " + t.waitingThreads() + " WAITING, "
                    + t.timedWaitingThreads() + " TIMED_WAITING");
            if (t.deadlocks() > 0) {
                evidence.add(t.deadlocks() + " Java-level deadlock(s) reported by jstack");
            }
        }
        if (m != null && m.heapUsedPct() != null) {
            evidence.add("Heap usage: " + m.heapUsedPct() + "% (" + m.heapUsedMb() + " of "
                    + m.heapTotalMb() + " MB)");
        }
        if (m != null && m.topClasses() != null && !m.topClasses().isEmpty()) {
            var top = m.topClasses().getFirst();
            evidence.add("Largest class in heap: " + top.className() + " ("
                    + top.instances() + " instances, " + top.sizeMb() + " MB)");
        }
        if (g != null && g.fullGcCount() != null) {
            evidence.add("Full GC: " + g.fullGcCount() + " collections"
                    + (g.avgFullPauseMs() != null ? ", avg pause " + g.avgFullPauseMs() + " ms" : ""));
        }
        if (g != null && g.youngGcCount() != null) {
            evidence.add("Young GC: " + g.youngGcCount() + " collections"
                    + (g.avgYoungPauseMs() != null ? ", avg pause " + g.avgYoungPauseMs() + " ms" : ""));
        }
        return evidence;
    }
}
