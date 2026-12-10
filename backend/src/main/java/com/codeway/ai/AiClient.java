package com.codeway.ai;

import com.codeway.service.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** Thin OpenAI-compatible chat client. Azure style when AI_API_VERSION is set, plain OpenAI otherwise. */
@Component
public class AiClient {
    @Value("${codeway.ai.endpoint:}") private String endpoint;
    @Value("${codeway.ai.api-key:}") private String apiKey;
    @Value("${codeway.ai.api-version:}") private String apiVersion;
    @Value("${codeway.ai.model:}") private String model;
    @Value("${codeway.ai.hint-model:}") private String hintModel;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private final AiQuota quota;

    public AiClient(AiQuota quota) { this.quota = quota; }

    /** Thrown instead of calling the model when today's AI cap is used up; callers fall back as for any AI failure. */
    public static class QuotaExceeded extends IllegalStateException {
        public QuotaExceeded(String m) { super(m); }
    }

    public boolean isConfigured() {
        return !apiKey.isBlank() && !model.isBlank() && (!apiVersion.isBlank() ? !endpoint.isBlank() : true);
    }

    public boolean quotaExhausted(Long userId) { return quota.exhausted(userId); }

    public boolean hasHeadroom(Long userId, int calls) { return quota.hasHeadroom(userId, calls); }

    public String model() { return model; }
    public String hintModel() { return hintModel.isBlank() ? model : hintModel; }

    /** One turn of a conversation. role is "user" or "assistant". */
    public record Msg(String role, String content) {}

    public String chat(String modelName, String system, String user, boolean json) {
        return send(quota, modelName, system, List.of(new Msg("user", user)), json);
    }

    /**
     * A multi-turn chat (the interviewer sees the whole conversation) counted against {@code pool}: the mock-interview
     * allowance, kept apart from the shared per-day caps that hints, lessons and exercises use.
     */
    public String converse(AiQuota pool, String modelName, String system, List<Msg> history, boolean json) {
        return send(pool, modelName, system, history, json);
    }

    private String send(AiQuota pool, String modelName, String system, List<Msg> history, boolean json) {
        if (!isConfigured()) throw new IllegalStateException("AI is not configured");
        Long userId = com.codeway.auth.CurrentUser.get();
        if (!pool.tryAcquire(userId)) {
            System.err.println("[ai] daily limit reached " + pool.snapshot(userId) + ", using fallback");
            throw new QuotaExceeded("Daily AI limit reached");
        }
        try {
            boolean azure = !apiVersion.isBlank();
            String base = endpoint.isBlank() ? "https://api.openai.com/v1" : endpoint.replaceAll("/+$", "");
            String url = azure
                    ? base + "/openai/deployments/" + modelName + "/chat/completions?api-version=" + apiVersion
                    : base + "/chat/completions";
            Map<String, Object> body = new LinkedHashMap<>();
            if (!azure) body.put("model", modelName);
            List<Map<String, String>> messages = new ArrayList<>();
            messages.add(Map.of("role", "system", "content", system));
            for (Msg m : history) messages.add(Map.of("role", m.role(), "content", m.content()));
            body.put("messages", messages);
            if (json) body.put("response_format", Map.of("type", "json_object"));

            HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "application/json");
            if (azure) rb.header("api-key", apiKey); else rb.header("Authorization", "Bearer " + apiKey);
            HttpRequest request = rb.POST(HttpRequest.BodyPublishers.ofString(Json.write(body))).build();
            HttpResponse<String> res = null;
            for (int attempt = 1; attempt <= 3; attempt++) {
                // a busy or briefly unavailable model (429, 5xx) or a dropped connection is retried before it counts as a failure
                try {
                    res = http.send(request, HttpResponse.BodyHandlers.ofString());
                    if (res.statusCode() != 429 && res.statusCode() / 100 != 5) break;
                } catch (java.net.http.HttpTimeoutException e) {
                    throw e;                                   // already waited the full limit: don't wait it again
                } catch (java.io.IOException e) {
                    if (attempt == 3) throw e;
                }
                if (attempt < 3) Thread.sleep(attempt * 2000L);
            }
            if (res == null || res.statusCode() / 100 != 2) throw new IllegalStateException("AI request failed (" + (res == null ? "no response" : res.statusCode()) + "): " + (res == null ? "" : abbreviate(res.body())));
            JsonNode root = Json.M.readTree(res.body());
            return root.path("choices").path(0).path("message").path("content").asText();
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("AI request failed: " + e.getMessage(), e);
        }
    }

    private static String abbreviate(String s) { return s.length() > 300 ? s.substring(0, 300) + "…" : s; }
}
