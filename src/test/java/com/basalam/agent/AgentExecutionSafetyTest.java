package com.basalam.agent;

import com.basalam.basalam.BasalamException;
import com.basalam.basalam.ProductSearchPage;
import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.llm.LlmMessage;
import com.basalam.model.Category;
import com.basalam.model.Product;
import com.basalam.model.ShippingInfo;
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
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentExecutionSafetyTest {
    @TempDir
    Path tempDir;

    private ShoppingAgent agent(AppConfig config, FakeLlmClient llm, FakeBasalamApi api, CheckoutGateway gateway) {
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("attempts-" + System.nanoTime() + ".log")));
        return new ShoppingAgent(config, llm, api, gateway, paymentService);
    }

    private static List<LlmMessage> toolMessages(AgentSession session) {
        return session.history.stream().filter(m -> "tool".equals(m.role())).toList();
    }

    private static JsonNode parseTool(AgentSession session, String id) {
        for (LlmMessage m : toolMessages(session)) {
            if (id.equals(m.toolCallId())) {
                return Json.parse(m.content());
            }
        }
        throw new AssertionError("No tool result for " + id);
    }

    private static void assertHistoryIds(AgentSession session, List<String> expected) {
        List<String> assistantIds = new ArrayList<>();
        List<String> toolIds = new ArrayList<>();
        for (LlmMessage m : session.history) {
            if ("assistant".equals(m.role())) {
                for (var call : m.toolCalls()) {
                    assistantIds.add(call.id());
                }
            }
            if ("tool".equals(m.role())) {
                toolIds.add(m.toolCallId());
            }
        }
        assertEquals(expected, assistantIds);
        assertEquals(expected, toolIds);
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for test latch");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted waiting for test latch", e);
        }
    }

    private static long callCount(FakeBasalamApi api, String call) {
        synchronized (api.calls) {
            return api.calls.stream().filter(call::equals).count();
        }
    }

    @Test
    void identicalNormalizedSearchIsServedFromSessionCacheAcrossRounds() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products",
                            FakeLlmClient.args("q", "  هدیه  ")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s2", "search_products",
                            FakeLlmClient.args("q", "هدیه")));
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(1, api.searchCalls.size());
            FakeBasalamApi.SearchCall call = api.searchCalls.get(0);
            assertEquals("هدیه", call.query());
            assertEquals(12, call.rows());
            assertEquals(0, call.start());
            assertHistoryIds(session, List.of("s1", "s2"));

            JsonNode first = parseTool(session, "s1");
            assertFalse(first.has("cached"));
            assertEquals(1, first.get("returned").asInt());
            assertEquals("کتاب هدیه", first.get("products").get(0).get("title").asText());

            JsonNode second = parseTool(session, "s2");
            assertTrue(second.get("cached").asBoolean());
            assertEquals(0, second.get("returned").asInt());
            assertTrue(second.get("note").asText().contains("already seen"));
            assertEquals(1, session.seenProductIds.size());
            assertEquals(1, session.candidates.size());
        }
    }

    @Test
    void duplicateSearchesInSameRoundShareOneCallAndKeepIdsAndOrder() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("a", "search_products",
                                FakeLlmClient.args("q", "هدیه")),
                        FakeLlmClient.call("b", "search_products",
                                FakeLlmClient.args("q", "هدیه")));
            }
            return FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(1, api.searchCalls.size());
            assertHistoryIds(session, List.of("a", "b"));
            assertEquals(1, parseTool(session, "a").get("returned").asInt());
            assertTrue(parseTool(session, "b").get("cached").asBoolean());
            assertEquals(0, parseTool(session, "b").get("returned").asInt());
            assertEquals(1, session.candidates.size());
            assertEquals(1, session.seenProductIds.size());
        }
    }

    @Test
    void differentQueryRowsOrStartUseSeparateCacheEntries() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products",
                            FakeLlmClient.args("q", "هدیه", "rows", 5, "start", 0)));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s2", "search_products",
                            FakeLlmClient.args("q", "هدیه", "rows", 5, "start", 10)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s3", "search_products",
                            FakeLlmClient.args("q", "هدیه", "rows", 6, "start", 10)));
            case 3 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s4", "search_products",
                            FakeLlmClient.args("q", "کتاب", "rows", 5, "start", 0)));
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(List.of(
                    new FakeBasalamApi.SearchCall("هدیه", 5, 0),
                    new FakeBasalamApi.SearchCall("هدیه", 5, 10),
                    new FakeBasalamApi.SearchCall("هدیه", 6, 10),
                    new FakeBasalamApi.SearchCall("کتاب", 5, 0)
            ), List.copyOf(api.searchCalls));
            assertHistoryIds(session, List.of("s1", "s2", "s3", "s4"));
            for (String id : List.of("s1", "s2", "s3", "s4")) {
                assertFalse(parseTool(session, id).has("cached"));
            }
            assertEquals(1, session.candidates.size());
        }
    }

    @Test
    void emptySuccessfulSearchIsCachedWhileParseFailureIsNotCachedAndRetrySucceeds() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        FakeLlmClient emptyLlm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("e1", "search_products",
                            FakeLlmClient.args("q", "خالی")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("e2", "search_products",
                            FakeLlmClient.args("q", "خالی")));
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, emptyLlm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(1, api.searchCalls.size());
            JsonNode first = parseTool(session, "e1");
            assertFalse(first.has("error"));
            assertFalse(first.has("cached"));
            assertEquals(0, first.get("returned").asInt());
            JsonNode second = parseTool(session, "e2");
            assertTrue(second.get("cached").asBoolean());
            assertEquals(0, second.get("returned").asInt());
        }

        FakeBasalamApi failureApi = new FakeBasalamApi();
        failureApi.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        var key = new FakeBasalamApi.SearchCall("هدیه", 12, 0);
        failureApi.searchErrorsByCall.put(key,
                new BasalamException(BasalamException.Kind.PARSE, "raw-body-secret-marker"));
        FakeLlmClient failureLlm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("f1", "search_products",
                            FakeLlmClient.args("q", "هدیه")));
            case 1 -> {
                failureApi.searchErrorsByCall.remove(key);
                yield FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("f2", "search_products",
                                FakeLlmClient.args("q", "هدیه")));
            }
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, failureLlm, failureApi, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(2, failureApi.searchCalls.size());
            assertHistoryIds(session, List.of("f1", "f2"));
            JsonNode failed = parseTool(session, "f1");
            assertTrue(failed.has("error"));
            assertFalse(failed.asText().contains("raw-body-secret-marker"));
            assertFalse(failed.has("cached"));
            JsonNode retried = parseTool(session, "f2");
            assertFalse(retried.has("error"));
            assertFalse(retried.has("cached"));
            assertEquals(1, retried.get("returned").asInt());
            assertEquals(1, session.candidates.size());
        }
    }

    @Test
    void independentSearchesRunInParallelAndAreNotSerialized() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResultsByQuery.put("هدیه", List.of(TestData.product(1, "کتاب", 150_000L)));
        api.searchResultsByQuery.put("کتاب", List.of(TestData.product(2, "دفتر", 120_000L)));
        api.searchBarrier = new java.util.concurrent.CyclicBarrier(2);
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> idx == 0
                ? FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s1", "search_products",
                                FakeLlmClient.args("q", "هدیه")),
                        FakeLlmClient.call("s2", "search_products",
                                FakeLlmClient.args("q", "کتاب")))
                : FakeLlmClient.text("پایانی"));
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(2, api.searchCalls.size());
            assertHistoryIds(session, List.of("s1", "s2"));
            assertFalse(parseTool(session, "s1").has("error"));
            assertFalse(parseTool(session, "s2").has("error"));
            assertEquals(Set.of(1L, 2L), session.candidates.keySet());
        }
    }

    @Test
    void differentSearchesInOneRoundOneFailsRetryRecoversAndIdsStayOrdered() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResultsByQuery.put("هدیه", List.of(TestData.product(1, "کتاب", 150_000L)));
        api.searchResultsByQuery.put("خطا", List.of(TestData.product(2, "دفتر", 120_000L)));
        var failingKey = new FakeBasalamApi.SearchCall("خطا", 12, 0);
        api.searchErrorsByCall.put(failingKey,
                new BasalamException(BasalamException.Kind.TIMEOUT, "timeout-secret-marker"));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("ok", "search_products",
                            FakeLlmClient.args("q", "هدیه")),
                    FakeLlmClient.call("bad", "search_products",
                            FakeLlmClient.args("q", "خطا")));
            case 1 -> {
                api.searchErrorsByCall.remove(failingKey);
                yield FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("retry", "search_products",
                                FakeLlmClient.args("q", "خطا")));
            }
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(3, api.searchCalls.size());
            assertHistoryIds(session, List.of("ok", "bad", "retry"));
            JsonNode success = parseTool(session, "ok");
            assertFalse(success.has("error"));
            assertEquals(1, success.get("returned").asInt());
            JsonNode failed = parseTool(session, "bad");
            assertTrue(failed.has("error"));
            assertTrue(failed.get("error").asText().contains("timed out"));
            assertFalse(failed.asText().contains("timeout-secret-marker"));
            JsonNode retried = parseTool(session, "retry");
            assertFalse(retried.has("error"));
            assertFalse(retried.has("cached"));
            assertEquals(1, retried.get("returned").asInt());
            assertEquals(Set.of(1L, 2L), session.candidates.keySet());
        }
    }

    @Test
    void sessionsDoNotShareCachesAndResetStartsFresh() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> idx % 2 == 0
                ? FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s" + idx, "search_products",
                                FakeLlmClient.args("q", "هدیه")))
                : FakeLlmClient.text("پایانی"));
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession first = agent.newSession();
            AgentSession second = agent.newSession();
            agent.startNewRequest(first, "درخواست اول");
            agent.startNewRequest(second, "درخواست دوم");
            assertEquals(2, api.searchCalls.size());
            assertFalse(parseTool(first, "s0").has("cached"));
            assertFalse(parseTool(second, "s2").has("cached"));
            String firstId = first.id;

            agent.startNewRequest(first, "درخواست سوم");
            assertEquals(firstId, first.id);
            assertEquals(3, api.searchCalls.size());
            assertHistoryIds(first, List.of("s4"));
            assertFalse(parseTool(first, "s4").has("cached"));
            assertEquals(1, parseTool(first, "s4").get("returned").asInt());
        }
    }

    @Test
    void replyKeepsSessionSearchCache() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products",
                            FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("q1", "ask_user",
                            FakeLlmClient.args("question", "بودجه شما چقدر است؟")));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s2", "search_products",
                            FakeLlmClient.args("q", "هدیه")));
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "یک هدیه می‌خواهم");
            assertTrue(session.awaitingUser);
            agent.handleUserReply(session, "تا ۲۰۰ هزار تومان");

            assertEquals(1, api.searchCalls.size());
            assertFalse(session.awaitingUser);
            assertHistoryIds(session, List.of("s1", "q1", "s2"));
            assertTrue(parseTool(session, "s2").get("cached").asBoolean());
        }
    }

    @Test
    void cachedRepeatStillEnforcesHundredUniqueProductCap() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        for (long id = 1; id <= 130; id++) {
            api.searchResults.add(TestData.product(id, "محصول " + id, 100_000L));
        }
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products",
                            FakeLlmClient.args("q", "هدیه", "rows", 50)));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s2", "search_products",
                            FakeLlmClient.args("q", "هدیه", "rows", 50)));
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۵۰۰ هزار تومان");

            assertEquals(1, api.searchCalls.size());
            assertHistoryIds(session, List.of("s1", "s2"));
            JsonNode first = parseTool(session, "s1");
            JsonNode second = parseTool(session, "s2");
            assertTrue(first.get("note").asText().contains("cap"));
            assertTrue(second.get("cached").asBoolean());
            assertTrue(second.get("note").asText().contains("cap"));
            assertEquals(100, session.seenProductIds.size());
            assertEquals(100, session.candidates.size());
            assertEquals(100, second.get("seen_unique").asInt());
        }
    }

    @Test
    void categoriesShippingAndDetailsAreCachedPerSessionAndClearedOnReset() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب", 150_000L));
        api.categories.add(new Category(5, "دسته‌بندی", List.of()));
        api.shipping.put(1L, new ShippingInfo(1L, 10L,
                List.of(new ShippingInfo.Zone(1, "تهران")),
                List.of(new ShippingInfo.FreeZone(2, "تهران", 500_000L))));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products",
                            FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("c1", "list_categories", FakeLlmClient.args()),
                    FakeLlmClient.call("sh1", "get_shipping_info",
                            FakeLlmClient.args("product_id", 1)),
                    FakeLlmClient.call("d1", "get_product_details",
                            FakeLlmClient.args("product_id", 1)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("c2", "list_categories", FakeLlmClient.args()),
                    FakeLlmClient.call("sh2", "get_shipping_info",
                            FakeLlmClient.args("product_id", 1)),
                    FakeLlmClient.call("d2", "get_product_details",
                            FakeLlmClient.args("product_id", 1)));
            case 3 -> FakeLlmClient.text("پایانی");
            case 4 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s2", "search_products",
                            FakeLlmClient.args("q", "هدیه")));
            case 5 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("c3", "list_categories", FakeLlmClient.args()),
                    FakeLlmClient.call("sh3", "get_shipping_info",
                            FakeLlmClient.args("product_id", 1)),
                    FakeLlmClient.call("d3", "get_product_details",
                            FakeLlmClient.args("product_id", 1)));
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(1, api.searchCalls.size());
            assertEquals(1, callCount(api, "categories"));
            assertEquals(1, callCount(api, "shipping:1"));
            assertEquals(1, callCount(api, "details:1"));
            assertFalse(parseTool(session, "c1").has("cached"));
            assertTrue(parseTool(session, "c2").get("cached").asBoolean());
            assertFalse(parseTool(session, "sh1").has("cached"));
            assertTrue(parseTool(session, "sh2").get("cached").asBoolean());
            assertTrue(parseTool(session, "sh2").get("shipping_cost").asText().contains("unknown"));
            assertFalse(parseTool(session, "d1").has("cached"));
            assertTrue(parseTool(session, "d2").get("cached").asBoolean());

            agent.startNewRequest(session, "درخواست دوم");
            assertEquals(2, api.searchCalls.size());
            assertEquals(2, callCount(api, "categories"));
            assertEquals(2, callCount(api, "shipping:1"));
            assertEquals(2, callCount(api, "details:1"));
            assertFalse(parseTool(session, "c3").has("cached"));
            assertFalse(parseTool(session, "sh3").has("cached"));
            assertFalse(parseTool(session, "d3").has("cached"));
        }
    }

    @Test
    void duplicateParallelDetailCallsShareOneFetchAndDoNotConsumeExtraLimit() {
        AppConfig config = TestData.config().maxDetailFetches(1).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products",
                            FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details",
                            FakeLlmClient.args("product_id", 1)),
                    FakeLlmClient.call("d2", "get_product_details",
                            FakeLlmClient.args("product_id", 1)));
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(1, api.detailIds.size());
            assertHistoryIds(session, List.of("s1", "d1", "d2"));
            JsonNode first = parseTool(session, "d1");
            JsonNode second = parseTool(session, "d2");
            assertFalse(first.has("error"));
            assertFalse(second.has("error"));
            assertFalse(first.has("cached"));
            assertTrue(second.get("cached").asBoolean());
            assertEquals(1, session.detailedProducts.size());
            assertEquals(1, session.detailRequested.size());
            assertTrue(session.detailPending.isEmpty());
        }
    }

    @Test
    void duplicateFailedDetailCallsInSameRoundShareOneAttemptAndRetrySucceeds() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب", 150_000L));
        api.detailErrors.put(1L,
                new BasalamException(BasalamException.Kind.TIMEOUT, "detail-secret-body"));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products",
                            FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details",
                            FakeLlmClient.args("product_id", 1)),
                    FakeLlmClient.call("d2", "get_product_details",
                            FakeLlmClient.args("product_id", 1)));
            case 2 -> {
                api.detailErrors.remove(1L);
                yield FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("d3", "get_product_details",
                                FakeLlmClient.args("product_id", 1)));
            }
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(List.of(1L, 1L), List.copyOf(api.detailIds));
            assertHistoryIds(session, List.of("s1", "d1", "d2", "d3"));
            for (String id : List.of("d1", "d2")) {
                JsonNode failed = parseTool(session, id);
                assertTrue(failed.has("error"));
                assertTrue(failed.get("error").asText().contains("timed out"));
                assertFalse(failed.asText().contains("detail-secret-body"));
            }
            assertEquals(parseTool(session, "d1").get("error").asText(),
                    parseTool(session, "d2").get("error").asText());
            JsonNode retried = parseTool(session, "d3");
            assertFalse(retried.has("error"));
            assertFalse(retried.has("cached"));
            assertEquals(Set.of(1L), session.detailedProducts.keySet());
            assertTrue(session.detailPending.isEmpty());
        }
    }

    @Test
    void failedDetailRetriesAreBoundedAndCachedAfterMaxAttempts() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب", 150_000L));
        api.detailErrors.put(1L,
                new BasalamException(BasalamException.Kind.TIMEOUT, "detail-secret-body"));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products",
                            FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details",
                            FakeLlmClient.args("product_id", 1)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d2", "get_product_details",
                            FakeLlmClient.args("product_id", 1)));
            case 3 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d3", "get_product_details",
                            FakeLlmClient.args("product_id", 1)));
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(2, api.detailIds.size());
            assertHistoryIds(session, List.of("s1", "d1", "d2", "d3"));
            for (String id : List.of("d1", "d2", "d3")) {
                JsonNode result = parseTool(session, id);
                assertTrue(result.has("error"));
                assertTrue(result.get("error").asText().contains("timed out"));
                assertFalse(result.asText().contains("detail-secret-body"));
            }
            assertEquals(parseTool(session, "d2").get("error").asText(),
                    parseTool(session, "d3").get("error").asText());
            assertTrue(session.detailedProducts.isEmpty());
            assertTrue(session.detailPending.isEmpty());
            assertEquals(2, session.detailAttempts.getOrDefault(1L, 0));
        }
    }

    @Test
    void failedDetailRetryCanSucceedAndConsumesTotalAttemptBudget() {
        AppConfig config = TestData.config().maxDetailFetches(2).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب", 150_000L));
        api.searchResults.add(TestData.product(2, "دفتر", 120_000L));
        api.detailErrors.put(1L,
                new BasalamException(BasalamException.Kind.TIMEOUT, "detail timeout"));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products",
                            FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details",
                            FakeLlmClient.args("product_id", 1)));
            case 2 -> {
                api.detailErrors.remove(1L);
                yield FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("d2", "get_product_details",
                                FakeLlmClient.args("product_id", 1)));
            }
            case 3 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d3", "get_product_details",
                            FakeLlmClient.args("product_id", 2)));
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(List.of(1L, 1L), List.copyOf(api.detailIds));
            assertHistoryIds(session, List.of("s1", "d1", "d2", "d3"));
            assertTrue(parseTool(session, "d1").has("error"));
            assertFalse(parseTool(session, "d2").has("error"));
            JsonNode limited = parseTool(session, "d3");
            assertTrue(limited.has("error"));
            assertTrue(limited.get("error").asText().contains("detail fetch limit reached (2)"));
            assertEquals(Set.of(1L), session.detailedProducts.keySet());
        }
    }

    @Test
    void perRoundToolCallCapRejectsExcessBeforeSchedulingOrSessionMutation() {
        AppConfig config = TestData.config().maxToolCallsPerRound(2).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s1", "search_products",
                                FakeLlmClient.args("q", "هدیه")),
                        FakeLlmClient.call("c1", "list_categories", FakeLlmClient.args()),
                        FakeLlmClient.call("s2", "search_products",
                                FakeLlmClient.args("q", "کتاب")),
                        FakeLlmClient.call("a1", "ask_user",
                                FakeLlmClient.args("question", "بودجه شما چقدر است؟")),
                        FakeLlmClient.call("r1", "recommend",
                                FakeLlmClient.args("products", List.of(
                                        Map.of("product_id", 1, "reason", "مناسب")))));
            }
            return FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(1, api.searchCalls.size());
            assertEquals(1, callCount(api, "categories"));
            assertHistoryIds(session, List.of("s1", "c1", "s2", "a1", "r1"));
            assertFalse(parseTool(session, "s1").has("error"));
            assertFalse(parseTool(session, "c1").has("error"));
            for (String id : List.of("s2", "a1", "r1")) {
                JsonNode result = parseTool(session, id);
                assertTrue(result.has("error"));
                assertEquals("tool call limit reached: at most 2 tool calls per round",
                        result.get("error").asText());
            }
            assertEquals(0, session.askUserCount);
            assertFalse(session.awaitingUser);
            assertTrue(session.recommendations.isEmpty());
            assertEquals(Set.of(1L), session.candidates.keySet());
            assertEquals(AgentState.PRESENT, session.state);
            assertEquals(session.history.size(), llm.requests.get(1).messages().size());
        }
    }

    @Test
    void cachedSearchRetrievalStillCountsTowardPerRoundCap() {
        AppConfig config = TestData.config().maxToolCallsPerRound(1).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products",
                            FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s2", "search_products",
                            FakeLlmClient.args("q", "هدیه")),
                    FakeLlmClient.call("c1", "list_categories", FakeLlmClient.args()));
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(1, api.searchCalls.size());
            assertEquals(0, callCount(api, "categories"));
            assertHistoryIds(session, List.of("s1", "s2", "c1"));
            assertTrue(parseTool(session, "s2").get("cached").asBoolean());
            JsonNode capped = parseTool(session, "c1");
            assertTrue(capped.has("error"));
            assertTrue(capped.get("error").asText().contains("at most 1 tool calls per round"));
        }
    }

    @Test
    void boundedExecutorRejectsSaturationWithControlledErrorsAndLaterRetrySucceeds() throws Exception {
        AppConfig config = TestData.config()
                .maxToolCallsPerRound(6)
                .maxConcurrentToolExecutions(1)
                .toolExecutionQueueCapacity(1)
                .build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResultsByQuery.put("هدیه", List.of(TestData.product(1, "کتاب", 150_000L)));
        api.searchResultsByQuery.put("کتاب", List.of(TestData.product(2, "دفتر", 120_000L)));
        api.searchResultsByQuery.put("دفتر", List.of(TestData.product(3, "مداد", 100_000L)));
        api.searchResultsByQuery.put("مداد", List.of(TestData.product(4, "پاک‌کن", 90_000L)));
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        api.searchEntered = entered;
        api.searchRelease = release;
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")),
                    FakeLlmClient.call("s2", "search_products", FakeLlmClient.args("q", "کتاب")),
                    FakeLlmClient.call("s3", "search_products", FakeLlmClient.args("q", "دفتر")),
                    FakeLlmClient.call("s4", "search_products", FakeLlmClient.args("q", "مداد")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s3r", "search_products", FakeLlmClient.args("q", "دفتر")));
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true))) {
            AgentSession session = agent.newSession();
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try {
                    agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");
                } catch (Throwable t) {
                    error.set(t);
                }
            }, "test-saturation-session");
            worker.start();
            boolean enteredOk;
            try {
                enteredOk = entered.await(3, TimeUnit.SECONDS);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (agent.toolExecutor().rejectedCount() < 2 && System.nanoTime() < deadline) {
                    Thread.onSpinWait();
                }
            } finally {
                release.countDown();
            }
            worker.join(5000);
            assertTrue(enteredOk, "first search should enter executor");
            assertEquals(2, agent.toolExecutor().rejectedCount());
            assertFalse(worker.isAlive(), "session must not hang");
            assertNull(error.get());

            assertHistoryIds(session, List.of("s1", "s2", "s3", "s4", "s3r"));
            assertFalse(parseTool(session, "s1").has("error"));
            assertFalse(parseTool(session, "s2").has("error"));
            for (String id : List.of("s3", "s4")) {
                JsonNode result = parseTool(session, id);
                assertTrue(result.has("error"));
                assertTrue(result.get("error").asText().contains("capacity"));
                assertFalse(result.asText().contains("Thread"));
            }
            assertFalse(parseTool(session, "s3r").has("error"));
            assertEquals(Set.of(1L, 2L, 3L), session.candidates.keySet());
            long q3Calls = api.searchCalls.stream().filter(c -> c.query().equals("دفتر")).count();
            long q4Calls = api.searchCalls.stream().filter(c -> c.query().equals("مداد")).count();
            assertEquals(1, q3Calls);
            assertEquals(0, q4Calls);
        }
    }

    @Test
    void executorRejectsBeyondQueueCapacityAndCloseCancelsPendingWork() throws Exception {
        AgentToolExecutor executor = new AgentToolExecutor(1, 1);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            CompletableFuture<String> first = executor.submit(() -> {
                started.countDown();
                awaitLatch(release);
                return "one";
            }).future();
            assertTrue(started.await(3, TimeUnit.SECONDS));
            CompletableFuture<String> second = executor.submit(() -> "two").future();
            AgentToolExecutor.Submission<String> third = executor.submit(() -> "three");
            assertFalse(third.accepted());
            ExecutionException rejected = assertThrows(ExecutionException.class,
                    () -> third.future().get(1, TimeUnit.SECONDS));
            assertInstanceOf(AgentToolExecutor.RejectedException.class, rejected.getCause());
            assertEquals(AgentToolExecutor.CAPACITY_ERROR, rejected.getCause().getMessage());

            executor.close();
            assertTrue(executor.isShutdown());
            assertTrue(first.isCompletedExceptionally());
            assertTrue(second.isCompletedExceptionally());
            ExecutionException firstClosed = assertThrows(ExecutionException.class,
                    () -> first.get(1, TimeUnit.SECONDS));
            assertEquals(AgentToolExecutor.SHUTDOWN_ERROR, firstClosed.getCause().getMessage());
            ExecutionException secondClosed = assertThrows(ExecutionException.class,
                    () -> second.get(1, TimeUnit.SECONDS));
            assertEquals(AgentToolExecutor.SHUTDOWN_ERROR, secondClosed.getCause().getMessage());

            AgentToolExecutor.Submission<String> afterClose = executor.submit(() -> "after");
            assertFalse(afterClose.accepted());
            ExecutionException closed = assertThrows(ExecutionException.class,
                    () -> afterClose.future().get(1, TimeUnit.SECONDS));
            assertEquals(AgentToolExecutor.SHUTDOWN_ERROR, closed.getCause().getMessage());
            executor.close();
        } finally {
            release.countDown();
            executor.close();
        }
        assertTrue(executor.maxConcurrent() == 1);
        assertTrue(executor.queueCapacity() == 1);
    }

    @Test
    void sessionReadCacheSharesInFlightSuccessAndDefensiveSnapshot() throws Exception {
        AgentToolExecutor executor = new AgentToolExecutor(2, 2);
        try {
            SessionReadCache<String, List<String>> cache = new SessionReadCache<>();
            AtomicInteger loads = new AtomicInteger();
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Supplier<List<String>> loader = () -> {
                loads.incrementAndGet();
                started.countDown();
                awaitLatch(release);
                return new ArrayList<>(List.of("a"));
            };

            SessionReadCache.Loaded<List<String>> first =
                    cache.getOrLoad("k", loader, List::copyOf, executor);
            assertFalse(first.reused());
            assertTrue(first.scheduled());
            assertTrue(started.await(3, TimeUnit.SECONDS));
            SessionReadCache.Loaded<List<String>> second =
                    cache.getOrLoad("k", loader, List::copyOf, executor);
            assertTrue(second.reused());
            assertFalse(second.scheduled());
            assertSame(first.future(), second.future());
            release.countDown();
            List<String> value1 = first.future().get(2, TimeUnit.SECONDS);
            List<String> value2 = second.future().get(2, TimeUnit.SECONDS);
            assertEquals(List.of("a"), value1);
            assertSame(value1, value2);
            assertEquals(1, loads.get());
            assertThrows(UnsupportedOperationException.class, () -> value1.add("b"));

            SessionReadCache.Loaded<List<String>> cached =
                    cache.getOrLoad("k", loader, List::copyOf, executor);
            assertTrue(cached.reused());
            assertFalse(cached.scheduled());
            assertEquals(1, loads.get());
            assertEquals(List.of("a"), cached.future().get(2, TimeUnit.SECONDS));
        } finally {
            executor.close();
        }
    }

    @Test
    void cursorSearchCacheKeysDifferByCursorShareInFlightAndClearOnReset() throws Exception {
        AgentToolExecutor executor = new AgentToolExecutor(3, 3);
        try {
            SessionReadCache<SessionReadCache.SearchKey, ProductSearchPage> cache =
                    new SessionReadCache<>();
            AtomicInteger loads = new AtomicInteger();
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch allStarted = new CountDownLatch(3);
            CountDownLatch release = new CountDownLatch(1);
            Supplier<ProductSearchPage> loader = () -> {
                loads.incrementAndGet();
                started.countDown();
                allStarted.countDown();
                awaitLatch(release);
                return new ProductSearchPage(List.of(), null, true);
            };
            SessionReadCache.SearchKey key101 =
                    new SessionReadCache.SearchKey("هدیه", 12, 0, 101);
            SessionReadCache.SearchKey key202 =
                    new SessionReadCache.SearchKey("هدیه", 12, 0, 202);
            SessionReadCache.SearchKey initial =
                    new SessionReadCache.SearchKey("هدیه", 12, 0, null);

            SessionReadCache.Loaded<ProductSearchPage> first =
                    cache.getOrLoad(key101, loader, p -> p, executor);
            assertTrue(started.await(3, TimeUnit.SECONDS));
            SessionReadCache.Loaded<ProductSearchPage> same =
                    cache.getOrLoad(key101, loader, p -> p, executor);
            assertTrue(same.reused());
            assertFalse(same.scheduled());
            assertSame(first.future(), same.future());

            SessionReadCache.Loaded<ProductSearchPage> otherCursor =
                    cache.getOrLoad(key202, loader, p -> p, executor);
            assertFalse(otherCursor.reused());
            assertTrue(otherCursor.scheduled());
            SessionReadCache.Loaded<ProductSearchPage> initialPage =
                    cache.getOrLoad(initial, loader, p -> p, executor);
            assertFalse(initialPage.reused());
            assertTrue(initialPage.scheduled());
            assertTrue(allStarted.await(3, TimeUnit.SECONDS));
            assertEquals(3, loads.get());

            release.countDown();
            first.future().get(2, TimeUnit.SECONDS);
            otherCursor.future().get(2, TimeUnit.SECONDS);
            initialPage.future().get(2, TimeUnit.SECONDS);
            SessionReadCache.Loaded<ProductSearchPage> cached =
                    cache.getOrLoad(key101, loader, p -> p, executor);
            assertTrue(cached.reused());
            assertNotNull(cached.future().get(2, TimeUnit.SECONDS));
            assertEquals(3, loads.get());

            cache.clear();
            SessionReadCache.Loaded<ProductSearchPage> afterReset =
                    cache.getOrLoad(key101, loader, p -> p, executor);
            assertFalse(afterReset.reused());
            assertTrue(afterReset.scheduled());
            afterReset.future().get(2, TimeUnit.SECONDS);
            assertEquals(4, loads.get());
        } finally {
            executor.close();
        }
    }

    @Test
    void sessionReadCacheSharesFailureDoesNotCacheItAndAllowsRetry() throws Exception {
        AgentToolExecutor executor = new AgentToolExecutor(2, 2);
        try {
            SessionReadCache<String, String> cache = new SessionReadCache<>();
            AtomicInteger loads = new AtomicInteger();
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Supplier<String> loader = () -> {
                int n = loads.incrementAndGet();
                if (n == 1) {
                    started.countDown();
                    awaitLatch(release);
                    throw new IllegalStateException("first failure");
                }
                return "ok";
            };

            SessionReadCache.Loaded<String> first =
                    cache.getOrLoad("k", loader, s -> s, executor);
            assertTrue(started.await(3, TimeUnit.SECONDS));
            SessionReadCache.Loaded<String> second =
                    cache.getOrLoad("k", loader, s -> s, executor);
            assertTrue(second.reused());
            assertSame(first.future(), second.future());
            release.countDown();
            ExecutionException error1 = assertThrows(ExecutionException.class,
                    () -> first.future().get(2, TimeUnit.SECONDS));
            ExecutionException error2 = assertThrows(ExecutionException.class,
                    () -> second.future().get(2, TimeUnit.SECONDS));
            assertEquals("first failure", error1.getCause().getMessage());
            assertEquals("first failure", error2.getCause().getMessage());
            assertEquals(1, loads.get());

            SessionReadCache.Loaded<String> retry =
                    cache.getOrLoad("k", loader, s -> s, executor);
            assertFalse(retry.reused());
            assertTrue(retry.scheduled());
            assertEquals("ok", retry.future().get(2, TimeUnit.SECONDS));
            assertEquals(2, loads.get());
            SessionReadCache.Loaded<String> cached =
                    cache.getOrLoad("k", loader, s -> s, executor);
            assertTrue(cached.reused());
            assertEquals("ok", cached.future().get(2, TimeUnit.SECONDS));
            assertEquals(2, loads.get());
        } finally {
            executor.close();
        }
    }

    @Test
    void clearWhileInFlightDoesNotPopulateStaleCacheValue() throws Exception {
        AgentToolExecutor executor = new AgentToolExecutor(2, 2);
        CountDownLatch release = new CountDownLatch(1);
        try {
            SessionReadCache<String, String> cache = new SessionReadCache<>();
            AtomicInteger loads = new AtomicInteger();
            CountDownLatch started = new CountDownLatch(1);
            Supplier<String> loader = () -> {
                int n = loads.incrementAndGet();
                if (n == 1) {
                    started.countDown();
                    awaitLatch(release);
                    return "old";
                }
                return "new";
            };
            SessionReadCache.Loaded<String> old =
                    cache.getOrLoad("k", loader, s -> s, executor);
            assertTrue(started.await(3, TimeUnit.SECONDS));
            cache.clear();
            SessionReadCache.Loaded<String> fresh =
                    cache.getOrLoad("k", loader, s -> s, executor);
            assertEquals("new", fresh.future().get(2, TimeUnit.SECONDS));
            release.countDown();
            assertEquals("old", old.future().get(2, TimeUnit.SECONDS));
            SessionReadCache.Loaded<String> after =
                    cache.getOrLoad("k", loader, s -> s, executor);
            assertTrue(after.reused());
            assertEquals("new", after.future().get(2, TimeUnit.SECONDS));
            assertEquals(2, loads.get());
        } finally {
            release.countDown();
            executor.close();
        }
    }

    @Test
    void closingAgentCancelsPendingToolWorkWithControlledError() throws Exception {
        AppConfig config = TestData.config()
                .maxToolCallsPerRound(1)
                .maxConcurrentToolExecutions(1)
                .toolExecutionQueueCapacity(1)
                .build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب", 150_000L));
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        api.searchEntered = entered;
        api.searchRelease = release;
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> idx == 0
                ? FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s1", "search_products",
                                FakeLlmClient.args("q", "هدیه")))
                : FakeLlmClient.text("پایانی"));
        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");
            } catch (Throwable t) {
                error.set(t);
            }
        }, "test-close-session");
        try {
            worker.start();
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            agent.close();
            worker.join(5000);
            assertFalse(worker.isAlive(), "session should finish after close");
            assertNull(error.get());
            assertEquals(AgentState.PRESENT, session.state);
            JsonNode result = parseTool(session, "s1");
            assertTrue(result.has("error"));
            assertTrue(result.get("error").asText().contains("shutting down"));
            assertFalse(result.asText().contains("shopping-agent-tool"));
        } finally {
            release.countDown();
            agent.close();
        }
    }

    @Test
    void executionSafetyConfigDefaultsParseAndRejectInvalidValues() {
        AppConfig defaults = AppConfig.fromEnv(Map.of());
        assertEquals(8, defaults.maxToolCallsPerRound);
        assertEquals(5, defaults.maxConcurrentToolExecutions);
        assertEquals(8, defaults.toolExecutionQueueCapacity);
        assertEquals(8, AppConfig.DEFAULT_MAX_TOOL_CALLS_PER_ROUND);

        AppConfig custom = AppConfig.fromEnv(Map.of(
                "MAX_TOOL_CALLS_PER_ROUND", " 3 ",
                "MAX_CONCURRENT_TOOL_EXECUTIONS", "2",
                "TOOL_EXECUTION_QUEUE_CAPACITY", "4"));
        assertEquals(3, custom.maxToolCallsPerRound);
        assertEquals(2, custom.maxConcurrentToolExecutions);
        assertEquals(4, custom.toolExecutionQueueCapacity);

        for (String name : List.of(
                "MAX_TOOL_CALLS_PER_ROUND",
                "MAX_CONCURRENT_TOOL_EXECUTIONS",
                "TOOL_EXECUTION_QUEUE_CAPACITY")) {
            for (String bad : List.of("0", "-1", "abc", "99999999999999")) {
                IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                        () -> AppConfig.fromEnv(Map.of(name, bad)), name + "=" + bad);
                assertTrue(error.getMessage().contains(name), error.getMessage());
            }
        }
        assertThrows(IllegalArgumentException.class,
                () -> TestData.config().maxToolCallsPerRound(0).build());
        assertThrows(IllegalArgumentException.class,
                () -> TestData.config().maxConcurrentToolExecutions(0).build());
        assertThrows(IllegalArgumentException.class,
                () -> TestData.config().toolExecutionQueueCapacity(0).build());
    }
}
