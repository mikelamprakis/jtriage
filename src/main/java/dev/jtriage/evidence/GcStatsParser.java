package dev.jtriage.evidence;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Parses jstat -gc output (header + value line) into GC counts and average pause times. */
public final class GcStatsParser {

    private GcStatsParser() {
    }

    public static GcEvidence parse(String jstatOutput) {
        if (jstatOutput == null || jstatOutput.isBlank()) {
            return null;
        }
        List<String> lines = jstatOutput.lines().filter(l -> !l.isBlank()).toList();
        if (lines.size() < 2) {
            return null;
        }
        String[] cols = lines.get(0).strip().split("\\s+");
        String[] vals = lines.get(1).strip().split("\\s+");
        Map<String, Double> values = new HashMap<>();
        for (int i = 0; i < Math.min(cols.length, vals.length); i++) {
            try {
                // jstat uses the platform locale's decimal separator
                values.put(cols[i], Double.parseDouble(vals[i].replace(',', '.')));
            } catch (NumberFormatException ignored) {
                // "-" for unavailable counters
            }
        }
        Double ygc = values.get("YGC");
        Double ygct = values.get("YGCT");
        Double fgc = values.get("FGC");
        Double fgct = values.get("FGCT");
        Double gct = values.get("GCT");
        if (ygc == null && fgc == null) {
            return null;
        }
        return new GcEvidence(
                toLong(ygc),
                round2(ygct),
                toLong(fgc),
                round2(fgct),
                avgPauseMs(ygct, ygc),
                avgPauseMs(fgct, fgc),
                round2(gct));
    }

    private static Double avgPauseMs(Double totalSec, Double count) {
        if (totalSec == null || count == null || count <= 0) {
            return null;
        }
        return Math.round(totalSec / count * 1000.0 * 10.0) / 10.0;
    }

    private static Long toLong(Double value) {
        return value == null ? null : value.longValue();
    }

    private static Double round2(Double value) {
        return value == null ? null : Math.round(value * 100.0) / 100.0;
    }
}
