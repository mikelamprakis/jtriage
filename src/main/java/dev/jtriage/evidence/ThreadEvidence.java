package dev.jtriage.evidence;

import java.util.List;

public record ThreadEvidence(
        int totalThreads,
        int runnableThreads,
        int blockedThreads,
        int waitingThreads,
        int timedWaitingThreads,
        int deadlocks,
        List<BlockedThread> blockedDetails) {

    public record BlockedThread(String thread, String waitingToLock) {
    }
}
