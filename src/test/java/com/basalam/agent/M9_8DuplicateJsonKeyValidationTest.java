package com.basalam.agent;

import com.basalam.agent.AgentToolArguments.Recommend;
import com.basalam.agent.AgentToolArguments.RecommendationItem;
import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmResponse;
import com.basalam.llm.LlmToolCall;
import com.basalam.llm.LlmUsage;
import com.basalam.support.FakeBasalamApi;
import com.basalam.support.FakeLlmClient;
import com.basalam.support.RecordingGateway;
import com.basalam.support.TestData;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * M9.8 focused coverage for strict duplicate-key rejection in LLM tool-call arguments.
 */
class M9_8DuplicateJsonKeyValidationTest {
    private static final String INVALID_JSON_ARGUMENTS = "Invalid JSON arguments; expected an object.";

    @TempDir
    Path tempDir;

    private ShoppingAgent agent(AppConfig config, FakeLlmClient llm,
                                FakeBasalamApi api, CheckoutGateway gateway) {
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("m9-8-attempts-" + System.nanoTime() + ".log")));
        return new ShoppingAgent(config, llm, api, gateway, paymentService);
    }

    private static LlmResponse toolCallsResponse(LlmToolCall... calls) {
        return new LlmResponse(
                LlmMessage.assistantToolCalls(null, List.of(calls)),
                new LlmUsage(10, 5, 15),
                "tool_calls");
    }

    private static JsonNode toolJson(AgentSession session, String id) {
        for (LlmMessage message : session.history) {
            if ("tool".equals(message.role()) && id.equals(message.toolCallId())) {
                return Json.parse(message.content());
            }
        }
        throw new AssertionError("No tool result for " + id);
    }

    @Test
    void duplicateKeysInRootObjectAreRejected() {
        AppConfig config = TestData.config().build();
        for (String args : List.of(
                "{\"q\":\"هدیه\",\"q\":\"کتاب\"}",
                "{\"product_id\":1,\"product_id\":2}",
                "{\"products\":[{\"product_id\":1,\"reason\":\"مناسب\"}],"
                        + "\"products\":[{\"product_id\":2,\"reason\":\"خوب\"}]}")) {
            String tool = args.contains("product_id") && args.contains("products") ? "recommend"
                    : args.contains("product_id") ? "get_product_details" : "search_products";
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> AgentToolArguments.validate(tool, args, config));
            assertEquals(INVALID_JSON_ARGUMENTS, error.getMessage());
        }
    }

    @Test
    void duplicateKeysInNestedObjectAreRejected() {
        AppConfig config = TestData.config().build();
        IllegalArgumentException nested = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("search_products",
                        "{\"q\":\"هدیه\",\"filter\":{\"color\":\"قرمز\",\"color\":\"آبی\"}}", config));
        assertEquals(INVALID_JSON_ARGUMENTS, nested.getMessage());

        IllegalArgumentException nestedInArray = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("recommend",
                        "{\"products\":[{\"product_id\":1,\"reason\":\"مناسب\",\"reason\":\"خوب\"}]}",
                        config));
        assertEquals(INVALID_JSON_ARGUMENTS, nestedInArray.getMessage());
    }

    @Test
    void validJsonWithDistinctKeysPassesAcrossObjects() {
        AppConfig config = TestData.config().maxRecommendations(3).build();
        Recommend recommend = assertInstanceOf(Recommend.class,
                AgentToolArguments.validate("recommend",
                        "{\"products\":[{\"product_id\":1,\"reason\":\"مناسب\"},"
                                + "{\"product_id\":2,\"reason\":\"خوب\"}]}", config));
        assertEquals(List.of(
                new RecommendationItem(1L, "مناسب"),
                new RecommendationItem(2L, "خوب")), recommend.products());
    }

    @Test
    void malformedDuplicateKeyArgumentsDoNotExecuteToolsAndKeepHistoryPaired() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCallsResponse(
                    FakeLlmClient.call("dup-search", "search_products",
                            "{\"q\":\"هدیه\",\"q\":\"کتاب\"}"),
                    FakeLlmClient.call("dup-detail", "get_product_details",
                            "{\"product_id\":1,\"product_id\":2}"),
                    FakeLlmClient.call("dup-rec-item", "recommend",
                            "{\"products\":[{\"product_id\":1,\"reason\":\"مناسب\",\"reason\":\"خوب\"}]}"),
                    FakeLlmClient.call("dup-rec-root", "recommend",
                            "{\"products\":[{\"product_id\":1,\"reason\":\"مناسب\"}],"
                                    + "\"products\":[{\"product_id\":1,\"reason\":\"خوب\"}]}"),
                    FakeLlmClient.call("valid-categories", "list_categories", "{}"));
            default -> FakeLlmClient.text("پایانی");
        });

        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه");

            assertEquals(List.of("categories"), api.calls);
            assertTrue(api.searchQueries.isEmpty());
            assertTrue(api.detailIds.isEmpty());
            assertTrue(session.candidates.isEmpty());
            assertTrue(session.recommendations.isEmpty());
            assertEquals(AgentState.PRESENT, session.state);

            List<LlmMessage> assistantCalls = session.history.stream()
                    .filter(m -> "assistant".equals(m.role()) && !m.toolCalls().isEmpty())
                    .toList();
            assertEquals(1, assistantCalls.size());
            assertEquals(List.of("dup-search", "dup-detail", "dup-rec-item", "dup-rec-root", "valid-categories"),
                    assistantCalls.get(0).toolCalls().stream().map(LlmToolCall::id).toList());

            List<LlmMessage> toolMessages = session.history.stream()
                    .filter(m -> "tool".equals(m.role()))
                    .toList();
            assertEquals(5, toolMessages.size());
            for (int i = 0; i < 4; i++) {
                assertEquals(assistantCalls.get(0).toolCalls().get(i).id(), toolMessages.get(i).toolCallId());
                assertEquals(INVALID_JSON_ARGUMENTS,
                        toolJson(session, toolMessages.get(i).toolCallId()).get("error").asText());
            }
            assertEquals("valid-categories", toolMessages.get(4).toolCallId());
            assertFalse(toolJson(session, "valid-categories").has("error"));
            assertEquals(session.history.size(), llm.requests.get(1).messages().size());
            assertEquals(2, llm.requests.size());
        }
    }
}
