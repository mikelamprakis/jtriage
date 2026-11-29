package dev.jtriage.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DiagnosisParserTest {

    @Test
    void parsesPlainJson() {
        Diagnosis d = DiagnosisParser.parse("""
                {"summary": "Heap is exhausted", "root_cause": "Memory leak in cache",
                 "confidence": 85, "evidence": ["12M Object[] instances"],
                 "recommendations": ["Bound the cache"], "next_steps": ["jmap -dump ..."]}
                """);
        assertEquals("Heap is exhausted", d.summary());
        assertEquals("Memory leak in cache", d.rootCause());
        assertEquals(85, d.confidence());
        assertEquals(1, d.evidence().size());
    }

    @Test
    void toleratesMarkdownFencesAndProse() {
        Diagnosis d = DiagnosisParser.parse("""
                Here is my analysis:
                ```json
                {"summary": "ok", "root_cause": "none", "confidence": "70%",
                 "evidence": [], "recommendations": [], "next_steps": []}
                ```
                """);
        assertEquals(70, d.confidence());
        assertEquals("none", d.rootCause());
    }

    @Test
    void clampsConfidenceRange() {
        Diagnosis d = DiagnosisParser.parse(
                "{\"summary\":\"s\",\"root_cause\":\"r\",\"confidence\":250}");
        assertEquals(100, d.confidence());
    }

    @Test
    void rejectsResponsesWithoutJson() {
        assertThrows(IllegalArgumentException.class, () -> DiagnosisParser.parse("no json here"));
        assertThrows(IllegalArgumentException.class, () -> DiagnosisParser.parse(""));
    }
}
