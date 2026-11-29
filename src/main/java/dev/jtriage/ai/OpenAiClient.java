package dev.jtriage.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Remote LLM via the OpenAI chat completions API. */
public final class OpenAiClient implements AiClient {

    public static final String DEFAULT_MODEL = "gpt-4o-mini";
    public static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final ObjectMapper mapper = new ObjectMapper();
    private final String apiKey;
    private final String baseUrl;
    private final String model;

    /** @param baseUrl any OpenAI-compatible endpoint, e.g. https://openrouter.ai/api/v1 */
    public OpenAiClient(String apiKey, String baseUrl, String model) {
        this.apiKey = apiKey;
        this.model = model;
        String base = baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl.trim();
        this.baseUrl = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    @Override
    public String complete(String prompt) throws IOException, InterruptedException {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", model);
        body.put("temperature", 0.2);
        body.set("response_format", mapper.createObjectNode().put("type", "json_object"));
        body.set("messages", mapper.createArrayNode()
                .add(mapper.createObjectNode().put("role", "user").put("content", prompt)));

        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                .timeout(Duration.ofMinutes(3))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("OpenAI returned HTTP " + response.statusCode() + ": "
                    + truncate(response.body()));
        }
        return mapper.readTree(response.body())
                .path("choices").path(0).path("message").path("content").asText();
    }

    @Override
    public String name() {
        return "openai/" + model;
    }

    private static String truncate(String text) {
        return text == null ? "" : text.length() > 300 ? text.substring(0, 300) + "..." : text;
    }
}
