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
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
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
        assertEquals(0, response.usage().totalTokens());
    }
}
