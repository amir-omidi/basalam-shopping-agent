package com.basalam.llm;

import com.basalam.config.AppConfig;
import com.basalam.config.PriceUnit;
import com.basalam.support.FakeLlmClient;
import com.basalam.support.TestData;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LlmClientTest {
    private HttpServer server;
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<String> requestPath = new AtomicReference<>();
    private final AtomicReference<String> authHeader = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String responseBody = "{}";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", (HttpExchange exchange) -> {
            requestPath.set(exchange.getRequestURI().getPath());
            authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            try (InputStream in = exchange.getRequestBody()) {
                requestBody.set(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private AppConfig config(String baseUrl, String key) {
        return TestData.config()
                .llmBaseUrl(baseUrl)
                .llmApiKey(key)
                .llmModel("test-model")
                .llmTimeoutMs(2000)
                .build();
    }

    private static String fixture() {
        try (InputStream in = LlmClientTest.class.getResourceAsStream("/fixtures/llm_tool_call_response.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private AppConfig localConfig() {
        return config("http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "test-llm-key");
    }

    private LlmResponse chat(String responseJson) {
        return chat(responseJson, new OpenAiCompatibleLlmClient(localConfig()));
    }

    private LlmResponse chat(String responseJson, LlmClient client) {
        responseBody = responseJson;
        return client.chat(new LlmRequest(List.of(LlmMessage.user("سلام")), List.of()));
    }

    private LlmException chatError(String responseJson) {
        return assertThrows(LlmException.class, () -> chat(responseJson));
    }

    @Test
    void sendsOpenAiCompatibleToolCallingRequestAndParsesResponse() {
        responseBody = fixture();
        AppConfig cfg = config("http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "secret-llm-key");
        LlmClient client = new OpenAiCompatibleLlmClient(cfg);
        LlmTool tool = new LlmTool("search_products", "Search Persian catalog",
                Map.of("type", "object",
                        "properties", Map.of("q", Map.of("type", "string")),
                        "required", List.of("q")));

        LlmResponse response = client.chat(new LlmRequest(
                List.of(LlmMessage.system("You are a Persian shopping assistant."),
                        LlmMessage.user("هدیه با ۵۰۰ هزار تومان")),
                List.of(tool)));

        assertEquals("/v1/chat/completions", requestPath.get());
        assertEquals("Bearer secret-llm-key", authHeader.get());
        JsonNode body = Json.parse(requestBody.get());
        assertEquals("test-model", body.get("model").asText());
        assertEquals("auto", body.get("tool_choice").asText());
        assertEquals("system", body.get("messages").get(0).get("role").asText());
        assertEquals("user", body.get("messages").get(1).get("role").asText());
        assertEquals("search_products", body.get("tools").get(0).get("function").get("name").asText());
        assertEquals("function", body.get("tools").get(0).get("type").asText());
        // API key must only be in the Authorization header, never in the body/messages.
        assertFalse(requestBody.get().contains("secret-llm-key"));

        assertEquals(1, response.message().toolCalls().size());
        LlmToolCall call = response.message().toolCalls().get(0);
        assertEquals("call_1", call.id());
        assertEquals("search_products", call.name());
        assertTrue(call.argumentsJson().contains("هدیه"));
        assertEquals("tool_calls", response.finishReason());
        assertEquals(120, response.usage().totalTokens());
        assertEquals(100, response.usage().promptTokens());
    }

    @Test
    void serializesToolResultMessagesAndAssistantToolCalls() {
        responseBody = """
                {"choices":[{"message":{"role":"assistant","content":"تمام شد"}}],
                 "usage":{"prompt_tokens":5,"completion_tokens":2,"total_tokens":7}}
                """;
        AppConfig cfg = config("http://127.0.0.1:" + server.getAddress().getPort(), "key");
        LlmClient client = new OpenAiCompatibleLlmClient(cfg);
        List<LlmToolCall> calls = List.of(new LlmToolCall("c1", "search_products", "{\"q\":\"هدیه\"}"));
        client.chat(new LlmRequest(
                List.of(
                        LlmMessage.user("سلام"),
                        LlmMessage.assistantToolCalls(null, calls),
                        LlmMessage.tool("c1", "{\"products\":[]}")),
                List.of()));

        JsonNode body = Json.parse(requestBody.get());
        assertFalse(body.has("tools"));
        JsonNode assistant = body.get("messages").get(1);
        assertEquals("assistant", assistant.get("role").asText());
        assertEquals("function", assistant.get("tool_calls").get(0).get("type").asText());
        assertEquals("search_products", assistant.get("tool_calls").get(0).get("function").get("name").asText());
        assertEquals("{\"q\":\"هدیه\"}", assistant.get("tool_calls").get(0).get("function").get("arguments").asText());
        JsonNode tool = body.get("messages").get(2);
        assertEquals("tool", tool.get("role").asText());
        assertEquals("c1", tool.get("tool_call_id").asText());
        assertEquals("{\"products\":[]}", tool.get("content").asText());
    }

    @Test
    void resolvesEndpointVariants() {
        assertEquals("http://host/v1/chat/completions", OpenAiCompatibleLlmClient.resolveEndpoint("http://host"));
        assertEquals("http://host/v1/chat/completions", OpenAiCompatibleLlmClient.resolveEndpoint("http://host/"));
        assertEquals("http://host/v1/chat/completions", OpenAiCompatibleLlmClient.resolveEndpoint("http://host/v1"));
        assertEquals("http://host/v1/chat/completions", OpenAiCompatibleLlmClient.resolveEndpoint("http://host/v1/"));
        assertEquals("http://host/v1/chat/completions", OpenAiCompatibleLlmClient.resolveEndpoint("http://host/v1/chat/completions"));
    }

    @Test
    void missingConfigurationFailsWithoutNetwork() {
        AppConfig cfg = config("", "");
        LlmClient client = new OpenAiCompatibleLlmClient(cfg);
        LlmException error = assertThrows(LlmException.class,
                () -> client.chat(new LlmRequest(List.of(LlmMessage.user("hi")), List.of())));
        assertTrue(error.getMessage().contains("not configured"));
    }

    @Test
    void httpErrorDoesNotLeakApiKey() {
        status = 401;
        responseBody = "{\"error\":\"unauthorized\"}";
        AppConfig cfg = config("http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "super-secret-key");
        LlmClient client = new OpenAiCompatibleLlmClient(cfg);
        LlmException error = assertThrows(LlmException.class,
                () -> client.chat(new LlmRequest(List.of(LlmMessage.user("hi")), List.of())));
        assertEquals(401, error.statusCode());
        assertNotNull(error.getMessage());
        assertFalse(error.getMessage().contains("super-secret-key"));
    }

    @Test
    void parsesTextOnlyResponse() {
        responseBody = """
                {"choices":[{"message":{"role":"assistant","content":"سلام!"}}]}
                """;
        AppConfig cfg = config("http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "key");
        LlmResponse response = new OpenAiCompatibleLlmClient(cfg)
                .chat(new LlmRequest(List.of(LlmMessage.user("سلام")), List.of()));
        assertEquals("سلام!", response.message().content());
        assertTrue(response.message().toolCalls().isEmpty());
        assertNull(response.finishReason());
        assertEquals(0, response.usage().totalTokens());
    }

    @Test
    void twoArgLlmResponseConstructorDefaultsFinishReasonToNull() {
        LlmResponse response = new LlmResponse(LlmMessage.assistant("ok"), null);
        assertEquals("ok", response.message().content());
        assertNull(response.finishReason());
        assertEquals(0, response.usage().totalTokens());
    }

    @Test
    void parsesAndNormalizesFinishReasonValues() {
        for (String reason : List.of("stop", "tool_calls", "length", "content_filter", "provider_specific_reason")) {
            LlmResponse response = chat("""
                    {"choices":[{"finish_reason":"%s","message":{"role":"assistant","content":"ok"}}]}
                    """.formatted(reason));
            assertEquals(reason, response.finishReason());
        }

        assertNull(chat("""
                {"choices":[{"message":{"role":"assistant","content":"ok"}}]}
                """).finishReason());
        assertNull(chat("""
                {"choices":[{"finish_reason":null,"message":{"role":"assistant","content":"ok"}}]}
                """).finishReason());
        assertNull(chat("""
                {"choices":[{"finish_reason":"   ","message":{"role":"assistant","content":"ok"}}]}
                """).finishReason());

        LlmException error = chatError("""
                {"choices":[{"finish_reason":42,"message":{"role":"assistant","content":"ok"}}]}
                """);
        assertEquals("malformed_response", error.errorCode());
        assertTrue(error.getMessage().contains("finish_reason"));
    }

    @Test
    void preservesProviderToolCallIdsAndSynthesizesUniqueMissingIds() {
        String body = """
                {"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,"tool_calls":[
                  {"id":"call_a","type":"function","function":{"name":"search_products","arguments":"{\\"q\\":\\"هدیه\\"}"}},
                  {"type":"function","function":{"name":"list_categories","arguments":{}}},
                  {"id":"   ","type":"function","function":{"name":"get_product_details","arguments":"{\\"product_id\\":1}"}},
                  {"id":null,"type":"function","function":{"name":"list_categories"}}
                ]}}]}
                """;
        LlmClient client = new OpenAiCompatibleLlmClient(localConfig());
        LlmResponse first = chat(body, client);
        LlmResponse second = chat(body, client);

        assertEquals(4, first.message().toolCalls().size());
        LlmToolCall providerCall = first.message().toolCalls().get(0);
        assertEquals("call_a", providerCall.id());
        assertEquals("search_products", providerCall.name());
        assertEquals("{\"q\":\"هدیه\"}", providerCall.argumentsJson());
        assertEquals("tool_calls", first.finishReason());

        List<String> ids = new java.util.ArrayList<>();
        for (LlmToolCall call : first.message().toolCalls()) {
            assertNotNull(call.id());
            assertFalse(call.id().isBlank());
            ids.add(call.id());
        }
        assertEquals(4, ids.stream().distinct().count());

        String synthesizedFirst = first.message().toolCalls().get(1).id();
        String synthesizedSecondRound = second.message().toolCalls().get(1).id();
        assertFalse(synthesizedFirst.equals(synthesizedSecondRound));
    }

    @Test
    void rejectsDuplicateOrInvalidToolCallIds() {
        LlmException duplicate = chatError("""
                {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
                  {"id":"call_dup","type":"function","function":{"name":"search_products","arguments":"{}"}},
                  {"id":"call_dup","type":"function","function":{"name":"list_categories","arguments":"{}"}}
                ]}}]}
                """);
        assertEquals("malformed_response", duplicate.errorCode());
        assertTrue(duplicate.getMessage().contains("duplicate"));

        LlmException nonTextual = chatError("""
                {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
                  {"id":123,"type":"function","function":{"name":"search_products","arguments":"{}"}}
                ]}}]}
                """);
        assertEquals("malformed_response", nonTextual.errorCode());
        assertTrue(nonTextual.getMessage().contains("id"));
    }

    @Test
    void rejectsMalformedToolCallEntriesAndNames() {
        List<String> malformed = List.of(
                """
                {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":{}}}]}
                """,
                """
                {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":["not-an-object"]}}]}
                """,
                """
                {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
                  {"id":"c1","type":"function","function":[]}
                ]}}]}
                """,
                """
                {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
                  {"id":"c1","type":"function","function":{"arguments":"{}"}}
                ]}}]}
                """,
                """
                {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
                  {"id":"c1","type":"function","function":{"name":"   ","arguments":"{}"}}
                ]}}]}
                """
        );
        for (String body : malformed) {
            LlmException error = chatError(body);
            assertEquals("malformed_response", error.errorCode());
            assertFalse(error.getMessage().isBlank());
        }
    }

    @Test
    void parsesSupportedToolCallArgumentsAndPreservesMalformedJsonString() {
        LlmResponse response = chat("""
                {"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,"tool_calls":[
                  {"id":"c1","type":"function","function":{"name":"search_products","arguments":"{\\"q\\":\\"هدیه\\"}"}},
                  {"id":"c2","type":"function","function":{"name":"list_categories","arguments":{}}},
                  {"id":"c3","type":"function","function":{"name":"list_categories","arguments":[1,2]}},
                  {"id":"c4","type":"function","function":{"name":"list_categories"}},
                  {"id":"c5","type":"function","function":{"name":"list_categories","arguments":null}},
                  {"id":"c6","type":"function","function":{"name":"list_categories","arguments":"   "}},
                  {"id":"c7","type":"function","function":{"name":"search_products","arguments":"not-json"}}
                ]}}]}
                """);

        List<LlmToolCall> calls = response.message().toolCalls();
        assertEquals(7, calls.size());
        assertEquals("{\"q\":\"هدیه\"}", calls.get(0).argumentsJson());
        assertEquals("{}", calls.get(1).argumentsJson());
        assertEquals("[1,2]", calls.get(2).argumentsJson());
        assertEquals("{}", calls.get(3).argumentsJson());
        assertEquals("{}", calls.get(4).argumentsJson());
        assertEquals("{}", calls.get(5).argumentsJson());
        assertEquals("not-json", calls.get(6).argumentsJson());
    }

    @Test
    void rejectsUnsupportedToolCallArgumentShapesAndMalformedEnvelopes() {
        for (String arguments : List.of("42", "true")) {
            LlmException error = chatError("""
                    {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
                      {"id":"c1","type":"function","function":{"name":"search_products","arguments":%s}}
                    ]}}]}
                    """.formatted(arguments));
            assertEquals("malformed_response", error.errorCode());
            assertTrue(error.getMessage().contains("arguments"));
        }

        for (String body : List.of(
                "[]",
                "{\"choices\":[]}",
                "{\"choices\":[\"not-an-object\"]}",
                "{\"choices\":[{\"message\":[]}]}"
        )) {
            LlmException error = chatError(body);
            assertEquals("malformed_response", error.errorCode());
            assertFalse(error.getMessage().isBlank());
            assertFalse(error.getMessage().contains("test-llm-key"));
        }
    }
}
