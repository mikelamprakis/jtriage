package dev.jtriage.evidence;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HistogramParserTest {

    private static final String HISTOGRAM = """
            12345:
             num     #instances         #bytes  class name (module)
            -------------------------------------------------------
               1:      12000000     1887436800  [Ljava.lang.Object; (java.base@21.0.1)
               2:         41291        4655704  [B (java.base@21.0.1)
               3:         37953         910872  java.lang.String (java.base@21.0.1)
               4:          1200         115200  com.example.OrderCache$Entry
            Total      12100000     1893003376
            """;

    @Test
    void parsesTopClassesWithPrettifiedNames() {
        List<MemoryEvidence.ClassStat> top = HistogramParser.parse(HISTOGRAM, 3);
        assertEquals(3, top.size());
        assertEquals("java.lang.Object[]", top.get(0).className());
        assertEquals(12_000_000L, top.get(0).instances());
        assertEquals(1800.0, top.get(0).sizeMb());
        assertEquals("byte[]", top.get(1).className());
        assertEquals("java.lang.String", top.get(2).className());
    }

    @Test
    void keepsPlainClassNamesUntouched() {
        List<MemoryEvidence.ClassStat> top = HistogramParser.parse(HISTOGRAM, 10);
        assertEquals("com.example.OrderCache$Entry", top.get(3).className());
    }

    @Test
    void emptyInputYieldsEmptyList() {
        assertTrue(HistogramParser.parse(null, 5).isEmpty());
        assertTrue(HistogramParser.parse("", 5).isEmpty());
    }

    @Test
    void prettifiesMultiDimensionalArrays() {
        assertEquals("int[][]", HistogramParser.prettify("[[I"));
        assertEquals("java.lang.String[]", HistogramParser.prettify("[Ljava.lang.String;"));
    }
}
