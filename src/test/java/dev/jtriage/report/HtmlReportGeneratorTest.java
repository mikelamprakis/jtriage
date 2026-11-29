package dev.jtriage.report;

import dev.jtriage.ai.Diagnosis;
import dev.jtriage.collect.DiagnosticBundle;
import dev.jtriage.evidence.Evidence;
import dev.jtriage.evidence.GcEvidence;
import dev.jtriage.evidence.MemoryEvidence;
import dev.jtriage.evidence.ThreadEvidence;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HtmlReportGeneratorTest {

    @Test
    void containsAllRequiredSectionsAndEscapesHtml() {
        Evidence evidence = new Evidence(
                new Evidence.TargetInfo("local", "local machine", 12345, "2026-07-06T12:00:00+03:00"),
                new ThreadEvidence(10, 5, 2, 2, 1, 0,
                        List.of(new ThreadEvidence.BlockedThread("worker-1", "java.lang.Object <0x1>"))),
                new MemoryEvidence(333.2, 512.0, 65.1, 58.8,
                        List.of(new MemoryEvidence.ClassStat("byte[]", 41291, 4.4))),
                new GcEvidence(42L, 0.84, 23L, 27.6, 20.0, 1200.0, 28.44));
        Diagnosis diagnosis = new Diagnosis(
                "Summary with <script>alert(1)</script> injection attempt",
                "GC thrashing", 82,
                List.of("23 Full GCs"),
                List.of("Replace HashMap with Caffeine cache"),
                List.of("jstat -gcutil 12345 1000 10"));
        DiagnosticBundle bundle = new DiagnosticBundle("td", "hist", "heap", "gc", null, null,
                List.of("Could not collect native memory"));

        String html = HtmlReportGenerator.generate(evidence, diagnosis, "ollama/llama3.2", null, bundle);

        for (String section : List.of("Summary", "Root Cause Analysis", "Evidence", "Thread Analysis",
                "Memory Analysis", "GC Analysis", "Recommendations", "Next Steps")) {
            assertTrue(html.contains(section), "missing section: " + section);
        }
        assertTrue(html.contains("82%"));
        assertTrue(html.contains("2026-07-06T12:00:00+03:00"));
        assertTrue(html.contains("jstat -gcutil 12345 1000 10"));
        assertTrue(html.contains("Could not collect native memory"));
        assertFalse(html.contains("<script>alert(1)</script>"), "HTML must be escaped");
        assertTrue(html.contains("&lt;script&gt;"));
    }

    @Test
    void hasThemeToggleAndFullyExpandedThemeCss() {
        Evidence evidence = new Evidence(
                new Evidence.TargetInfo("local", "local machine", 1, "2026-07-06T12:00:00Z"), null, null, null);
        Diagnosis diagnosis = new Diagnosis("s", "r", 50, List.of(), List.of(), List.of());
        DiagnosticBundle bundle = new DiagnosticBundle(null, null, null, null, null, null, List.of());

        String html = HtmlReportGenerator.generate(evidence, diagnosis, "test", null, bundle);

        for (String choice : List.of("auto", "light", "dark")) {
            assertTrue(html.contains("data-theme-choice=\"" + choice + "\""), "missing theme option: " + choice);
        }
        assertTrue(html.contains(":root[data-theme=\"dark\"]"));
        assertFalse(html.contains("/*LIGHT*/") || html.contains("/*DARK*/"), "theme tokens must be expanded");
        assertTrue(html.contains("2026-07-06 12:00:00 UTC"), "collection time should be human-readable");
    }
}
