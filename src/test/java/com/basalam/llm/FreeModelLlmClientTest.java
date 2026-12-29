package com.basalam.llm;

import com.basalam.config.AppConfig;
import com.basalam.config.DotEnv;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FreeModelLlmClientTest {
    private HttpServer server;
    private final List<RecordedRequest> requests = new ArrayList<>();
    private final AtomicInteger hits = new AtomicInteger();
    private final AtomicReference<String> responseBody = new AtomicReference<>("{}");
    private volatile int status = 200;
    private volatile long delayMs = 0;

    record RecordedRequest(String method, String path, String auth, String contentType, String body) {}

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", (HttpExchange exchange) -> {
            hits.incrementAndGet();
            String body;
            try (InputStream in = exchange.getRequestBody()) {
                body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            synchronized (requests) {
                requests.add(new RecordedRequest(
                        exchange.getRequestMethod(),
                        exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("Authorization"),
                        exchange.getRequestHeaders().getFirst("Content-Type"),
                        body));
            }
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] bytes = responseBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            try {
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            } catch (IOException ignored) {
                // Client may have timed out and closed the connection.
            } finally {
                exchange.close();
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private AppConfig config(String key) {
        return new AppConfig.Builder()
                .llmProvider("freemodel")
                .llmBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1")
                .llmApiKey(key)
                .llmModel("glm-5.3-flash")
                .llmTimeoutMs(2000)
                .httpConnectTimeoutMs(500)
                .build();
    }

    private LlmTool searchTool() {
        return new LlmTool("search_products", "Search Persian catalog",
                Map.of("type", "object",
                        "properties", Map.of("q", Map.of("type", "string")),
                        "required", List.of("q"),
                        "additionalProperties", false));
    }

    @Test
    void providerSelectionUsesFreeModelDefaultsFromConfiguration() {
        AppConfig cfg = AppConfig.fromEnv(Map.of(
                "LLM_PROVIDER", "freemodel",
                "FREEMODEL_API_KEY", "fm_test_key_123"
        ));

        assertEquals("freemodel", cfg.llmProvider);
        assertEquals("https://freemodel.in/v1", cfg.llmBaseUrl);
        assertEquals("glm-5.3-flash", cfg.llmModel);
        assertEquals("fm_test_key_123", cfg.llmApiKey);
        assertTrue(cfg.llmConfigured());
        assertTrue(cfg.missingLlmVariables().isEmpty());

        LlmClient client = LlmProviders.create(cfg);
        assertInstanceOf(FreeModelLlmClient.class, client);
        assertEquals("https://freemodel.in/v1", FreeModelLlmClient.DEFAULT_BASE_URL);
        assertEquals("glm-5.3-flash", FreeModelLlmClient.DEFAULT_MODEL);
        assertEquals("https://freemodel.in/v1/chat/completions", FreeModelLlmClient.chatCompletionsUrl(cfg.llmBaseUrl));
        assertEquals("https://freemodel.in/v1/models", FreeModelLlmClient.modelsUrl(cfg.llmBaseUrl));
        assertEquals(FreeModelLlmClient.DEFAULT_CHAT_COMPLETIONS_URL,
                FreeModelLlmClient.chatCompletionsUrl(FreeModelLlmClient.DEFAULT_BASE_URL));
        assertEquals(FreeModelLlmClient.DEFAULT_MODELS_URL,
                FreeModelLlmClient.modelsUrl(FreeModelLlmClient.DEFAULT_BASE_URL));
    }

    @Test
    void providerSelectionSupportsCompatibleProvidersAndRejectsUnknown() {
        AppConfig generic = AppConfig.fromEnv(Map.of(
                "LLM_PROVIDER", "openai-compatible",
                "LLM_BASE_URL", "https://example.test/v1/",
                "LLM_API_KEY", "generic-key",
                "LLM_MODEL", "generic-model"
        ));
        assertEquals("https://example.test/v1", generic.llmBaseUrl);
        assertEquals("generic-key", generic.llmApiKey);
        assertEquals("generic-model", generic.llmModel);
        LlmClient genericClient = LlmProviders.create(generic);
        assertInstanceOf(OpenAiCompatibleLlmClient.class, genericClient);
        assertFalse(genericClient instanceof FreeModelLlmClient);

        AppConfig unknown = AppConfig.fromEnv(Map.of("LLM_PROVIDER", "openrouter", "FREEMODEL_API_KEY", "fm_x"));
        LlmException error = assertThrows(LlmException.class, () -> LlmProviders.create(unknown));
        assertTrue(error.getMessage().contains("Unsupported LLM provider"));
    }

    @Test
    void existingAgentConfigurationVariablesArePreserved() {
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("LLM_PROVIDER", "freemodel");
        vars.put("FREEMODEL_API_KEY", "fm_key");
        vars.put("BASALAM_ACCESS_TOKEN", "basalam-access");
        vars.put("BASALAM_REFRESH_TOKEN", "basalam-refresh");
        vars.put("CHECKOUT_MODE", "mock");
        vars.put("MAX_LLM_ROUNDS", "4");
        vars.put("MAX_UNIQUE_PRODUCTS", "80");
        vars.put("COMPACT_RECORDS_LIMIT", "15");
        vars.put("MAX_DETAIL_FETCHES", "4");
        vars.put("MAX_RECOMMENDATIONS", "2");
        vars.put("PORT", "9090");
        vars.put("BASALAM_PRICE_UNIT", "TOMAN");
        AppConfig cfg = AppConfig.fromEnv(vars);
        assertEquals("basalam-access", cfg.basalamToken);
        assertEquals("basalam-refresh", cfg.basalamRefreshToken);
        assertTrue(cfg.mockMode());
        assertEquals(4, cfg.maxLlmRounds);
        assertEquals(80, cfg.maxUniqueProducts);
        assertEquals(15, cfg.compactRecordsLimit);
        assertEquals(4, cfg.maxDetailFetches);
        assertEquals(2, cfg.maxRecommendations);
        assertEquals(9090, cfg.port);
        assertEquals("TOMAN", cfg.priceUnit.name());
        assertTrue(cfg.missingLlmVariables().isEmpty());
    }

    @Test
    void dotEnvParsesValuesAndIgnoresComments() {
        Map<String, String> parsed = DotEnv.parse(List.of(
                "# comment",
                "",
                "LLM_PROVIDER=freemodel",
                "export FREEMODEL_API_KEY='fm_quoted'",
                "FREEMODEL_MODEL=\"glm-5.3-flash\"",
                "BROKEN_LINE"
        ));
        assertEquals("freemodel", parsed.get("LLM_PROVIDER"));
        assertEquals("fm_quoted", parsed.get("FREEMODEL_API_KEY"));
        assertEquals("glm-5.3-flash", parsed.get("FREEMODEL_MODEL"));
        assertNull(parsed.get("BROKEN_LINE"));
    }

    @Test
    void constructsFreeModelChatCompletionsRequestWithBearerAuth() {
        responseBody.set("""
                {"choices":[{"message":{"role":"assistant","content":"تمام شد"}}],
                 "usage":{"prompt_tokens":5,"completion_tokens":2,"total_tokens":7}}
                """);
        String key = "fm_secret_test_key";
        LlmClient client = LlmProviders.create(config(key));
        List<LlmToolCall> calls = List.of(new LlmToolCall("call_1", "search_products", "{\"q\":\"هدیه\"}"));
        LlmRequest request = new LlmRequest(
                List.of(
                        LlmMessage.system("You are a Persian shopping assistant."),
                        LlmMessage.user("هدیه با ۵۰۰ هزار تومان"),
                        LlmMessage.assistantToolCalls(null, calls),
                        LlmMessage.tool("call_1", "{\"products\":[]}")),
                List.of(searchTool()),
                Map.of("type", "json_object"),
                "auto");

        LlmResponse response = client.chat(request);

        assertEquals(1, requests.size());
        RecordedRequest req = requests.get(0);
        assertEquals("POST", req.method());
        assertEquals("/v1/chat/completions", req.path());
        assertEquals("Bearer " + key, req.auth());
        assertTrue(req.contentType().startsWith("application/json"));
        assertFalse(req.body().contains(key));

        JsonNode body = Json.parse(req.body());
        assertEquals("glm-5.3-flash", body.get("model").asText());
        assertEquals("auto", body.get("tool_choice").asText());
        assertEquals("json_object", body.get("response_format").get("type").asText());
        assertEquals("function", body.get("tools").get(0).get("type").asText());
        assertEquals("search_products", body.get("tools").get(0).get("function").get("name").asText());
        assertEquals("object", body.get("tools").get(0).get("function").get("parameters").get("type").asText());

        JsonNode messages = body.get("messages");
        assertEquals(4, messages.size());
        assertEquals("system", messages.get(0).get("role").asText());
        assertEquals("user", messages.get(1).get("role").asText());
        JsonNode assistant = messages.get(2);
        assertEquals("assistant", assistant.get("role").asText());
        assertTrue(assistant.get("content").isNull());
        assertEquals("call_1", assistant.get("tool_calls").get(0).get("id").asText());
        assertEquals("search_products", assistant.get("tool_calls").get(0).get("function").get("name").asText());
        assertEquals("{\"q\":\"هدیه\"}", assistant.get("tool_calls").get(0).get("function").get("arguments").asText());
        JsonNode tool = messages.get(3);
        assertEquals("tool", tool.get("role").asText());
        assertEquals("call_1", tool.get("tool_call_id").asText());
        assertEquals("{\"products\":[]}", tool.get("content").asText());

        assertEquals("تمام شد", response.message().content());
        assertEquals(7, response.usage().totalTokens());
    }

    @Test
    void parsesStructuredJsonContentResponse() {
        responseBody.set("""
                {"choices":[{"message":{"role":"assistant","content":"{\\"result\\":\\"ok\\",\\"count\\":2}"}}],
                 "usage":{"prompt_tokens":11,"completion_tokens":7,"total_tokens":18}}
                """);
        LlmResponse response = LlmProviders.create(config("fm_key"))
                .chat(new LlmRequest(List.of(LlmMessage.user("Return JSON")), List.of(),
                        Map.of("type", "json_object")));
        JsonNode parsed = Json.parse(response.message().content());
        assertEquals("ok", parsed.get("result").asText());
        assertEquals(2, parsed.get("count").asInt());
        assertEquals(11, response.usage().promptTokens());
        assertEquals(7, response.usage().completionTokens());
        assertEquals(18, response.usage().totalTokens());
        JsonNode body = Json.parse(requests.get(0).body());
        assertEquals("json_object", body.get("response_format").get("type").asText());
        assertFalse(body.has("tools"));
    }

    @Test
    void parsesMultipleToolCallsWithExactIdsAndArguments() {
        responseBody.set("""
                {"choices":[{"finish_reason":"tool_calls","message":{
                  "role":"assistant","content":null,"tool_calls":[
                    {"id":"call_a","type":"function","function":{"name":"search_products","arguments":"{\\"q\\":\\"هدیه\\"}"}},
                    {"id":"call_b","type":"function","function":{"name":"list_categories","arguments":{}}}
                  ]}}],
                 "usage":{"prompt_tokens":20,"completion_tokens":10,"total_tokens":30}}
                """);
        LlmResponse response = LlmProviders.create(config("fm_key"))
                .chat(new LlmRequest(List.of(LlmMessage.user("هدیه")), List.of(searchTool())));

        assertNull(response.message().content());
        assertEquals("tool_calls", response.finishReason());
        assertEquals(2, response.message().toolCalls().size());
        LlmToolCall first = response.message().toolCalls().get(0);
        LlmToolCall second = response.message().toolCalls().get(1);
        assertEquals("call_a", first.id());
        assertEquals("search_products", first.name());
        assertEquals("{\"q\":\"هدیه\"}", first.argumentsJson());
        assertEquals("call_b", second.id());
        assertEquals("list_categories", second.name());
        assertEquals("{}", second.argumentsJson());
        assertEquals(30, response.usage().totalTokens());
    }

    @Test
    void mapsProviderErrorsByStatusAndNeverLeaksKeyOrRetries() {
        String secret = "fm_super_secret_key";
        Map<Integer, String[]> cases = new LinkedHashMap<>();
        cases.put(401, new String[]{"invalid_api_key", "authentication failed"});
        cases.put(402, new String[]{"tokens_exhausted", "free-plan tokens"});
        cases.put(403, new String[]{"insufficient_scope", "permission or scope"});
        cases.put(404, new String[]{"model_not_found", "not found"});
        cases.put(429, new String[]{"rate_limit_exceeded", "rate limit"});
        cases.put(500, new String[]{"internal_error", "provider server error"});
        cases.put(502, new String[]{"upstream_malformed", "provider server error"});
        cases.put(503, new String[]{"free_tokens_paused", "provider server error"});

        for (Map.Entry<Integer, String[]> entry : cases.entrySet()) {
            int code = entry.getKey();
            requests.clear();
            hits.set(0);
            status = code;
            responseBody.set("{\"error\":{\"message\":\"failure for " + secret + "\",\"type\":\"api_error\",\"code\":\""
                    + entry.getValue()[0] + "\"}}");
            LlmClient client = LlmProviders.create(config(secret));

            LlmException error = assertThrows(LlmException.class,
                    () -> client.chat(new LlmRequest(List.of(LlmMessage.user("hi")), List.of())));

            assertEquals(code, error.statusCode());
            assertEquals(entry.getValue()[0], error.errorCode());
            assertTrue(error.getMessage().contains(entry.getValue()[1]), error.getMessage());
            assertTrue(error.getMessage().contains(entry.getValue()[0]), error.getMessage());
            assertFalse(error.getMessage().contains(secret));
            assertTrue(error.getMessage().contains("[REDACTED]"));
            assertEquals(1, hits.get(), "LLM request must not be retried automatically");
            assertEquals(1, requests.size());
            JsonNode sent = Json.parse(requests.get(0).body());
            assertEquals("glm-5.3-flash", sent.get("model").asText(), "model must not be silently switched");
            assertEquals("Bearer " + secret, requests.get(0).auth());
        }
    }

    @Test
    void parsesNonJsonErrorBodyWithoutLeakingSecrets() {
        status = 502;
        responseBody.set("upstream failure with fm_secret_tail");
        LlmClient client = LlmProviders.create(config("fm_secret_tail"));
        LlmException error = assertThrows(LlmException.class,
                () -> client.chat(new LlmRequest(List.of(LlmMessage.user("hi")), List.of())));
        assertEquals(502, error.statusCode());
        assertEquals("provider_error", error.errorCode());
        assertTrue(error.getMessage().contains("upstream failure"));
        assertFalse(error.getMessage().contains("fm_secret_tail"));
    }

    @Test
    void timeoutIsReportedOnceWithoutRetry() {
        delayMs = 1200;
        status = 200;
        AppConfig cfg = new AppConfig.Builder()
                .llmProvider("freemodel")
                .llmBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1")
                .llmApiKey("fm_key")
                .llmModel("glm-5.3-flash")
                .llmTimeoutMs(200)
                .httpConnectTimeoutMs(500)
                .build();
        LlmClient client = LlmProviders.create(cfg);
        LlmException error = assertThrows(LlmException.class,
                () -> client.chat(new LlmRequest(List.of(LlmMessage.user("hi")), List.of())));
        assertEquals(0, error.statusCode());
        assertTrue("timeout".equals(error.errorCode()) || "connection_timeout".equals(error.errorCode()));
        assertTrue(error.getMessage().toLowerCase().contains("timed out"));
        assertEquals(1, hits.get());
    }

    @Test
    void missingApiKeyFailsWithoutNetwork() {
        AppConfig cfg = AppConfig.fromEnv(Map.of("LLM_PROVIDER", "freemodel"));
        assertFalse(cfg.llmConfigured());
        assertEquals(List.of("FREEMODEL_API_KEY"), cfg.missingLlmVariables());
        LlmClient client = LlmProviders.create(cfg);
        LlmException error = assertThrows(LlmException.class,
                () -> client.chat(new LlmRequest(List.of(LlmMessage.user("hi")), List.of())));
        assertTrue(error.getMessage().contains("not configured"));
        assertEquals(0, hits.get());
    }

    @Test
    void resolvesFreeModelEndpointAndModelsUrlVariants() {
        assertEquals("https://freemodel.in/v1/chat/completions",
                FreeModelLlmClient.chatCompletionsUrl("https://freemodel.in/v1"));
        assertEquals("https://freemodel.in/v1/chat/completions",
                FreeModelLlmClient.chatCompletionsUrl("https://freemodel.in/v1/"));
        assertEquals("https://freemodel.in/v1/chat/completions",
                FreeModelLlmClient.chatCompletionsUrl("https://freemodel.in/v1/chat/completions"));
        assertEquals("https://freemodel.in/v1/models",
                FreeModelLlmClient.modelsUrl("https://freemodel.in/v1"));
        assertEquals("https://freemodel.in/v1/models",
                FreeModelLlmClient.modelsUrl("https://freemodel.in/v1/"));
        assertEquals("https://freemodel.in/v1/models",
                FreeModelLlmClient.modelsUrl("https://freemodel.in/v1/chat/completions"));
        assertEquals("https://freemodel.in/v1/models",
                FreeModelLlmClient.modelsUrl("https://freemodel.in/v1/models"));
        assertNotNull(FreeModelLlmClient.DEFAULT_CHAT_COMPLETIONS_URL);
    }
}
