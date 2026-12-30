package com.basalam.agent;

import com.basalam.basalam.BasalamException;
import com.basalam.basalam.ProductSearchPage;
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
import com.basalam.util.ErrorSanitizer;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Milestone 8 focused regression coverage for backend reliability hardening:
 * cursor-cycle termination, repeated-search caching, detail failure preservation,
 * clarification input bounds, and malformed tool-call envelopes.
 */
class M8BackendReliabilityTest {
    @TempDir
    Path tempDir;

    private ShoppingAgent agent(AppConfig config, FakeLlmClient llm,
                                FakeBasalamApi api, CheckoutGateway gateway) {
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("m8-attempts-" + System.nanoTime() + ".log")));
        return new ShoppingAgent(config, llm, api, gateway, paymentService);
    }

    private static JsonNode toolJson(AgentSession session, String id) {
        for (LlmMessage message : session.history) {
            if ("tool".equals(message.role()) && id.equals(message.toolCallId())) {
                return Json.parse(message.content());
            }
        }
        throw new AssertionError("No tool result for " + id);
    }

    private static LlmResponse toolCallsResponse(LlmToolCall... calls) {
        return new LlmResponse(
                LlmMessage.assistantToolCalls(null, List.of(calls)),
                new LlmUsage(10, 5, 15),
                "tool_calls");
    }

    @Test
    void cursorThatDoesNotAdvanceIsNotReExposedAndRepeatedSearchStaysCached() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchFallback = true;
        api.searchNextCursor = 101;
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        api.cursorPages.put(101, new ProductSearchPage(
                List.of(TestData.product(2, "دفتر هدیه", 150_000L)), 101, true));

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCallsResponse(
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> toolCallsResponse(
                    FakeLlmClient.call("c1", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 101)));
            case 2 -> toolCallsResponse(
                    FakeLlmClient.call("c2", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 101)),
                    FakeLlmClient.call("s2", "search_products",
                            FakeLlmClient.args("q", "هدیه")));
            default -> FakeLlmClient.text("پایانی");
        });

        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(1, api.searchCalls.size());
            assertEquals(1, api.cursorCalls.size());
            assertEquals(101, toolJson(session, "s1").get("next_cursor").asInt());

            JsonNode firstCursor = toolJson(session, "c1");
            assertFalse(firstCursor.has("next_cursor"));
            assertTrue(firstCursor.get("note").asText().contains("did not advance"));

            JsonNode secondCursor = toolJson(session, "c2");
            assertTrue(secondCursor.get("cached").asBoolean());
            assertFalse(secondCursor.has("next_cursor"));
            assertTrue(secondCursor.get("note").asText().contains("did not advance"));

            JsonNode repeatedSearch = toolJson(session, "s2");
            assertTrue(repeatedSearch.get("cached").asBoolean());
            assertEquals(0, repeatedSearch.get("returned").asInt());
            assertEquals(1, api.searchCalls.size());
            assertEquals(2, session.candidates.size());
            assertEquals(AgentState.PRESENT, session.state);
        }
    }

    @Test
    void cursorCycleBackToPreviousPageStopsPagination() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchFallback = true;
        api.searchNextCursor = 101;
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        api.cursorPages.put(101, new ProductSearchPage(
                List.of(TestData.product(2, "دفتر هدیه", 150_000L)), 202, true));
        api.cursorPages.put(202, new ProductSearchPage(
                List.of(TestData.product(3, "مداد هدیه", 150_000L)), 101, true));

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCallsResponse(
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> toolCallsResponse(
                    FakeLlmClient.call("c1", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 101)));
            case 2 -> toolCallsResponse(
                    FakeLlmClient.call("c2", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 202)));
            default -> FakeLlmClient.text("پایانی");
        });

        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(1, api.searchCalls.size());
            assertEquals(2, api.cursorCalls.size());
            assertEquals(202, toolJson(session, "c1").get("next_cursor").asInt());

            JsonNode cyclePage = toolJson(session, "c2");
            assertFalse(cyclePage.has("next_cursor"));
            assertTrue(cyclePage.get("note").asText().contains("would repeat"));
            assertEquals(3, session.candidates.size());
            assertEquals(AgentState.PRESENT, session.state);
        }
    }

    @Test
    void detailFailurePreservesCandidateAndNeverPresentsUnconfirmedSaleability() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        String secretMarker = "detail-secret-body-marker";
        api.detailErrors.put(1L,
                new BasalamException(BasalamException.Kind.TIMEOUT, "detail timeout " + secretMarker));

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCallsResponse(
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> toolCallsResponse(
                    FakeLlmClient.call("d1", "get_product_details",
                            FakeLlmClient.args("product_id", 1)));
            default -> FakeLlmClient.text("");
        });

        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            JsonNode failedDetail = toolJson(session, "d1");
            assertTrue(failedDetail.has("error"));
            assertFalse(failedDetail.asText().contains(secretMarker));
            assertTrue(failedDetail.get("error").asText().contains("timed out"));
            assertTrue(session.candidates.containsKey(1L), "candidate must survive detail failure");
            assertTrue(session.detailedProducts.isEmpty());
            assertTrue(session.detailPending.isEmpty());
            assertTrue(session.recommendations.isEmpty());
            assertTrue(session.detailFailures.get(1L).contains("timed out"));
            assertFalse(session.detailFailures.get(1L).contains(secretMarker));
            assertEquals(AgentState.PRESENT, session.state);
            assertTrue(session.assistantMessage.contains("تأیید نشد"),
                    "actual message: " + session.assistantMessage);
            assertFalse(session.assistantMessage.contains("کتاب هدیه"));
            assertFalse(Json.write(agent.view(session)).contains(secretMarker));
        }
    }

    @Test
    void oversizedRequestAndReplyAreRejectedWithoutSessionMutation() {
        AppConfig config = TestData.config().build();
        String oversized = "ب".repeat(2001);
        FakeBasalamApi api = new FakeBasalamApi();
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCallsResponse(
                    FakeLlmClient.call("q1", "ask_user",
                            FakeLlmClient.args("question", "بودجه شما چقدر است؟")));
            default -> FakeLlmClient.text("پایانی");
        });

        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            assertThrows(IllegalArgumentException.class, () -> agent.startNewRequest(session, oversized));
            assertThrows(IllegalArgumentException.class, () -> agent.startNewRequest(session, "   "));
            assertTrue(session.history.isEmpty());
            assertEquals(AgentState.UNDERSTAND, session.state);
            assertNull(session.originalRequest);
            assertFalse(session.busy);
            assertTrue(llm.requests.isEmpty());

            agent.startNewRequest(session, "یک هدیه می‌خواهم");
            assertTrue(session.awaitingUser);
            assertEquals("q1", session.pendingQuestionId);
            assertEquals("بودجه شما چقدر است؟", session.pendingQuestion);
            assertEquals(1, llm.requests.size());
            int historySize = session.history.size();

            assertThrows(IllegalArgumentException.class, () -> agent.handleUserReply(session, oversized));
            assertTrue(session.awaitingUser);
            assertEquals(AgentState.UNDERSTAND, session.state);
            assertEquals("q1", session.pendingQuestionId);
            assertEquals(historySize, session.history.size());
            assertEquals(1, llm.requests.size());
            assertFalse(session.busy);
            assertNull(session.budgetToman);

            agent.handleUserReply(session, "تا ۲۰۰ هزار تومان");
            assertEquals(AgentState.PRESENT, session.state);
            assertFalse(session.awaitingUser);
            assertEquals(200_000L, session.budgetToman);
            assertEquals(2, llm.requests.size());
        }
    }

    @Test
    void malformedToolCallIdsAndNamesFailSafelyWithoutExecution() {
        List<List<LlmToolCall>> malformedBatches = List.of(
                List.of(FakeLlmClient.call(null, "search_products", FakeLlmClient.args("q", "هدیه"))),
                List.of(FakeLlmClient.call("   ", "search_products", FakeLlmClient.args("q", "هدیه"))),
                List.of(
                        FakeLlmClient.call("dup", "search_products", FakeLlmClient.args("q", "هدیه")),
                        FakeLlmClient.call("dup", "search_products", FakeLlmClient.args("q", "هدیه"))),
                List.of(FakeLlmClient.call("bad-name", "   ", FakeLlmClient.args("q", "هدیه")))
        );

        for (List<LlmToolCall> batch : malformedBatches) {
            AppConfig config = TestData.config().build();
            FakeBasalamApi api = new FakeBasalamApi();
            api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
            FakeLlmClient llm = new FakeLlmClient((req, idx) ->
                    new LlmResponse(LlmMessage.assistantToolCalls(null, batch),
                            new LlmUsage(10, 5, 15), "tool_calls"));

            try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
                AgentSession session = agent.newSession();
                agent.startNewRequest(session, "هدیه");

                assertEquals(AgentState.FAILED, session.state);
                assertEquals(ErrorSanitizer.malformedLlmFailure(), session.error);
                assertEquals(ErrorSanitizer.malformedLlmFailure(), session.assistantMessage);
                assertTrue(api.calls.isEmpty());
                assertEquals(1, session.history.size());
                assertEquals(1, llm.requests.size());
                assertFalse(session.busy);
            }
        }
    }
}
