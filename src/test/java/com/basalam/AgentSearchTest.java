package com.basalam;

import com.basalam.agent.AgentSession;
import com.basalam.agent.AgentState;
import com.basalam.agent.ShoppingAgent;
import com.basalam.basalam.BasalamException;
import com.basalam.basalam.ProductSearchPage;
import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmToolCall;
import com.basalam.model.Category;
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
import java.util.Map;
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
    void saleabilityIsUnknownUntilDetailConfirmsIt() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(11).title("کالای بدون وضعیت فروش")
                .price(100_000L).inventory(5).build());
        api.searchResults.add(Product.builder().id(12).title("کالای قابل فروش")
                .price(100_000L).inventory(5).build());
        api.searchResults.add(Product.builder().id(13).title("جزئیات بدون وضعیت فروش")
                .price(100_000L).inventory(5).build());
        api.details.put(11L, Product.builder().id(11).title("کالای بدون وضعیت فروش")
                .price(100_000L).inventory(5).saleable(false).detailLoaded(true).build());
        api.details.put(12L, Product.builder().id(12).title("کالای قابل فروش")
                .price(100_000L).inventory(5).saleable(true).detailLoaded(true).build());
        api.details.put(13L, Product.builder().id(13).title("جزئیات بدون وضعیت فروش")
                .price(100_000L).inventory(5).detailLoaded(true).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 11)),
                    FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 12)),
                    FakeLlmClient.call("d3", "get_product_details", FakeLlmClient.args("product_id", 13)));
            default -> FakeLlmClient.text("نتیجه نهایی");
        });
        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

        JsonNode search = toolJson(session, "s1");
        assertEquals("search", search.get("source").asText());
        for (JsonNode p : search.get("products")) {
            assertTrue(p.has("saleable"));
            assertTrue(p.get("saleable").isNull());
            assertEquals("unknown", p.get("saleability").asText());
            assertFalse(p.has("purchasable"));
        }

        JsonNode excluded = toolJson(session, "d1");
        assertTrue(excluded.get("excluded").asBoolean());
        assertEquals("not saleable", excluded.get("reason").asText());
        assertFalse(session.candidates.containsKey(11L));

        JsonNode confirmed = toolJson(session, "d2");
        assertEquals(Boolean.TRUE, confirmed.get("saleable").asBoolean());
        assertEquals("confirmed_saleable", confirmed.get("saleability").asText());
        assertTrue(confirmed.get("detail_loaded").asBoolean());
        assertTrue(session.candidates.containsKey(12L));

        JsonNode stillUnknown = toolJson(session, "d3");
        assertTrue(stillUnknown.get("saleable").isNull());
        assertEquals("unknown", stillUnknown.get("saleability").asText());
        assertFalse(stillUnknown.has("purchasable"));
        assertTrue(session.candidates.containsKey(13L));
    }

    @Test
    void doesNotExecuteNewSearchAfterUniqueProductCapIsReached() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        for (long id = 1; id <= 100; id++) {
            api.searchResults.add(TestData.product(id, "محصول " + id, 100_000L));
        }
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s2", "search_products", FakeLlmClient.args("q", "کتاب")));
            default -> FakeLlmClient.text("پایانی");
        });
        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۵۰۰ هزار تومان");

        assertEquals(AgentState.PRESENT, session.state);
        assertEquals(1, api.searchCalls.size());
        assertEquals("هدیه", api.searchCalls.get(0).query());
        JsonNode second = toolJson(session, "s2");
        assertTrue(second.has("error"));
        assertTrue(second.get("error").asText().contains("cap"));
        assertEquals(100, session.seenProductIds.size());
        assertEquals(100, session.candidates.size());
    }

    @Test
    void searchForwardsRowsAndStartOffsets() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.honorRowsAndStart = true;
        api.searchResults.add(TestData.product(1, "اول", 100_000L));
        api.searchResults.add(TestData.product(2, "دوم", 100_000L));
        api.searchResults.add(TestData.product(3, "سوم", 100_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s1", "search_products",
                                FakeLlmClient.args("q", "هدیه", "rows", 1, "start", 1)));
            }
            return FakeLlmClient.text("پایانی");
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

        assertEquals(AgentState.PRESENT, session.state);
        assertEquals(List.of(new FakeBasalamApi.SearchCall("هدیه", 1, 1)), api.searchCalls);
        JsonNode result = toolJson(session, "s1");
        assertEquals(1, result.get("products").size());
        assertEquals(2L, result.get("products").get(0).get("id").asLong());
        assertEquals(1, session.seenProductIds.size());
    }

    @Test
    void deduplicatesAcrossQueriesAndDiscoversCategories() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResultsByQuery.put("هدیه", List.of(
                TestData.product(1, "کتاب هدیه", 100_000L),
                TestData.product(2, "دفتر هدیه", 120_000L)));
        api.searchResultsByQuery.put("کتاب", List.of(
                TestData.product(2, "دفتر هدیه", 120_000L),
                TestData.product(3, "کتاب داستان", 150_000L)));
        api.categories.add(new Category(5, "کتاب و لوازم‌التحریر", List.of(
                new Category(6, "کتاب", List.of()))));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s2", "search_products", FakeLlmClient.args("q", "کتاب")));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("c1", "list_categories", FakeLlmClient.args()));
            default -> FakeLlmClient.text("پایانی");
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

        assertEquals(2, api.searchCalls.size());
        assertEquals(3, session.seenProductIds.size());
        assertEquals(Set.of(1L, 2L, 3L), session.candidates.keySet());
        JsonNode second = toolJson(session, "s2");
        assertEquals(1, second.get("returned").asInt());
        assertEquals(3L, second.get("products").get(0).get("id").asLong());
        assertTrue(second.get("note").asText().contains("already-seen"));
        JsonNode categories = toolJson(session, "c1");
        assertEquals(5L, categories.get("categories").get(0).get("id").asLong());
        assertEquals(6L, categories.get("categories").get(0).get("children").get(0).get("id").asLong());
    }

    @Test
    void fallbackSearchReportsListingSourceWithoutFollowingNextCursor() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchFallback = true;
        api.searchNextCursor = 302;
        api.searchResults.add(TestData.product(21, "محصول جایگزین", 100_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> idx == 0
                ? FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")))
                : FakeLlmClient.text("پایانی"));

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

        assertEquals(1, api.searchCalls.size());
        JsonNode result = toolJson(session, "s1");
        assertEquals("listing_fallback", result.get("source").asText());
        assertEquals(302, result.get("next_cursor").asInt());
        assertEquals(1, result.get("returned").asInt());
        assertEquals(21L, result.get("products").get(0).get("id").asLong());
    }

    @Test
    void cursorPageFailureIsNotCachedAndSuccessfulRetryIsCached() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.cursorPages.put(101, new ProductSearchPage(
                List.of(TestData.product(1, "کتاب", 100_000L)), null, true));
        api.cursorErrors.put(101, new BasalamException(
                BasalamException.Kind.HTTP, "synthetic cursor failure"));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("c1", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 101)));
            case 1 -> {
                api.cursorErrors.remove(101);
                yield FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("c2", "search_products",
                                FakeLlmClient.args("q", "هدیه", "cursor", 101)));
            }
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("c3", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 101)));
            default -> FakeLlmClient.text("پایانی");
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

        assertEquals(2, api.cursorCalls.size());
        assertTrue(toolJson(session, "c1").has("error"));
        assertFalse(toolJson(session, "c2").has("error"));
        assertFalse(toolJson(session, "c2").has("cached"));
        assertTrue(toolJson(session, "c3").get("cached").asBoolean());
        assertEquals(1L, toolJson(session, "c2").get("products").get(0).get("id").asLong());
    }

    @Test
    void cursorContinuationUsesListingPathAndExposesNextCursorToLlm() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchFallback = true;
        api.searchNextCursor = 101;
        api.searchResults.add(TestData.product(1, "صفحه اول", 100_000L));
        api.cursorPages.put(101, new ProductSearchPage(
                List.of(TestData.product(2, "صفحه دوم", 100_000L)), 202, true));
        api.cursorPages.put(202, new ProductSearchPage(
                List.of(TestData.product(3, "صفحه سوم", 100_000L)), null, true));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s2", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 101)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s3", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 202)));
            default -> FakeLlmClient.text("پایانی");
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

        assertEquals(1, api.searchCalls.size());
        assertEquals(2, api.cursorCalls.size());
        assertEquals(new FakeBasalamApi.CursorCall("هدیه", 12, 101), api.cursorCalls.get(0));
        assertEquals(new FakeBasalamApi.CursorCall("هدیه", 12, 202), api.cursorCalls.get(1));

        JsonNode first = toolJson(session, "s1");
        assertEquals("listing_fallback", first.get("source").asText());
        assertEquals(101, first.get("next_cursor").asInt());
        assertEquals(1L, first.get("products").get(0).get("id").asLong());

        JsonNode second = toolJson(session, "s2");
        assertEquals("listing_cursor", second.get("source").asText());
        assertEquals(202, second.get("next_cursor").asInt());
        assertEquals(1, second.get("returned").asInt());
        assertEquals(2L, second.get("products").get(0).get("id").asLong());

        JsonNode third = toolJson(session, "s3");
        assertEquals("listing_cursor", third.get("source").asText());
        assertFalse(third.has("next_cursor"));
        assertEquals(3L, third.get("products").get(0).get("id").asLong());
        assertEquals(Set.of(1L, 2L, 3L), session.candidates.keySet());
    }

    @Test
    void cursorPagesDeduplicateProductsAcrossPages() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchFallback = true;
        api.searchNextCursor = 101;
        api.searchResults.add(TestData.product(1, "کتاب", 100_000L));
        api.searchResults.add(TestData.product(2, "دفتر", 100_000L));
        api.cursorPages.put(101, new ProductSearchPage(List.of(
                TestData.product(2, "دفتر", 100_000L),
                TestData.product(3, "مداد", 100_000L)), null, true));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s2", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 101)));
            default -> FakeLlmClient.text("پایانی");
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

        assertEquals(3, session.seenProductIds.size());
        assertEquals(Set.of(1L, 2L, 3L), session.candidates.keySet());
        JsonNode second = toolJson(session, "s2");
        assertEquals(1, second.get("returned").asInt());
        assertEquals(3L, second.get("products").get(0).get("id").asLong());
        assertTrue(second.get("note").asText().contains("already-seen"));
    }

    @Test
    void cursorPageCacheSharesInFlightAndIsIsolatedAndResetPerSession() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.cursorPages.put(101, new ProductSearchPage(
                List.of(TestData.product(1, "کتاب", 100_000L)), null, true));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("c1", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 101)),
                    FakeLlmClient.call("c2", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 101)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("c3", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 101)));
            case 4 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("c4", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 101)));
            default -> FakeLlmClient.text("پایانی");
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession first = agent.newSession();
        agent.startNewRequest(first, "هدیه تا ۲۰۰ هزار تومان");

        assertEquals(1, api.cursorCalls.size());
        assertFalse(toolJson(first, "c1").has("error"));
        assertTrue(toolJson(first, "c2").get("cached").asBoolean());
        assertEquals(1L, toolJson(first, "c1").get("products").get(0).get("id").asLong());

        AgentSession second = agent.newSession();
        agent.startNewRequest(second, "هدیه تا ۲۰۰ هزار تومان");
        assertEquals(2, api.cursorCalls.size());
        assertFalse(toolJson(second, "c3").has("cached"));

        agent.startNewRequest(first, "هدیه تا ۲۰۰ هزار تومان");
        assertEquals(3, api.cursorCalls.size());
        assertFalse(toolJson(first, "c4").has("cached"));
    }

    @Test
    void capIsEnforcedAcrossCursorPagesAndBlocksNewUncachedPage() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchFallback = true;
        api.searchNextCursor = 101;
        for (long id = 1; id <= 60; id++) {
            api.searchResults.add(TestData.product(id, "محصول " + id, 100_000L));
        }
        List<Product> secondPage = new ArrayList<>();
        for (long id = 61; id <= 120; id++) {
            secondPage.add(TestData.product(id, "محصول " + id, 100_000L));
        }
        api.cursorPages.put(101, new ProductSearchPage(secondPage, 202, true));
        api.cursorPages.put(202, new ProductSearchPage(
                List.of(TestData.product(121, "محصول 121", 100_000L)), null, true));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s2", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 101)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s3", "search_products",
                            FakeLlmClient.args("q", "هدیه", "cursor", 202)));
            default -> FakeLlmClient.text("پایانی");
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۵۰۰ هزار تومان");

        assertEquals(1, api.searchCalls.size());
        assertEquals(1, api.cursorCalls.size());
        assertEquals(100, session.seenProductIds.size());
        assertEquals(100, session.candidates.size());
        JsonNode second = toolJson(session, "s2");
        assertEquals(100, second.get("seen_unique").asInt());
        assertTrue(second.get("note").asText().contains("cap"));
        JsonNode blocked = toolJson(session, "s3");
        assertTrue(blocked.has("error"));
        assertTrue(blocked.get("error").asText().contains("cap"));
    }

    @Test
    void parallelSearchAndCursorPageCannotRegisterMoreThanHundredProducts() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        for (long id = 1; id <= 60; id++) {
            api.searchResults.add(TestData.product(id, "محصول " + id, 100_000L));
        }
        List<Product> cursorPage = new ArrayList<>();
        for (long id = 61; id <= 120; id++) {
            cursorPage.add(TestData.product(id, "محصول " + id, 100_000L));
        }
        api.cursorPages.put(101, new ProductSearchPage(cursorPage, null, true));
        CyclicBarrier barrier = new CyclicBarrier(2);
        api.searchBarrier = barrier;
        api.cursorBarrier = barrier;
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> idx == 0
                ? FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")),
                        FakeLlmClient.call("c1", "search_products",
                                FakeLlmClient.args("q", "هدیه", "cursor", 101)))
                : FakeLlmClient.text("پایانی"));

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۵۰۰ هزار تومان");

        assertEquals(1, api.searchCalls.size());
        assertEquals(1, api.cursorCalls.size());
        assertEquals(100, session.seenProductIds.size());
        assertEquals(100, session.candidates.size());
        assertFalse(toolJson(session, "s1").has("error"));
        assertFalse(toolJson(session, "c1").has("error"));
    }

    private static JsonNode toolJson(AgentSession session, String toolCallId) {
        for (LlmMessage m : session.history) {
            if ("tool".equals(m.role()) && toolCallId.equals(m.toolCallId())) {
                return Json.parse(m.content());
            }
        }
        throw new AssertionError("Missing tool result " + toolCallId);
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
        assertEquals("RIAL", json.get("price_unit").asText());
        assertEquals("IRR", json.get("currency").asText());
        assertEquals("ریال", json.get("currency_label").asText());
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
        api.details.put(1L, Product.builder().id(1L).title("هدیه یک").price(150_000L)
                .inventory(5).saleable(true).detailLoaded(true).build());
        api.details.put(2L, Product.builder().id(2L).title("هدیه دو").price(180_000L)
                .inventory(5).saleable(true).detailLoaded(true).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s0", "search_products", FakeLlmClient.args("q", "هدیه")));
            }
            if (idx == 1) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 1)),
                        FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 2)));
            }
            return FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s" + idx, "search_products", FakeLlmClient.args("q", "هدیه")));
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

        assertEquals(AgentState.PRESENT, session.state);
        assertEquals(6, session.searchRounds);
        assertEquals(6, llm.requests.size());
        assertEquals(2, session.detailedProducts.size());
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
        api.details.put(1L, Product.builder().id(1L).title("هدیه یک").price(150_000L)
                .inventory(5).saleable(true).detailLoaded(true).build());
        api.details.put(2L, Product.builder().id(2L).title("هدیه دو").price(180_000L)
                .inventory(5).saleable(true).detailLoaded(true).build());
        AtomicLong clock = new AtomicLong(0);
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            clock.addAndGet(400_000_000L); // each LLM round takes 400ms
            if (idx == 0) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s0", "search_products", FakeLlmClient.args("q", "هدیه")));
            }
            if (idx == 1) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 1)),
                        FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 2)));
            }
            return FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s" + idx, "search_products", FakeLlmClient.args("q", "هدیه")));
        });
        PaymentService paymentService = new PaymentService(config, new RecordingGateway(true),
                new PaymentAttemptLog(tempDir.resolve("deadline-attempts.log")));
        ShoppingAgent agent = new ShoppingAgent(config, llm, api, new RecordingGateway(true), paymentService, clock::get);
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

        assertEquals(AgentState.PRESENT, session.state);
        assertEquals(3, session.searchRounds);
        assertEquals(3, llm.requests.size());
        assertEquals(2, session.detailedProducts.size());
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

    @Test
    void strictValidationRejectsInvalidCallsAcrossAllToolsWithoutApiOrSecretLeak() {
        String llmSecret = "llm-secret-key-xyz";
        String basalamSecret = "basalam-secret-token-xyz";
        String refreshSecret = "basalam-refresh-secret-xyz";
        String argMarker = "SECRET_ARG_MARKER";
        AppConfig config = TestData.config()
                .llmApiKey(llmSecret)
                .basalamToken(basalamSecret)
                .basalamRefreshToken(refreshSecret)
                .maxToolCallsPerRound(40)
                .build();
        FakeBasalamApi api = new FakeBasalamApi();
        String h = "ه";
        List<LlmToolCall> invalidCalls = List.of(
                FakeLlmClient.call("bad-search-extra", "search_products",
                        FakeLlmClient.args("q", "هدیه", "filter", "x")),
                FakeLlmClient.call("bad-search-json", "search_products", "{not-json"),
                FakeLlmClient.call("bad-search-nonobject", "search_products", "[1,2]"),
                FakeLlmClient.call("bad-search-persian", "search_products",
                        FakeLlmClient.args("q", "gift")),
                FakeLlmClient.call("bad-search-long", "search_products",
                        FakeLlmClient.args("q", h.repeat(201))),
                FakeLlmClient.call("bad-search-secret", "search_products",
                        FakeLlmClient.args("q", h + argMarker.repeat(20))),
                FakeLlmClient.call("bad-search-rows-low", "search_products",
                        FakeLlmClient.args("q", "هدیه", "rows", 0)),
                FakeLlmClient.call("bad-search-rows-high", "search_products",
                        FakeLlmClient.args("q", "هدیه", "rows", 51)),
                FakeLlmClient.call("bad-search-rows-type", "search_products",
                        FakeLlmClient.args("q", "هدیه", "rows", "12")),
                FakeLlmClient.call("bad-search-start-low", "search_products",
                        FakeLlmClient.args("q", "هدیه", "start", -1)),
                FakeLlmClient.call("bad-search-start-high", "search_products",
                        FakeLlmClient.args("q", "هدیه", "start", 1001)),
                FakeLlmClient.call("bad-search-cursor-zero", "search_products",
                        FakeLlmClient.args("q", "هدیه", "cursor", 0)),
                FakeLlmClient.call("bad-search-cursor-type", "search_products",
                        FakeLlmClient.args("q", "هدیه", "cursor", "302")),
                FakeLlmClient.call("bad-search-cursor-start", "search_products",
                        FakeLlmClient.args("q", "هدیه", "cursor", 302, "start", 1)),
                FakeLlmClient.call("bad-cat-field", "list_categories",
                        FakeLlmClient.args("x", 1)),
                FakeLlmClient.call("bad-details-missing", "get_product_details",
                        FakeLlmClient.args()),
                FakeLlmClient.call("bad-details-type", "get_product_details",
                        FakeLlmClient.args("product_id", "1")),
                FakeLlmClient.call("bad-details-candidate", "get_product_details",
                        FakeLlmClient.args("product_id", 999)),
                FakeLlmClient.call("bad-shipping-zero", "get_shipping_info",
                        FakeLlmClient.args("product_id", 0)),
                FakeLlmClient.call("bad-shipping-extra", "get_shipping_info",
                        FakeLlmClient.args("product_id", 1, "extra", true)),
                FakeLlmClient.call("bad-ask-blank", "ask_user",
                        FakeLlmClient.args("question", "   ")),
                FakeLlmClient.call("bad-ask-persian", "ask_user",
                        FakeLlmClient.args("question", "Why?")),
                FakeLlmClient.call("bad-ask-long", "ask_user",
                        FakeLlmClient.args("question", h.repeat(501))),
                FakeLlmClient.call("bad-rec-empty", "recommend",
                        FakeLlmClient.args("products", List.of())),
                FakeLlmClient.call("bad-rec-many", "recommend",
                        FakeLlmClient.args("products", List.of(
                                Map.of("product_id", 1, "reason", "مناسب"),
                                Map.of("product_id", 2, "reason", "خوب"),
                                Map.of("product_id", 3, "reason", "ارزان"),
                                Map.of("product_id", 4, "reason", "سریع")))),
                FakeLlmClient.call("bad-rec-dup", "recommend",
                        FakeLlmClient.args("products", List.of(
                                Map.of("product_id", 1, "reason", "مناسب"),
                                Map.of("product_id", 1, "reason", "خوب")))),
                FakeLlmClient.call("bad-rec-nonobject", "recommend",
                        FakeLlmClient.args("products", List.of("x"))),
                FakeLlmClient.call("bad-rec-missing-reason", "recommend",
                        FakeLlmClient.args("products", List.of(Map.of("product_id", 1)))),
                FakeLlmClient.call("bad-rec-nonpersian", "recommend",
                        FakeLlmClient.args("products", List.of(
                                Map.of("product_id", 1, "reason", "good")))),
                FakeLlmClient.call("bad-rec-candidate", "recommend",
                        FakeLlmClient.args("products", List.of(
                                Map.of("product_id", 1, "reason", "مناسب")))),
                FakeLlmClient.call("unknown-tool", "delete_everything",
                        FakeLlmClient.args()));

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(10, 5, invalidCalls.toArray(new LlmToolCall[0]));
            }
            return FakeLlmClient.text("پایانی");
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه");

        assertTrue(api.calls.isEmpty());
        assertTrue(api.searchQueries.isEmpty());
        assertTrue(api.detailIds.isEmpty());
        assertEquals(AgentState.PRESENT, session.state);
        assertTrue(session.candidates.isEmpty());
        assertTrue(session.recommendations.isEmpty());
        assertTrue(session.detailRequested.isEmpty());
        assertEquals(0, session.askUserCount);

        List<LlmMessage> toolMessages = session.history.stream()
                .filter(m -> "tool".equals(m.role())).toList();
        assertEquals(invalidCalls.size(), toolMessages.size());
        StringBuilder allErrors = new StringBuilder();
        for (int i = 0; i < invalidCalls.size(); i++) {
            LlmMessage tool = toolMessages.get(i);
            assertEquals(invalidCalls.get(i).id(), tool.toolCallId());
            JsonNode error = Json.parse(tool.content());
            assertTrue(error.has("error") && !error.get("error").asText().isBlank());
            allErrors.append(tool.content()).append('\n');
            String content = tool.content();
            assertFalse(content.contains(llmSecret));
            assertFalse(content.contains(basalamSecret));
            assertFalse(content.contains(refreshSecret));
            assertFalse(content.contains(argMarker));
            assertFalse(content.contains("Bearer"));
        }
        String errors = allErrors.toString();
        assertTrue(errors.contains("Unknown field"));
        assertTrue(errors.contains("Invalid JSON arguments"));
        assertTrue(errors.contains("Persian"));
        assertTrue(errors.contains("rows must be between 1 and 50"));
        assertTrue(errors.contains("start must be between 0 and 1000"));
        assertTrue(errors.contains("cursor must be a positive integer"));
        assertTrue(errors.contains("cursor continuation cannot be combined with a non-zero start"));
        assertTrue(errors.contains("product_id must be a positive integer"));
        assertTrue(errors.contains("Unknown tool"));
        assertTrue(errors.contains("at most 3 products may be recommended"));
        assertTrue(errors.contains("duplicate product_id in recommendations"));

        LlmMessage assistantWithCalls = session.history.stream()
                .filter(m -> "assistant".equals(m.role()) && !m.toolCalls().isEmpty())
                .findFirst().orElseThrow();
        assertEquals(
                invalidCalls.stream().map(LlmToolCall::id).toList(),
                assistantWithCalls.toolCalls().stream().map(LlmToolCall::id).toList());
        assertEquals(session.history.size(), llm.requests.get(1).messages().size());
    }

    @Test
    void validCallsForEveryRegisteredToolPreserveIdsAndHistory() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        api.categories.add(new Category(5, "دسته‌بندی", List.of()));

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("id-search", "search_products",
                                FakeLlmClient.args("q", "هدیه", "rows", 1, "start", 0)));
            }
            if (idx == 1) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("id-cat", "list_categories", FakeLlmClient.args()),
                        FakeLlmClient.call("id-detail", "get_product_details",
                                FakeLlmClient.args("product_id", 1)),
                        FakeLlmClient.call("id-ship", "get_shipping_info",
                                FakeLlmClient.args("product_id", 1)));
            }
            if (idx == 2) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("id-ask", "ask_user",
                                FakeLlmClient.args("question", "بودجه شما چقدر است؟")));
            }
            if (idx == 3) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("id-rec", "recommend",
                                FakeLlmClient.args("products", List.of(
                                        Map.of("product_id", 1, "reason", "مناسب و ارزان")))));
            }
            throw new AssertionError("unexpected LLM call " + idx);
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه");

        assertTrue(session.awaitingUser);
        assertEquals(AgentState.UNDERSTAND, session.state);
        assertTrue(api.calls.contains("categories"));
        assertTrue(api.calls.contains("details:1"));
        assertTrue(api.calls.contains("shipping:1"));
        assertTrue(api.searchQueries.contains("هدیه"));
        assertEquals(List.of(1L), api.detailIds);

        agent.handleUserReply(session, "تا ۳۰۰ هزار تومان");

        assertEquals(AgentState.PRESENT, session.state);
        assertEquals(1, session.recommendations.size());
        assertEquals("مناسب و ارزان", session.recommendations.get(0).reason());
        assertEquals(4, llm.requests.size());

        List<String> assistantIds = new ArrayList<>();
        List<String> toolResultIds = new ArrayList<>();
        String askResult = null;
        String recommendResult = null;
        for (LlmMessage m : session.history) {
            if ("assistant".equals(m.role())) {
                for (LlmToolCall call : m.toolCalls()) {
                    assistantIds.add(call.id());
                }
            }
            if ("tool".equals(m.role())) {
                toolResultIds.add(m.toolCallId());
                if ("id-ask".equals(m.toolCallId())) askResult = m.content();
                if ("id-rec".equals(m.toolCallId())) recommendResult = m.content();
            }
        }
        assertEquals(List.of("id-search", "id-cat", "id-detail", "id-ship", "id-ask", "id-rec"),
                assistantIds);
        assertEquals(assistantIds, toolResultIds);
        assertEquals("waiting_for_user", Json.parse(askResult).get("status").asText());
        assertEquals("presented", Json.parse(recommendResult).get("status").asText());
    }

    @Test
    void configuredLimitsAreReflectedInAgentSchemasAndValidation() {
        AppConfig config = TestData.config()
                .maxRecommendations(2)
                .maxDetailFetches(2)
                .build();
        FakeBasalamApi api = new FakeBasalamApi();
        for (long id = 1; id <= 3; id++) {
            api.searchResults.add(TestData.product(id, "هدیه " + id, 100_000L));
        }

        AtomicReference<String> detailLimitError = new AtomicReference<>();
        AtomicReference<String> recommendLimitError = new AtomicReference<>();
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s", "search_products",
                                FakeLlmClient.args("q", "هدیه")));
            }
            if (idx == 1) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("d1", "get_product_details",
                                FakeLlmClient.args("product_id", 1)),
                        FakeLlmClient.call("d2", "get_product_details",
                                FakeLlmClient.args("product_id", 2)),
                        FakeLlmClient.call("d3", "get_product_details",
                                FakeLlmClient.args("product_id", 3)));
            }
            if (idx == 2) {
                for (LlmMessage m : req.messages()) {
                    if ("tool".equals(m.role()) && m.content() != null
                            && m.content().contains("detail fetch limit")) {
                        detailLimitError.set(m.content());
                    }
                }
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("r-too-many", "recommend",
                                FakeLlmClient.args("products", List.of(
                                        Map.of("product_id", 1, "reason", "مناسب"),
                                        Map.of("product_id", 2, "reason", "خوب"),
                                        Map.of("product_id", 3, "reason", "ارزان")))));
            }
            if (idx == 3) {
                recommendLimitError.set(FakeLlmClient.lastToolContent(req));
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("r-ok", "recommend",
                                FakeLlmClient.args("products", List.of(
                                        Map.of("product_id", 1, "reason", "مناسب"),
                                        Map.of("product_id", 2, "reason", "خوب")))));
            }
            throw new AssertionError("unexpected LLM call " + idx);
        });

        ShoppingAgent agent = agent(config, llm, api, new RecordingGateway(true));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

        assertEquals(AgentState.PRESENT, session.state);
        assertEquals(2, session.recommendations.size());
        assertEquals(2, api.detailIds.size());
        assertTrue(detailLimitError.get() != null
                && detailLimitError.get().contains("detail fetch limit reached (2)"));
        assertTrue(recommendLimitError.get() != null
                && recommendLimitError.get().contains("at most 2 products may be recommended"));

        List<com.basalam.llm.LlmTool> tools = llm.requests.get(0).tools();
        var detailsTool = tools.stream()
                .filter(t -> "get_product_details".equals(t.name()))
                .findFirst().orElseThrow();
        assertTrue(detailsTool.description().contains("2 detail fetches"));
        var recommendTool = tools.stream()
                .filter(t -> "recommend".equals(t.name()))
                .findFirst().orElseThrow();
        JsonNode recommendSchema = Json.parse(Json.write(recommendTool.parameters()));
        assertEquals(2, recommendSchema.path("properties").path("products").path("maxItems").asInt());
    }
}
