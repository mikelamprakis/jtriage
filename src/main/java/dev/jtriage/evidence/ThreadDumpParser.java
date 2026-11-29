package dev.jtriage.evidence;

import dev.jtriage.evidence.ThreadEvidence.BlockedThread;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses jstack / jcmd Thread.print output into thread-state counts and deadlock info. */
public final class ThreadDumpParser {

    private static final int MAX_BLOCKED_DETAILS = 10;

    private static final Pattern THREAD_HEADER =
            Pattern.compile("^\"(.+)\"\\s.*\\b(tid|nid)=.*");
    private static final Pattern STATE =
            Pattern.compile("^\\s+java\\.lang\\.Thread\\.State:\\s+(\\S+)");
    private static final Pattern WAITING_TO_LOCK =
            Pattern.compile("-\\s+waiting to lock\\s+<(\\S+)>\\s+\\(a\\s+([^)]+)\\)");
    private static final Pattern DEADLOCK =
            Pattern.compile("Found (\\d+) deadlock");

    private ThreadDumpParser() {
    }

    public static ThreadEvidence parse(String dump) {
        if (dump == null || dump.isBlank()) {
            return null;
        }
        int total = 0, runnable = 0, blocked = 0, waiting = 0, timedWaiting = 0, deadlocks = 0;
        List<BlockedThread> blockedDetails = new ArrayList<>();
        String currentThread = null;
        String currentState = null;

        for (String line : dump.lines().toList()) {
            if (line.startsWith("\"")) {
                Matcher header = THREAD_HEADER.matcher(line);
                if (header.matches()) {
                    currentThread = header.group(1);
                    currentState = null;
                    continue;
                }
            }
            Matcher state = STATE.matcher(line);
            if (state.find()) {
                total++;
                currentState = state.group(1);
                switch (currentState) {
                    case "RUNNABLE" -> runnable++;
                    case "BLOCKED" -> blocked++;
                    case "WAITING" -> waiting++;
                    case "TIMED_WAITING" -> timedWaiting++;
                    default -> { }
                }
                continue;
            }
            Matcher lock = WAITING_TO_LOCK.matcher(line);
            if (lock.find() && "BLOCKED".equals(currentState) && currentThread != null
                    && blockedDetails.size() < MAX_BLOCKED_DETAILS) {
                blockedDetails.add(new BlockedThread(
                        currentThread, lock.group(2).strip() + " <" + lock.group(1) + ">"));
                continue;
            }
            Matcher deadlock = DEADLOCK.matcher(line);
            if (deadlock.find()) {
                deadlocks = Integer.parseInt(deadlock.group(1));
            }
        }
        return new ThreadEvidence(total, runnable, blocked, waiting, timedWaiting, deadlocks, blockedDetails);
    }
}
