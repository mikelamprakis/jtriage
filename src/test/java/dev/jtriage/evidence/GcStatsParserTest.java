package dev.jtriage.evidence;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class GcStatsParserTest {

    private static final String JSTAT = """
             S0C    S1C    S0U    S1U      EC       EU        OC         OU       MC     MU    CCSC   CCSU   YGC     YGCT    FGC    FGCT    CGC    CGCT     GCT
             0.0   8192.0  0.0   8192.0 24576.0  16384.0   32768.0    20000.0  21504.0 21000.0 2560.0 2432.0     42    0.840    23   27.600     0    0.000   28.440
            """;

    @Test
    void parsesCountsAndAveragePauses() {
        GcEvidence gc = GcStatsParser.parse(JSTAT);
        assertEquals(42L, gc.youngGcCount());
        assertEquals(23L, gc.fullGcCount());
        assertEquals(0.84, gc.youngGcTotalSec());
        assertEquals(27.6, gc.fullGcTotalSec());
        assertEquals(20.0, gc.avgYoungPauseMs());
        assertEquals(1200.0, gc.avgFullPauseMs());
        assertEquals(28.44, gc.totalGcTimeSec());
    }

    @Test
    void handlesCommaDecimalSeparator() {
        String localized = """
                 YGC     YGCT    FGC    FGCT     GCT
                  10    0,500     2    4,000    4,500
                """;
        GcEvidence gc = GcStatsParser.parse(localized);
        assertEquals(50.0, gc.avgYoungPauseMs());
        assertEquals(2000.0, gc.avgFullPauseMs());
    }

    @Test
    void returnsNullOnUnusableInput() {
        assertNull(GcStatsParser.parse(null));
        assertNull(GcStatsParser.parse("only one line"));
    }
}
