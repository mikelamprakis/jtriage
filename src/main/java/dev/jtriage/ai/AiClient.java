package dev.jtriage.ai;

/** An LLM backend that answers a single prompt with (ideally) a JSON string. */
public interface AiClient {

    String complete(String prompt) throws Exception;

    /** e.g. "ollama/llama3.2" or "openai/gpt-4o-mini" — shown in the report footer. */
    String name();
}
