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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
        if (config.llmBaseUrl.isBlank() || config.llmApiKey.isBlank() || config.llmModel.isBlank()) {
            throw new LlmException("LLM is not configured");
        }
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
                .timeout(Duration.ofMillis(config.llmTimeoutMs))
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

    private static LlmResponse parseResponse(String raw) {
        try {
            JsonNode root = Json.MAPPER.readTree(raw);
            if (root == null) {
                throw new LlmException("LLM response is empty");
            }
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw new LlmException("LLM response has no choices");
            }
            JsonNode message = choices.get(0).path("message");
            String content = extractContent(message.path("content"));
            List<LlmToolCall> calls = new ArrayList<>();
            JsonNode toolCalls = message.path("tool_calls");
            if (toolCalls.isArray()) {
                for (JsonNode tc : toolCalls) {
                    String id = tc.path("id").asText("");
                    JsonNode fn = tc.path("function");
                    String name = fn.path("name").asText("");
                    JsonNode argsNode = fn.path("arguments");
                    String args;
                    if (argsNode.isTextual()) {
                        args = argsNode.asText();
                    } else if (argsNode.isMissingNode() || argsNode.isNull()) {
                        args = "{}";
                    } else {
                        args = Json.write(argsNode);
                    }
                    if (args == null || args.isBlank()) {
                        args = "{}";
                    }
                    if (!name.isBlank()) {
                        calls.add(new LlmToolCall(id.isBlank() ? "call_" + calls.size() : id, name, args));
                    }
                }
            }
            LlmMessage msg = new LlmMessage("assistant", content, null, calls);
            JsonNode usageNode = root.path("usage");
            LlmUsage usage = new LlmUsage(
                    usageNode.has("prompt_tokens") ? usageNode.get("prompt_tokens").asInt() : null,
                    usageNode.has("completion_tokens") ? usageNode.get("completion_tokens").asInt() : null,
                    usageNode.has("total_tokens") ? usageNode.get("total_tokens").asInt() : null
            );
            return new LlmResponse(msg, usage);
        } catch (IOException e) {
            throw new LlmException("Invalid LLM response JSON", e);
        }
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
