package dev.jtriage.evidence;

import dev.jtriage.evidence.MemoryEvidence.ClassStat;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses jcmd GC.class_histogram output into the top-N classes by retained bytes. */
public final class HistogramParser {

    private static final Pattern ROW =
            Pattern.compile("^\\s*\\d+:\\s+(\\d+)\\s+(\\d+)\\s+(\\S.*?)\\s*$");
    private static final Pattern MODULE_SUFFIX =
            Pattern.compile("\\s+\\([^)]*\\)$");

    private HistogramParser() {
    }

    public static List<ClassStat> parse(String histogram, int limit) {
        if (histogram == null || histogram.isBlank()) {
            return List.of();
        }
        List<ClassStat> top = new ArrayList<>();
        for (String line : histogram.lines().toList()) {
            Matcher row = ROW.matcher(line);
            if (!row.matches()) {
                continue;
            }
            long instances = Long.parseLong(row.group(1));
            long bytes = Long.parseLong(row.group(2));
            String className = prettify(MODULE_SUFFIX.matcher(row.group(3)).replaceAll(""));
            top.add(new ClassStat(className, instances, round1(bytes / 1024.0 / 1024.0)));
            if (top.size() >= limit) {
                break;
            }
        }
        return top;
    }

    /** Translates JVM array descriptors into readable names, e.g. "[B" → "byte[]". */
    static String prettify(String jvmName) {
        String name = jvmName;
        int dims = 0;
        while (name.startsWith("[")) {
            dims++;
            name = name.substring(1);
        }
        if (dims == 0 || name.isEmpty()) {
            return jvmName;
        }
        name = switch (name.charAt(0)) {
            case 'B' -> "byte";
            case 'C' -> "char";
            case 'D' -> "double";
            case 'F' -> "float";
            case 'I' -> "int";
            case 'J' -> "long";
            case 'S' -> "short";
            case 'Z' -> "boolean";
            case 'L' -> name.substring(1).replace(";", "");
            default -> name;
        };
        return name + "[]".repeat(dims);
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }
}
