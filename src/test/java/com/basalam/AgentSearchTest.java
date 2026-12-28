package com.basalam;

import com.basalam.agent.AgentSession;
import com.basalam.agent.AgentState;
import com.basalam.agent.ShoppingAgent;
import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.model.Product;
import com.basalam.support.FakeBasalamApi;
import com.basalam.support.FakeLlmClient;
import com.basalam.support.RecordingGateway;
import com.basalam.support.TestData;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentSearchTest {
    @TempDir
    Path tempDir;

    private ShoppingAgent agent(AppConfig config, FakeLlmClient llm, FakeBasalamApi api, CheckoutGateway gateway) {
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("attempts-" + System.nanoTime() + ".log")));
        return new ShoppingAgent(config, llm, api, gateway, paymentService);
    }

    @Test
    void filtersExcludedProductsDeduplicatesAndCapsAt100Unique() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        for (long id = 1; id <= 130; id++) {
            Product p = TestData.product(id, "محصول " + id, 100_000L);
            if (id == 5) {
                p = Product.builder().id(5).title("ناموجود").price(100_000L).inventory(0)
                        .canAddToCart(true).saleable(true).build();
            } else if (id == 6) {
                p = TestData.product(6, "گران", 900_000L);
            } else if (id == 7) {
                p = Product.builder().id(7).title("غیرقابل خرید").price(100_000L).inventory(3)
                        .canAddToCart(false).saleable(true).build();
            } else if (id == 8) {
                p = Product.builder().id(8).title("غیرقابل فروش").price(100_000L).inventory(3)
                        .canAddToCart(true).saleable(false).build();
            } else if (id == 9) {
                p = Product.builder().id(9).title("بدون قیمت").price(null).inventory(3)
                        .canAddToCart(true).saleable(true).build();
            }
            api.searchResults.add(p);
        }
        // Duplicates must not consume the unique cap or appear twice.
        api.searchResults.add(TestData.product(1, "تکراری", 100_000L));
        api.searchResults.add(TestData.product(2, "تکراری", 100_000L));

        AtomicReference<String> toolResult = new AtomicReference<>();
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(50, 10,
                        FakeLlmClient.call("c1", "search_products",
                                FakeLlmClient.args("q", "هدیه تولد", "rows", 50, "start", 0)));
            }
            toolResult.set(FakeLlmClient.lastToolContent(req));
            return FakeLlmClient.text("نتیجه نهایی");
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه با ۵۰۰ هزار تومان");

        assertEquals(AgentState.PRESENT, session.state);
        assertEquals(500_000L, session.budgetToman);
        assertEquals(100, session.seenProductIds.size());
        assertFalse(session.candidates.containsKey(5L));
        assertFalse(session.candidates.containsKey(6L));
        assertFalse(session.candidates.containsKey(7L));
        assertFalse(session.candidates.containsKey(8L));
        assertFalse(session.candidates.containsKey(9L));

        assertNotNull(toolResult.get());
        JsonNode json = Json.parse(toolResult.get());
        assertEquals("TOMAN", json.get("price_unit").asText());
        assertEquals(100, json.get("seen_unique").asInt());
        assertTrue(json.get("returned").asInt() <= 20);
        assertTrue(json.get("returned").asInt() > 0);
        assertTrue(json.get("note").asText().contains("cap"));
        Set<Long> ids = new HashSet<>();
        for (JsonNode p : json.get("products")) {
            long id = p.get("id").asLong();
            assertTrue(ids.add(id), "duplicate product in compact records");
            assertTrue(p.get("price_raw").asLong() <= 500_000L);
            assertFalse(id >= 5 && id <= 9);
        }
        assertEquals(20, json.get("products").size());
        assertEquals(1, api.searchQueries.size());
        assertEquals("هدیه تولد", api.searchQueries.get(0));
        // Prices/budget checks are done in code; token usage is accumulated.
        assertEquals(75, session.usage.totalTokens());
    }

    @Test
    void fetchesDetailsInParallelForBestFiveAndRecommendsThree() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        for (long id = 1; id <= 6; id++) {
            api.searchResults.add(TestData.product(id, "هدیه " + id, 200_000L));
        }
        api.detailBarrier = new CyclicBarrier(5);
        AtomicReference<String> limitError = new AtomicReference<>();

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(100, 20,
                        FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            }
            if (idx == 1) {
                return FakeLlmClient.toolCalls(120, 30,
                        FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 1)),
                        FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 2)),
                        FakeLlmClient.call("d3", "get_product_details", FakeLlmClient.args("product_id", 3)),
                        FakeLlmClient.call("d4", "get_product_details", FakeLlmClient.args("product_id", 4)),
                        FakeLlmClient.call("d5", "get_product_details", FakeLlmClient.args("product_id", 5)),
                        FakeLlmClient.call("d6", "get_product_details", FakeLlmClient.args("product_id", 6)));
            }
            for (com.basalam.llm.LlmMessage m : req.messages()) {
                if ("tool".equals(m.role()) && m.content() != null && m.content().contains("detail fetch limit")) {
                    limitError.set(m.content());
                }
            }
            if (idx == 2) {
                return FakeLlmClient.toolCalls(150, 40,
                        FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products", List.of(
                                java.util.Map.of("product_id", 1, "reason", "ارزان و مناسب"),
                                java.util.Map.of("product_id", 2, "reason", "امتیاز خوب"),
                                java.util.Map.of("product_id", 3, "reason", "ارسال سریع")
                        ))));
            }
            throw new AssertionError("LLM should stop after recommend, call " + idx);
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۳۰۰ هزار تومان");

        assertEquals(AgentState.PRESENT, session.state);
        assertEquals(3, session.recommendations.size());
        assertEquals(5, api.detailIds.size());
        assertEquals(5, session.detailedProducts.size());
        assertNotNull(limitError.get());
        assertEquals(3, llm.requests.size());
        assertTrue(session.recommendations.stream().allMatch(r -> r.reason().matches(".*[\\u0600-\\u06FF].*")));
    }

    @Test
    void recommendRequiresDetailsAndValidCandidateIds() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب", 100_000L));
        api.searchResults.add(TestData.product(2, "دفتر", 120_000L));
        AtomicReference<String> firstRecommendError = new AtomicReference<>();

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s", "search_products", FakeLlmClient.args("q", "هدیه")));
            }
            if (idx == 1) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("r-bad", "recommend", FakeLlmClient.args("products", List.of(
                                java.util.Map.of("product_id", 1, "reason", "خیلی خوب")))));
            }
            if (idx == 2) {
                firstRecommendError.set(FakeLlmClient.lastToolContent(req));
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 1)),
                        FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 2)));
            }
            return FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r-ok", "recommend", FakeLlmClient.args("products", List.of(
                            java.util.Map.of("product_id", 1, "reason", "مناسب بودجه"),
                            java.util.Map.of("product_id", 2, "reason", "کیفیت خوب")))));
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

        assertEquals(AgentState.PRESENT, session.state);
        assertEquals(2, session.recommendations.size());
        assertNotNull(firstRecommendError.get());
        assertTrue(firstRecommendError.get().contains("get_product_details"));
    }

    @Test
    void stopsAtConfiguredMaxRoundsAndUsesBestFoundFallback() {
        AppConfig config = TestData.config().maxLlmRounds(6).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "هدیه یک", 150_000L));
        api.searchResults.add(TestData.product(2, "هدیه دو", 180_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) ->
                FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s" + idx, "search_products", FakeLlmClient.args("q", "هدیه"))));

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

        assertEquals(AgentState.PRESENT, session.state);
        assertEquals(6, session.searchRounds);
        assertEquals(6, llm.requests.size());
        assertEquals(2, session.recommendations.size());
        assertTrue(session.assistantMessage.contains("بهترین نتایج"));
    }

    @Test
    void softDeadlineFinishesWithBestFoundSoFar() {
        AppConfig config = TestData.config()
                .softDeadlineMs(1000)
                .hardDeadlineMs(2000)
                .maxLlmRounds(6)
                .build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "هدیه یک", 150_000L));
        api.searchResults.add(TestData.product(2, "هدیه دو", 180_000L));
        AtomicLong clock = new AtomicLong(0);
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            clock.addAndGet(600_000_000L); // each LLM round takes 600ms
            return FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s" + idx, "search_products", FakeLlmClient.args("q", "هدیه")));
        });
        PaymentService paymentService = new PaymentService(config, new RecordingGateway(true),
                new PaymentAttemptLog(tempDir.resolve("deadline-attempts.log")));
        ShoppingAgent agent = new ShoppingAgent(config, llm, api, new RecordingGateway(true), paymentService, clock::get);
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

        assertEquals(AgentState.PRESENT, session.state);
        assertEquals(2, session.searchRounds);
        assertEquals(2, llm.requests.size());
        assertEquals(2, session.recommendations.size());
        assertTrue(session.progress.stream().anyMatch(p -> p.contains("بهترین نتایج")));
    }

    @Test
    void newRequestClearsFullHistoryIncludingClarification() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        FakeLlmClient llm = new FakeLlmClient((req, idx) ->
                FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("q" + idx, "ask_user",
                                FakeLlmClient.args("question", "بودجه شما چقدر است؟"))));

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "یک هدیه می‌خواهم");

        assertTrue(session.awaitingUser);
        assertEquals(AgentState.UNDERSTAND, session.state);
        assertEquals(1, session.askUserCount);
        assertEquals(3, session.history.size());
        String firstSessionId = session.id;

        agent.startNewRequest(session, "درخواست دوم با ۲۰۰ هزار تومان");

        assertEquals(firstSessionId, session.id);
        assertEquals(200_000L, session.budgetToman);
        assertTrue(session.awaitingUser);
        assertEquals(1, session.askUserCount);
        assertTrue(session.candidates.isEmpty());
        assertEquals(3, session.history.size());
        assertEquals("user", session.history.get(0).role());
        assertEquals("درخواست دوم با ۲۰۰ هزار تومان", session.history.get(0).content());
        assertTrue(session.history.stream().noneMatch(m -> m.content() != null && m.content().contains("یک هدیه می‌خواهم")));
        // Second LLM request must only contain system + new user message.
        assertEquals(2, llm.requests.get(1).messages().size());
        assertEquals("درخواست دوم با ۲۰۰ هزار تومان", llm.requests.get(1).messages().get(1).content());
        assertEquals("درخواست دوم با ۲۰۰ هزار تومان", session.originalRequest);
        assertEquals(3, session.progress.size());
        assertTrue(session.progress.stream().noneMatch(p -> p.contains("یک هدیه")));
    }

    @Test
    void invalidToolArgumentsAreRejectedWithoutCallingApi() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        AtomicReference<String> toolResults = new AtomicReference<>("");
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("a", "search_products", FakeLlmClient.args("q", "gift")),
                        FakeLlmClient.call("b", "search_products", FakeLlmClient.args("q", "هدیه", "rows", 999)),
                        FakeLlmClient.call("c", "search_products", "{\"q\":\"هدیه\",\"rows\":\"many\"}"),
                        FakeLlmClient.call("d", "delete_everything", FakeLlmClient.args()),
                        FakeLlmClient.call("e", "search_products", "not-json"));
            }
            StringBuilder sb = new StringBuilder();
            for (com.basalam.llm.LlmMessage m : req.messages()) {
                if ("tool".equals(m.role())) sb.append(m.content()).append('\n');
            }
            toolResults.set(sb.toString());
            return FakeLlmClient.text("پایانی");
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه");

        assertTrue(api.searchQueries.isEmpty());
        assertEquals(AgentState.PRESENT, session.state);
        String results = toolResults.get();
        assertTrue(results.contains("Persian"));
        assertTrue(results.contains("between 1 and 50"));
        assertTrue(results.contains("rows must be an integer"));
        assertTrue(results.contains("Unknown tool"));
        assertTrue(results.contains("Invalid JSON arguments"));
    }

    @Test
    void clarificationIsLimitedToOneQuestionAndReplyIsKeptInHistory() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        AtomicReference<String> secondAskResult = new AtomicReference<>();
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("q1", "ask_user", FakeLlmClient.args("question", "بودجه شما چقدر است؟")));
            }
            if (idx == 1) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("q2", "ask_user", FakeLlmClient.args("question", "سؤال دوم؟")));
            }
            secondAskResult.set(FakeLlmClient.lastToolContent(req));
            return FakeLlmClient.text("ممنون، نتیجه آماده است.");
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "یک هدیه می‌خواهم");
        assertTrue(session.awaitingUser);

        agent.handleUserReply(session, "۵۰۰ هزار تومان");

        assertEquals(500_000L, session.budgetToman);
        assertEquals(1, session.askUserCount);
        assertFalse(session.awaitingUser);
        assertEquals(AgentState.PRESENT, session.state);
        assertNotNull(secondAskResult.get());
        assertTrue(secondAskResult.get().contains("ask_user limit reached"));
        assertTrue(session.history.stream().anyMatch(m -> "user".equals(m.role()) && "۵۰۰ هزار تومان".equals(m.content())));
        assertTrue(session.history.stream().anyMatch(m -> "assistant".equals(m.role())
                && m.toolCalls().stream().anyMatch(tc -> "ask_user".equals(tc.name())
                && tc.argumentsJson().contains("بودجه شما چقدر است؟"))));
        // Second LLM call sees the full clarification history.
        assertTrue(llm.requests.get(1).messages().size() > 3);
    }

    @Test
    void neverPadsResultsWhenNothingMatches() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "گران", 900_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s", "search_products", FakeLlmClient.args("q", "هدیه")));
            }
            return FakeLlmClient.text("محصول مناسبی در این بودجه پیدا نشد.");
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۱۰۰ هزار تومان");

        assertEquals(AgentState.PRESENT, session.state);
        assertTrue(session.candidates.isEmpty());
        assertTrue(session.recommendations.isEmpty());
        assertEquals("محصول مناسبی در این بودجه پیدا نشد.", session.assistantMessage);
    }
}
