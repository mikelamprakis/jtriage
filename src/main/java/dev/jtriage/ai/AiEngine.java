package dev.jtriage.ai;

import dev.jtriage.evidence.Evidence;

/**
 * Runs the AI analysis over structured evidence, falling back to rule-based
 * heuristics when no AI backend is configured or the call fails.
 */
public final class AiEngine {

    /** The diagnosis plus where it came from; failureNote is set when AI was tried but failed. */
    public record Result(Diagnosis diagnosis, String source, String failureNote) {
    }

    private final AiClient client;

    /** @param client the LLM backend, or null to use heuristics only. */
    public AiEngine(AiClient client) {
        this.client = client;
    }

    public Result analyze(Evidence evidence, String evidenceJson) {
        if (client == null) {
            return new Result(HeuristicAnalyzer.analyze(evidence),
                    "built-in heuristics (no AI backend configured)", null);
        }
        try {
            String response = client.complete(PromptBuilder.build(evidenceJson));
            return new Result(DiagnosisParser.parse(response), client.name(), null);
        } catch (Exception e) {
            return new Result(HeuristicAnalyzer.analyze(evidence),
                    "built-in heuristics (AI fallback)",
                    "AI analysis via " + client.name() + " failed: " + describe(e));
        }
    }

    /** First line of the message; for message-less errors (e.g. connection refused) the exception type. */
    private static String describe(Exception e) {
        String msg = e.getMessage() != null ? e.getMessage()
                : e.getCause() != null && e.getCause().getMessage() != null ? e.getCause().getMessage() : null;
        return msg != null ? firstLine(msg) : e.getClass().getSimpleName();
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "unknown error";
        }
        int nl = message.indexOf('\n');
        return nl < 0 ? message : message.substring(0, nl);
    }
}
