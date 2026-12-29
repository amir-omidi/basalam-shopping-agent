package com.basalam.llm;

import com.basalam.config.AppConfig;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Explicit, real connectivity check for FreeModel. Not called during normal startup.
 * Sends a minimal chat completion, then a two-round tool-calling probe, and optionally
 * checks GET /v1/models when the key has the models:read scope. Never prints the API key.
 */
public final class FreeModelConnectivityCheck {
    private FreeModelConnectivityCheck() {}

    public static void main(String[] args) {
        boolean ok = run(AppConfig.fromEnv(), System.out);
        if (!ok) {
            System.exit(1);
        }
    }

    public static boolean run(AppConfig config, PrintStream out) {
        out.println("FreeModel connectivity check");
        out.println("Provider: " + config.llmProvider);
        out.println("Base URL: " + config.llmBaseUrl);
        out.println("Model: " + config.llmModel);
        out.println("API key: " + (config.llmApiKey.isBlank() ? "NOT CONFIGURED" : "configured (hidden)"));

        if (!FreeModelLlmClient.PROVIDER_ID.equals(config.llmProvider)) {
            out.println("FAIL: active LLM_PROVIDER is '" + config.llmProvider + "', expected 'freemodel'.");
            return false;
        }
        if (config.llmApiKey.isBlank()) {
            out.println("FAIL: " + config.llmApiKeyEnvName() + " is missing. Paste your FreeModel Free Tier key into .env.");
            return false;
        }
        for (String warning : config.llmValidationWarnings()) {
            out.println("WARNING: " + warning);
        }

        boolean modelsCheckOk = checkModels(config, out);
        boolean chatOk = checkMinimalChat(config, out);
        boolean toolsOk = chatOk && checkToolCalling(config, out);
        boolean ok = modelsCheckOk && chatOk && toolsOk;
        out.println(ok ? "RESULT: FreeModel connectivity VERIFIED." : "RESULT: FreeModel connectivity FAILED.");
        return ok;
    }

