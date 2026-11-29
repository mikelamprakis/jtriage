package dev.jtriage.evidence;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class HeapInfoParserTest {

    @Test
    void parsesG1HeapInfo() {
        String g1 = """
                12345:
                 garbage-first heap   total 524288K, used 341234K [0x0000000600000000, 0x0000000800000000)
                  region size 2048K, 120 young (245760K), 8 survivors (16384K)
                 Metaspace       used 60181K, committed 60736K, reserved 1114112K
                  class space    used 6801K, committed 7104K, reserved 1048576K
                """;
        HeapInfoParser.HeapStats stats = HeapInfoParser.parse(g1);
        assertEquals(512.0, stats.heapTotalMb());
        assertEquals(333.2, stats.heapUsedMb());
        assertEquals(58.8, stats.metaspaceUsedMb());
    }

    @Test
    void sumsParallelGcGenerations() {
        String parallel = """
                 PSYoungGen      total 76288K, used 40564K [0x000000076ab00000, 0x0000000770000000, 0x00000007c0000000)
                  eden space 65536K, 54% used [0x000000076ab00000,0x000000076cd9d1a8,0x000000076eb00000)
                 ParOldGen       total 175104K, used 100000K [0x00000006c0000000, 0x00000006cab00000, 0x000000076ab00000)
                 Metaspace       used 21000K, committed 21504K, reserved 1114112K
                """;
        HeapInfoParser.HeapStats stats = HeapInfoParser.parse(parallel);
        assertEquals(245.5, stats.heapTotalMb());
        assertEquals(137.3, stats.heapUsedMb());
    }

    @Test
    void parsesZgcHeapInfo() {
        String zgc = """
                 ZHeap           used 24M, capacity 96M, max capacity 4096M
                 Metaspace       used 9016K, committed 9280K, reserved 1114112K
                """;
        HeapInfoParser.HeapStats stats = HeapInfoParser.parse(zgc);
        assertEquals(24.0, stats.heapUsedMb());
        assertEquals(96.0, stats.heapTotalMb());
    }

    @Test
    void parsesJdk23G1ReservedCommittedFormat() {
        String g1Jdk23 = """
                 garbage-first heap   total reserved 262144K, committed 235520K, used 166016K [0x00000007f0000000, 0x0000000800000000)
                  region size 1024K, 19 young (19456K), 2 survivors (2048K)
                 Metaspace       used 411K, committed 576K, reserved 1114112K
                """;
        HeapInfoParser.HeapStats stats = HeapInfoParser.parse(g1Jdk23);
        assertEquals(230.0, stats.heapTotalMb());
        assertEquals(162.1, stats.heapUsedMb());
        assertEquals(0.4, stats.metaspaceUsedMb());
    }

    @Test
    void returnsNullWhenNothingRecognized() {
        assertNull(HeapInfoParser.parse(null));
        assertNull(HeapInfoParser.parse("garbage output"));
    }
}
