package dev.jtriage.ai;

import java.util.List;

/** Structured root-cause diagnosis, as returned by the AI (or the heuristic fallback). */
public record Diagnosis(
        String summary,
        String rootCause,
        int confidence,
        List<String> evidence,
        List<String> recommendations,
        List<String> nextSteps) {
}