    /**
     * @return true when models endpoint verified (or skipped for missing models:read scope);
     *         false when the key/model check failed.
     */
    private static boolean checkModels(AppConfig config, PrintStream out) {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(config.httpConnectTimeoutMs))
                .build();
        URI uri = URI.create(FreeModelLlmClient.modelsUrl(config.llmBaseUrl));
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(config.llmTimeoutMs))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + config.llmApiKey)
                .GET()
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                JsonNode root = Json.MAPPER.readTree(response.body());
                List<String> ids = new ArrayList<>();
                JsonNode data = root.path("data");
                if (data.isArray()) {
                    for (JsonNode item : data) {
                        String id = item.path("id").asText("");
                        if (!id.isBlank()) ids.add(id);
                    }
                }
                boolean present = ids.contains(config.llmModel);
                out.println("GET /v1/models: HTTP " + status + ", " + ids.size() + " models, selected model present: " + present);
                if (!present) {
                    out.println("FAIL: model '" + config.llmModel + "' is not listed by GET /v1/models.");
                }
                return present;
            }
            if (status == 403) {
                out.println("GET /v1/models: HTTP 403 (models:read scope unavailable) - availability check skipped; "
                        + "chat completion will still be verified.");
                return true;
            }
            out.println("GET /v1/models: FAIL HTTP " + status + " " + describeError(response.body(), config.llmApiKey));
            return status != 401 && status != 402 ? true : false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            out.println("GET /v1/models: FAIL interrupted");
            return false;
        } catch (IOException e) {
            out.println("GET /v1/models: FAIL " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : ": " + e.getMessage()));
            return false;
        }
    }

    private static boolean checkMinimalChat(AppConfig config, PrintStream out) {
        try {
            LlmClient client = LlmProviders.create(config);
            LlmResponse response = client.chat(new LlmRequest(
                    List.of(LlmMessage.system("You are a connectivity check. Reply with exactly: OK"),
                            LlmMessage.user("Reply with OK.")),
                    List.of()));
            String content = response.message().content();
            if (content == null || content.isBlank()) {
                out.println("Chat completion: FAIL empty response content");
                return false;
            }
            out.println("Chat completion: OK — response=" + content.strip().replace('\n', ' '));
            out.println("Usage: prompt_tokens=" + response.usage().promptTokens()
                    + " completion_tokens=" + response.usage().completionTokens()
                    + " total_tokens=" + response.usage().totalTokens());
            return true;
        } catch (LlmException e) {
            out.println("Chat completion: FAIL HTTP " + e.statusCode()
                    + (e.errorCode() == null ? "" : " code=" + e.errorCode())
                    + " — " + e.getMessage());
            return false;
        } catch (RuntimeException e) {
            out.println("Chat completion: FAIL " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : ": " + e.getMessage()));
            return false;
        }
    }

    private static boolean checkToolCalling(AppConfig config, PrintStream out) {
        try {
            LlmClient client = LlmProviders.create(config);
            LlmTool ping = new LlmTool("ping",
                    "Connectivity probe tool. Call it with value 'ok'.",
                    Map.of("type", "object",
                            "properties", Map.of("value", Map.of("type", "string")),
                            "required", List.of("value"),
                            "additionalProperties", false));
            List<LlmMessage> messages = new ArrayList<>();
            messages.add(LlmMessage.system(
                    "You are a tool-calling connectivity check. You must call the ping tool and must not answer with text."));
            messages.add(LlmMessage.user("Call the ping tool with value ok."));

            LlmResponse first = client.chat(new LlmRequest(messages, List.of(ping), null, "required"));
            List<LlmToolCall> calls = first.message().toolCalls();
            if (calls.isEmpty()) {
                out.println("Tool calling: FAIL provider returned no tool_calls");
                return false;
            }
            LlmToolCall call = calls.get(0);
            out.println("Tool calling round 1: OK — name=" + call.name()
                    + " id=" + call.id() + " arguments=" + call.argumentsJson());
            if (!"ping".equals(call.name())) {
                out.println("Tool calling: FAIL unexpected tool name '" + call.name() + "'");
                return false;
            }
            messages.add(first.message());
            messages.add(LlmMessage.tool(call.id(), "{\"ok\":true}"));

            LlmResponse second = client.chat(new LlmRequest(messages, List.of(ping), null, "auto"));
            String content = second.message().content();
            boolean valid = (content != null && !content.isBlank()) || !second.message().toolCalls().isEmpty();
            if (!valid) {
                out.println("Tool calling round 2: FAIL empty response after tool result");
                return false;
            }
            out.println("Tool calling round 2: OK — "
                    + (content != null && !content.isBlank()
                    ? "response=" + content.strip().replace('\n', ' ')
                    : "follow-up tool_calls=" + second.message().toolCalls().size()));
            return true;
        } catch (LlmException e) {
            out.println("Tool calling: FAIL HTTP " + e.statusCode()
                    + (e.errorCode() == null ? "" : " code=" + e.errorCode())
                    + " — " + e.getMessage());
            return false;
        } catch (RuntimeException e) {
            out.println("Tool calling: FAIL " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : ": " + e.getMessage()));
            return false;
        }
    }

    private static String describeError(String raw, String apiKey) {
        String detail = "";
        try {
            JsonNode root = Json.MAPPER.readTree(raw == null ? "" : raw);
            JsonNode err = root == null ? null : root.path("error");
            if (err != null && err.isObject()) {
                String code = err.path("code").asText("");
                String message = err.path("message").asText("");
                detail = (code.isBlank() ? "" : "code=" + code + " ") + message;
            }
        } catch (IOException ignored) {
            detail = raw == null ? "" : raw;
        }
        detail = detail.replace(apiKey == null ? "" : apiKey, "[REDACTED]")
                .replaceAll("(?i)Bearer\\s+\\S+", "Bearer [REDACTED]")
                .replace('\n', ' ').strip();
        if (detail.length() > 300) detail = detail.substring(0, 300) + "...";
        return detail;
    }
}
