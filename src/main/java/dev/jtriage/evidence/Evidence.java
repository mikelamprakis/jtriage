package dev.jtriage.evidence;

/**
 * Structured evidence extracted from raw JVM diagnostics.
 * This is the only thing sent to the AI — never raw logs.
 * Sections are null when the corresponding diagnostic could not be collected.
 */
public record Evidence(TargetInfo target, ThreadEvidence threads, MemoryEvidence memory, GcEvidence gc) {

    public record TargetInfo(String type, String description, long pid, String collectedAt) {
    }
}
