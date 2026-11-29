package dev.jtriage.evidence;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses jcmd GC.heap_info output. Handles G1 / Parallel / Serial ("total NK, used NK"),
 * Shenandoah ("NM total, ... NM used") and ZGC ("ZHeap used NM, capacity NM") formats.
 */
public final class HeapInfoParser {

    public record HeapStats(Double heapUsedMb, Double heapTotalMb, Double metaspaceUsedMb) {
    }

    // JDK 23+ G1 format: "total reserved 262144K, committed 235520K, used 166016K"
    private static final Pattern RESERVED_COMMITTED_USED =
            Pattern.compile("total reserved\\s+\\d+[KMG],\\s+committed\\s+(\\d+)([KMG]),\\s+used\\s+(\\d+)([KMG])");
    private static final Pattern TOTAL_USED =
            Pattern.compile("total\\s+(\\d+)([KMG])\\b.*?used\\s+(\\d+)([KMG])");
    private static final Pattern SHENANDOAH =
            Pattern.compile("(\\d+)([KMG])\\s+total.*?(\\d+)([KMG])\\s+used");
    private static final Pattern ZHEAP =
            Pattern.compile("ZHeap\\s+used\\s+(\\d+)([KMG]),\\s+capacity\\s+(\\d+)([KMG])");
    private static final Pattern METASPACE =
            Pattern.compile("^\\s*Metaspace\\s+used\\s+(\\d+)([KMG])");

    private HeapInfoParser() {
    }

    public static HeapStats parse(String heapInfo) {
        if (heapInfo == null || heapInfo.isBlank()) {
            return null;
        }
        double totalMb = 0, usedMb = 0;
        Double metaspaceUsedMb = null;
        boolean heapFound = false;

        for (String line : heapInfo.lines().toList()) {
            Matcher metaspace = METASPACE.matcher(line);
            if (metaspace.find()) {
                metaspaceUsedMb = toMb(metaspace.group(1), metaspace.group(2));
                continue;
            }
            Matcher zheap = ZHEAP.matcher(line);
            if (zheap.find()) {
                usedMb += toMb(zheap.group(1), zheap.group(2));
                totalMb += toMb(zheap.group(3), zheap.group(4));
                heapFound = true;
                continue;
            }
            Matcher rcu = RESERVED_COMMITTED_USED.matcher(line);
            if (rcu.find()) {
                totalMb += toMb(rcu.group(1), rcu.group(2));
                usedMb += toMb(rcu.group(3), rcu.group(4));
                heapFound = true;
                continue;
            }
            Matcher gen = TOTAL_USED.matcher(line);
            if (gen.find()) {
                totalMb += toMb(gen.group(1), gen.group(2));
                usedMb += toMb(gen.group(3), gen.group(4));
                heapFound = true;
                continue;
            }
            Matcher shen = SHENANDOAH.matcher(line);
            if (shen.find()) {
                totalMb += toMb(shen.group(1), shen.group(2));
                usedMb += toMb(shen.group(3), shen.group(4));
                heapFound = true;
            }
        }
        if (!heapFound && metaspaceUsedMb == null) {
            return null;
        }
        return new HeapStats(
                heapFound ? round1(usedMb) : null,
                heapFound ? round1(totalMb) : null,
                metaspaceUsedMb == null ? null : round1(metaspaceUsedMb));
    }

    private static double toMb(String value, String unit) {
        double v = Double.parseDouble(value);
        return switch (unit) {
            case "K" -> v / 1024.0;
            case "G" -> v * 1024.0;
            default -> v;
        };
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }
}
