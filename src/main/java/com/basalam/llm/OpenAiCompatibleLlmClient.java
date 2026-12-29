package com.basalam.llm;

import com.basalam.config.AppConfig;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * OpenAI-compatible /chat/completions client with tool calling.
 * The API key is only sent in the Authorization header and is never logged or sent to the model.
 * Provider-specific clients (e.g. FreeModelLlmClient) extend this class.
 */
public class OpenAiCompatibleLlmClient implements LlmClient {
    protected final AppConfig config;
    private final HttpClient http;
    private final URI endpoint;
    private final String providerName;
    private final AtomicLong synthesizedCallSequence = new AtomicLong();

    public OpenAiCompatibleLlmClient(AppConfig config) {
        this(config, "LLM");
    }

    protected OpenAiCompatibleLlmClient(AppConfig config, String providerName) {
        this.config = config;
        this.providerName = providerName == null || providerName.isBlank() ? "LLM" : providerName;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(config.httpConnectTimeoutMs))
                .build();
        this.endpoint = URI.create(resolveEndpoint(config.llmBaseUrl));
    }

    static String resolveEndpoint(String baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.endsWith("/chat/completions")) {
            return base;
        }
        if (base.endsWith("/v1")) {
            return base + "/chat/completions";
        }
        return base + "/v1/chat/completions";
    }

    @Override
    public LlmResponse chat(LlmRequest request) {
        return chat(request, config.llmTimeoutMs);
    }

    @Override
    public LlmResponse chat(LlmRequest request, long timeoutMs) {
        if (config.llmBaseUrl.isBlank() || config.llmApiKey.isBlank() || config.llmModel.isBlank()) {
            throw new LlmException("LLM is not configured");
        }
        if (timeoutMs <= 0) {
            throw new LlmException(0, "timeout", providerName + " request timed out", null);
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new LlmException(0, "interrupted", providerName + " request interrupted", null);
        }
        long effectiveTimeoutMs = Math.max(1, Math.min(config.llmTimeoutMs, timeoutMs));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.llmModel);
        body.put("messages", serializeMessages(request.messages()));
        if (!request.tools().isEmpty()) {
            body.put("tools", serializeTools(request.tools()));
            body.put("tool_choice", request.toolChoice() == null ? "auto" : request.toolChoice());
        }
        if (request.responseFormat() != null && !request.responseFormat().isEmpty()) {
            body.put("response_format", request.responseFormat());
        }
        HttpRequest httpRequest = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofMillis(effectiveTimeoutMs))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + config.llmApiKey)
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body), StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> response = http.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                throw parseHttpError(status, response);
            }
            return parseResponse(response.body());
        } catch (HttpConnectTimeoutException e) {
            throw new LlmException(0, "connection_timeout", providerName + " connection timed out", e);
        } catch (HttpTimeoutException e) {
            throw new LlmException(0, "timeout", providerName + " request timed out", e);
        } catch (IOException e) {
            throw new LlmException(0, "network_error", providerName + " network error: " + sanitize(e.getMessage(), config.llmApiKey), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException(0, "interrupted", providerName + " request interrupted", e);
        }
    }

    private LlmException parseHttpError(int status, HttpResponse<String> response) {
        String raw = response.body() == null ? "" : response.body();
        String errorType = "";
        String errorCode = "";
        String detail = "";
        try {
            JsonNode root = Json.MAPPER.readTree(raw);
            if (root != null) {
                JsonNode err = root.path("error");
                if (err.isObject()) {
                    errorType = err.path("type").asText("");
                    errorCode = err.path("code").asText("");
                    detail = err.path("message").asText("");
                } else if (err.isTextual()) {
                    detail = err.asText();
                }
                if (detail.isBlank() && root.hasNonNull("message")) {
                    detail = root.get("message").asText("");
                }
            }
        } catch (IOException ignored) {
            detail = raw.trim();
        }
        if (detail.isBlank()) {
            detail = raw.trim();
        }
        detail = sanitize(detail, config.llmApiKey);
        if (detail.length() > 500) {
            detail = detail.substring(0, 500) + "...";
        }
        String code = errorCode.isBlank() ? defaultErrorCode(status) : errorCode;
        String retryAfter = response.headers().firstValue("retry-after").orElse("");
        StringBuilder message = new StringBuilder();
        message.append(providerName).append(" HTTP ").append(status)
                .append(" [").append(friendlyCategory(status)).append("]");
        if (!code.isBlank()) message.append(" code=").append(code);
        if (!errorType.isBlank()) message.append(" type=").append(errorType);
        if (!detail.isBlank()) message.append(": ").append(detail);
        if (!retryAfter.isBlank()) message.append(" (retry-after=").append(retryAfter).append(")");
        return new LlmException(status, code, message.toString(), null);
    }

    private static String friendlyCategory(int status) {
        if (status == 401) return "authentication failed";
        if (status == 402) return "free-plan tokens or quota exhausted";
        if (status == 403) return "permission or scope denied";
        if (status == 404) return "model or resource not found";
        if (status == 429) return "rate limit exceeded";
        if (status >= 500) return "provider server error";
        return "request failed";
    }

    private static String defaultErrorCode(int status) {
        if (status == 401) return "authentication_error";
        if (status == 402) return "tokens_exhausted";
        if (status == 403) return "permission_error";
        if (status == 404) return "model_not_found";
        if (status == 429) return "rate_limit_exceeded";
        if (status >= 500) return "provider_error";
        return "http_error";
    }

    private static String sanitize(String value, String apiKey) {
        if (value == null) return "";
        String out = value;
        if (apiKey != null && !apiKey.isBlank()) {
            out = out.replace(apiKey, "[REDACTED]");
        }
        out = out.replaceAll("(?i)Bearer\\s+\\S+", "Bearer [REDACTED]");
        out = out.replace('\n', ' ').replace('\r', ' ').strip();
        return out;
    }

    private static List<Map<String, Object>> serializeMessages(List<LlmMessage> messages) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (LlmMessage m : messages) {
            Map<String, Object> obj = new LinkedHashMap<>();
            obj.put("role", m.role());
            if (!m.toolCalls().isEmpty()) {
                obj.put("content", m.content() == null ? null : m.content());
                List<Map<String, Object>> calls = new ArrayList<>();
                for (LlmToolCall c : m.toolCalls()) {
                    Map<String, Object> call = new LinkedHashMap<>();
                    call.put("id", c.id());
                    call.put("type", "function");
                    Map<String, Object> fn = new LinkedHashMap<>();
                    fn.put("name", c.name());
                    fn.put("arguments", c.argumentsJson() == null ? "{}" : c.argumentsJson());
                    call.put("function", fn);
                    calls.add(call);
                }
                obj.put("tool_calls", calls);
            } else if ("tool".equals(m.role())) {
                obj.put("tool_call_id", m.toolCallId());
                obj.put("content", m.content() == null ? "" : m.content());
            } else {
                obj.put("content", m.content() == null ? "" : m.content());
            }
            out.add(obj);
        }
        return out;
    }

    private static List<Map<String, Object>> serializeTools(List<LlmTool> tools) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (LlmTool t : tools) {
            Map<String, Object> obj = new LinkedHashMap<>();
            obj.put("type", "function");
            Map<String, Object> fn = new LinkedHashMap<>();
            fn.put("name", t.name());
            fn.put("description", t.description());
            fn.put("parameters", t.parameters());
            obj.put("function", fn);
            out.add(obj);
        }
        return out;
    }

    private record RawToolCall(String id, String name, String argumentsJson) {}

    private LlmResponse parseResponse(String raw) {
        try {
            JsonNode root = Json.MAPPER.readTree(raw);
            if (root == null || !root.isObject()) {
                throw malformedResponse("LLM response is not a JSON object");
            }
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw malformedResponse("LLM response has no choices");
            }
            JsonNode choice = choices.get(0);
            if (choice == null || !choice.isObject()) {
                throw malformedResponse("LLM response choice is not an object");
            }
            String finishReason = parseFinishReason(choice.get("finish_reason"));
            JsonNode message = choice.path("message");
            if (message == null || !message.isObject()) {
                throw malformedResponse("LLM response message is not an object");
            }
            String content = extractContent(message.path("content"));
            List<LlmToolCall> calls = assignToolCallIds(parseToolCalls(message));
            LlmMessage msg = new LlmMessage("assistant", content, null, calls);
            JsonNode usageNode = root.path("usage");
            LlmUsage usage = new LlmUsage(
                    usageNode.has("prompt_tokens") ? usageNode.get("prompt_tokens").asInt() : null,
                    usageNode.has("completion_tokens") ? usageNode.get("completion_tokens").asInt() : null,
                    usageNode.has("total_tokens") ? usageNode.get("total_tokens").asInt() : null
            );
            return new LlmResponse(msg, usage, finishReason);
        } catch (IOException e) {
            throw new LlmException("Invalid LLM response JSON", e);
        }
    }

    private static String parseFinishReason(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw malformedResponse("LLM finish_reason must be a string or null");
        }
        return node.asText();
    }

    private List<RawToolCall> parseToolCalls(JsonNode message) {
        JsonNode toolCalls = message.path("tool_calls");
        if (toolCalls.isMissingNode() || toolCalls.isNull()) {
            return List.of();
        }
        if (!toolCalls.isArray()) {
            throw malformedResponse("LLM tool_calls must be an array");
        }
        List<RawToolCall> rawCalls = new ArrayList<>();
        Set<String> explicitIds = new HashSet<>();
        for (JsonNode tc : toolCalls) {
            if (tc == null || !tc.isObject()) {
                throw malformedResponse("LLM tool call entry must be an object");
            }
            String id = parseToolCallId(tc.get("id"));
            if (id != null && !explicitIds.add(id)) {
                throw malformedResponse("LLM response contains duplicate tool call IDs");
            }
            JsonNode fn = tc.path("function");
            if (fn == null || !fn.isObject()) {
                throw malformedResponse("LLM tool call function must be an object");
            }
            JsonNode nameNode = fn.get("name");
            if (nameNode == null || !nameNode.isTextual()) {
                throw malformedResponse("LLM tool call name must be a non-empty string");
            }
            String name = nameNode.asText().strip();
            if (name.isEmpty()) {
                throw malformedResponse("LLM tool call name must be a non-empty string");
            }
            rawCalls.add(new RawToolCall(id, name, parseToolArguments(fn.get("arguments"))));
        }
        return rawCalls;
    }

    private static String parseToolCallId(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw malformedResponse("LLM tool call id must be a string when present");
        }
        String id = node.asText();
        return id.isBlank() ? null : id;
    }

    private static String parseToolArguments(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return "{}";
        }
        if (node.isTextual()) {
            String args = node.asText();
            return args.isBlank() ? "{}" : args;
        }
        if (node.isObject() || node.isArray()) {
            return Json.write(node);
        }
        throw malformedResponse("LLM tool call arguments must be a string, object, array, or null");
    }

    private List<LlmToolCall> assignToolCallIds(List<RawToolCall> rawCalls) {
        Set<String> usedIds = new HashSet<>();
        for (RawToolCall raw : rawCalls) {
            if (raw.id() != null) {
                usedIds.add(raw.id());
            }
        }
        List<LlmToolCall> calls = new ArrayList<>(rawCalls.size());
        for (RawToolCall raw : rawCalls) {
            String id = raw.id();
            if (id == null) {
                do {
                    id = "call_synth_" + synthesizedCallSequence.incrementAndGet();
                } while (!usedIds.add(id));
            }
            calls.add(new LlmToolCall(id, raw.name(), raw.argumentsJson()));
        }
        return calls;
    }

    private static LlmException malformedResponse(String message) {
        return new LlmException(0, "malformed_response", message, null);
    }

    private static String extractContent(JsonNode contentNode) {
        if (contentNode == null || contentNode.isMissingNode() || contentNode.isNull()) return null;
        if (contentNode.isTextual()) return contentNode.asText();
        if (contentNode.isArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonNode part : contentNode) {
                if (part.isObject() && part.has("text")) {
                    sb.append(part.get("text").asText());
                } else if (part.isTextual()) {
                    sb.append(part.asText());
                }
            }
            return sb.toString();
        }
        return contentNode.toString();
    }
}
