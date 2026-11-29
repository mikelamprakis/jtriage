package dev.jtriage.ai;

/** Builds the analysis prompt. Only structured evidence JSON goes in — never raw JVM logs. */
public final class PromptBuilder {

    private PromptBuilder() {
    }

    public static String build(String structuredJson) {
        return """
                You are a senior JVM performance engineer.

                Analyze the following JVM diagnostic data:

                %s

                Task:
                1. Identify most likely performance issue
                2. Provide confidence level (0-100%%)
                3. Explain evidence supporting diagnosis
                4. Suggest fixes
                5. Provide next debugging commands

                Respond with ONLY a single JSON object in exactly this shape (no markdown, no prose):
                {
                  "summary": "one-paragraph summary of the JVM's condition",
                  "root_cause": "the single most likely root cause",
                  "confidence": 0,
                  "evidence": ["specific data points supporting the diagnosis"],
                  "recommendations": ["concrete fixes, most impactful first"],
                  "next_steps": ["shell commands or actions to run next"]
                }
                """.formatted(structuredJson);
    }
}
