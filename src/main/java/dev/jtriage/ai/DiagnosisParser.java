package dev.jtriage.ai;

import dev.jtriage.util.Json;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/** Extracts a Diagnosis from an LLM response, tolerating fences, prose and minor shape drift. */
public final class DiagnosisParser {

    private DiagnosisParser() {
    }

    public static Diagnosis parse(String raw) {
        JsonNode node;
        try {
            node = Json.MAPPER.readTree(extractJson(raw));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("AI returned malformed JSON: " + e.getOriginalMessage());
        }
        return new Diagnosis(
                text(node, "summary", "No summary provided by the model."),
                text(node, "root_cause", "Unknown"),
                confidence(node.path("confidence")),
                strings(node, "evidence"),
                strings(node, "recommendations"),
                strings(node, "next_steps"));
    }

    static String extractJson(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("AI returned an empty response");
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalArgumentException("AI response contains no JSON object");
        }
        return raw.substring(start, end + 1);
    }

    private static int confidence(JsonNode node) {
        int value;
        if (node.isNumber()) {
            value = node.asInt();
        } else {
            String digits = node.asText("").replaceAll("[^0-9]", "");
            value = digits.isEmpty() ? 0 : Integer.parseInt(digits);
        }
        return Math.max(0, Math.min(100, value));
    }

    private static String text(JsonNode node, String field, String fallback) {
        String value = node.path(field).asText("");
        return value.isBlank() ? fallback : value;
    }

    private static List<String> strings(JsonNode node, String field) {
        List<String> values = new ArrayList<>();
        JsonNode array = node.path(field);
        if (array.isArray()) {
            array.forEach(item -> {
                String text = item.asText("");
                if (!text.isBlank()) {
                    values.add(text);
                }
            });
        } else if (array.isTextual() && !array.asText().isBlank()) {
            values.add(array.asText());
        }
        return values;
    }
}
