package com.basalam.llm;

import com.basalam.config.AppConfig;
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dedicated FreeModel tool-calling integration test using a mocked OpenAI-compatible HTTP server.
 * Exercises four consecutive LLM rounds with parallel tool calls, tool_call_id matching,
 * complete history preservation, and structured JSON output.
 */
class FreeModelToolCallingIntegrationTest {
    private HttpServer server;
    private final Deque<String> scriptedResponses = new ArrayDeque<>();
    private final List<String> capturedRequests = new CopyOnWriteArrayList<>();
    private final List<String> capturedPaths = new CopyOnWriteArrayList<>();
    private final List<String> capturedAuth = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", (HttpExchange exchange) -> {
            String body;
            try (InputStream in = exchange.getRequestBody()) {
                body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            capturedRequests.add(body);
            capturedPaths.add(exchange.getRequestURI().getPath());
            capturedAuth.add(exchange.getRequestHeaders().getFirst("Authorization"));
            String next;
            synchronized (scriptedResponses) {
                next = scriptedResponses.isEmpty() ? "{}" : scriptedResponses.removeFirst();
            }
            byte[] bytes = next.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private void enqueue(String response) {
        scriptedResponses.addLast(response);
    }

    @Test
    void supportsConsecutiveToolCallingRoundsAndPreservesFullHistory() {
        enqueue("""
                {"choices":[{"finish_reason":"tool_calls","message":{
                  "role":"assistant","content":null,"tool_calls":[
                    {"id":"call_search_1","type":"function","function":{"name":"search_products","arguments":"{\\"q\\":\\"هدیه\\",\\"rows\\":12}"}},
                    {"id":"call_search_2","type":"function","function":{"name":"search_products","arguments":"{\\"q\\":\\"کادو\\",\\"rows\\":12}"}}
                  ]}}],
                 "usage":{"prompt_tokens":50,"completion_tokens":20,"total_tokens":70}}
                """);
        enqueue("""
                {"choices":[{"finish_reason":"tool_calls","message":{
                  "role":"assistant","content":null,"tool_calls":[
                    {"id":"call_detail_3","type":"function","function":{"name":"get_product_details","arguments":"{\\"product_id\\":1}"}}
                  ]}}],
                 "usage":{"prompt_tokens":70,"completion_tokens":15,"total_tokens":85}}
                """);
        enqueue("""
                {"choices":[{"finish_reason":"tool_calls","message":{
                  "role":"assistant","content":null,"tool_calls":[
                    {"id":"call_recommend_4","type":"function","function":{"name":"recommend","arguments":"{\\"products\\":[{\\"product_id\\":1,\\"reason\\":\\"هدیه مناسب\\"}]}"}}
                  ]}}],
                 "usage":{"prompt_tokens":90,"completion_tokens":25,"total_tokens":115}}
                """);
        enqueue("""
                {"choices":[{"finish_reason":"stop","message":{
                  "role":"assistant","content":"{\\"ok\\":true,\\"recommended\\":1}"}}],
                 "usage":{"prompt_tokens":100,"completion_tokens":10,"total_tokens":110}}
                """);

        String key = "fm_integration_key";
        AppConfig cfg = new AppConfig.Builder()
                .llmProvider("freemodel")
                .llmBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1")
                .llmApiKey(key)
                .llmModel("glm-5.3-flash")
                .llmTimeoutMs(2000)
                .httpConnectTimeoutMs(500)
                .build();
        LlmClient client = LlmProviders.create(cfg);

        List<LlmTool> tools = List.of(
                new LlmTool("search_products", "Search products",
                        Map.of("type", "object", "properties", Map.of("q", Map.of("type", "string"),
                                "rows", Map.of("type", "integer")), "required", List.of("q"))),
                new LlmTool("get_product_details", "Get product details",
                        Map.of("type", "object", "properties", Map.of("product_id", Map.of("type", "integer")),
                                "required", List.of("product_id"))),
                new LlmTool("recommend", "Recommend products",
                        Map.of("type", "object", "properties", Map.of("products", Map.of("type", "array")),
                                "required", List.of("products"))));

        List<LlmMessage> history = new ArrayList<>();
        history.add(LlmMessage.system("You are a Persian shopping assistant."));
        history.add(LlmMessage.user("خرید هدیه مادر با ۵۰۰ هزار تومان"));

        // Round 1: parallel tool calls.
        LlmResponse r1 = client.chat(new LlmRequest(new ArrayList<>(history), tools));
        assertEquals(2, r1.message().toolCalls().size());
        assertEquals("tool_calls", r1.finishReason());
        assertEquals(70, r1.usage().totalTokens());
        history.add(r1.message());
        history.add(LlmMessage.tool("call_search_1", "{\"products\":[{\"id\":1,\"title\":\"گل\"}]}"));
        history.add(LlmMessage.tool("call_search_2", "{\"products\":[]}"));

        // Round 2: second consecutive tool-calling round.
        LlmResponse r2 = client.chat(new LlmRequest(new ArrayList<>(history), tools));
        assertEquals(1, r2.message().toolCalls().size());
        assertEquals("call_detail_3", r2.message().toolCalls().get(0).id());
        history.add(r2.message());
        history.add(LlmMessage.tool("call_detail_3", "{\"id\":1,\"description\":\"گل طبیعی\"}"));

        // Round 3: structured JSON arguments in the tool call.
        LlmResponse r3 = client.chat(new LlmRequest(new ArrayList<>(history), tools));
        LlmToolCall recommendCall = r3.message().toolCalls().get(0);
        assertEquals("call_recommend_4", recommendCall.id());
        JsonNode recommendArgs = Json.parse(recommendCall.argumentsJson());
        assertEquals(1, recommendArgs.get("products").get(0).get("product_id").asInt());
        assertEquals("هدیه مناسب", recommendArgs.get("products").get(0).get("reason").asText());
        history.add(r3.message());
        history.add(LlmMessage.tool("call_recommend_4", "{\"status\":\"presented\"}"));

        // Round 4: final structured JSON answer.
        LlmResponse r4 = client.chat(new LlmRequest(new ArrayList<>(history), tools));
        JsonNode finalContent = Json.parse(r4.message().content());
        assertTrue(finalContent.get("ok").asBoolean());
        assertEquals(1, finalContent.get("recommended").asInt());
        assertEquals("stop", r4.finishReason());
        history.add(r4.message());

        // All four requests were real constructed requests; complete history was preserved.
        assertEquals(4, capturedRequests.size());
        for (int i = 0; i < 4; i++) {
            assertEquals("/v1/chat/completions", capturedPaths.get(i));
            assertEquals("Bearer " + key, capturedAuth.get(i));
            assertFalse(capturedRequests.get(i).contains(key));
            JsonNode body = Json.parse(capturedRequests.get(i));
            assertEquals("glm-5.3-flash", body.get("model").asText());
            assertEquals(3, body.get("tools").size());
            assertEquals("auto", body.get("tool_choice").asText());
        }

        JsonNode req1 = Json.parse(capturedRequests.get(0));
        assertEquals(2, req1.get("messages").size());
        assertEquals("system", req1.get("messages").get(0).get("role").asText());
        assertEquals("user", req1.get("messages").get(1).get("role").asText());

        JsonNode req2 = Json.parse(capturedRequests.get(1));
        JsonNode req2Messages = req2.get("messages");
        assertEquals(5, req2Messages.size());
        JsonNode assistant1 = req2Messages.get(2);
        assertEquals("assistant", assistant1.get("role").asText());
        assertTrue(assistant1.get("content").isNull());
        assertEquals(2, assistant1.get("tool_calls").size());
        assertEquals("call_search_1", assistant1.get("tool_calls").get(0).get("id").asText());
        assertEquals("call_search_2", assistant1.get("tool_calls").get(1).get("id").asText());
        assertEquals("{\"q\":\"هدیه\",\"rows\":12}",
                assistant1.get("tool_calls").get(0).get("function").get("arguments").asText());
        assertEquals("tool", req2Messages.get(3).get("role").asText());
        assertEquals("call_search_1", req2Messages.get(3).get("tool_call_id").asText());
        assertEquals("tool", req2Messages.get(4).get("role").asText());
        assertEquals("call_search_2", req2Messages.get(4).get("tool_call_id").asText());

        JsonNode req3 = Json.parse(capturedRequests.get(2));
        assertEquals(7, req3.get("messages").size());
        assertEquals("call_detail_3", req3.get("messages").get(5).get("tool_calls").get(0).get("id").asText());
        assertEquals("call_detail_3", req3.get("messages").get(6).get("tool_call_id").asText());

        JsonNode req4 = Json.parse(capturedRequests.get(3));
        JsonNode req4Messages = req4.get("messages");
        assertEquals(9, req4Messages.size());
        List<String> roles = new ArrayList<>();
        for (JsonNode m : req4Messages) roles.add(m.get("role").asText());
        assertEquals(List.of("system", "user", "assistant", "tool", "tool", "assistant", "tool", "assistant", "tool"), roles);
        assertEquals("call_recommend_4", req4Messages.get(7).get("tool_calls").get(0).get("id").asText());
        assertEquals("call_recommend_4", req4Messages.get(8).get("tool_call_id").asText());

        // Every tool call ID in assistant messages has a matching tool result later in the final history.
        List<String> callIds = new ArrayList<>();
        List<String> resultIds = new ArrayList<>();
        for (JsonNode m : req4Messages) {
            if (m.has("tool_calls")) {
                for (JsonNode tc : m.get("tool_calls")) callIds.add(tc.get("id").asText());
            }
            if ("tool".equals(m.get("role").asText())) {
                resultIds.add(m.get("tool_call_id").asText());
            }
        }
        assertEquals(callIds, resultIds);
    }
}
