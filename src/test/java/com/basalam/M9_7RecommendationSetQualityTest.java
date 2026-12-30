package com.basalam;

import com.basalam.agent.AgentSession;
import com.basalam.agent.AgentState;
import com.basalam.agent.Recommendation;
import com.basalam.agent.ShoppingAgent;
import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.config.PriceUnit;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmRequest;
import com.basalam.llm.LlmResponse;
import com.basalam.llm.LlmTool;
import com.basalam.llm.LlmToolCall;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Milestone 9.7 deterministic offline coverage for intelligent recommendation-set quality:
 * whole-set self-evaluation contract, exploratory searching when alternatives exist, accepting
 * intentionally similar same-type sets, distinguishing narrow-request options, rejecting
 * relevance/budget sacrifices, and enforcing detail-confirmed saleability for diverse sets.
 */
class M9_7RecommendationSetQualityTest {
    @TempDir
    Path tempDir;

    private ShoppingAgent agent(AppConfig config, FakeLlmClient llm, FakeBasalamApi api) {
        CheckoutGateway gateway = new RecordingGateway(true);
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("attempts-" + System.nanoTime() + ".log")));
        return new ShoppingAgent(config, llm, api, gateway, paymentService, System::nanoTime);
    }

    private static AppConfig rialConfig() {
        return TestData.config().priceUnit(PriceUnit.RIAL).maxLlmRounds(8).maxDetailFetches(6).build();
    }

    private static Product searchProduct(long id, String title, String category, long price) {
        return Product.builder()
                .id(id)
                .title(title)
                .price(price)
                .rating(4.5)
                .reviewCount(12)
                .inventory(5)
                .canAddToCart(true)
                .imageUrl("https://example.test/img/" + id + ".jpg")
                .productUrl("https://basalam.com/p/" + id)
                .vendorName("فروشنده " + id)
                .categoryTitle(category)
                .preparationDays(2)
                .freeShipping(false)
                .build();
    }

    private static Product detailProduct(long id, String title, String category, long price,
                                         String description) {
        return Product.builder()
                .id(id)
                .title(title)
                .price(price)
                .rating(4.5)
                .reviewCount(12)
                .inventory(5)
                .canAddToCart(true)
                .saleable(true)
                .showable(true)
                .available(true)
                .published(true)
                .imageUrl("https://example.test/img/" + id + ".jpg")
                .productUrl("https://basalam.com/p/" + id)
                .vendorName("فروشنده " + id)
                .categoryTitle(category)
                .preparationDays(2)
                .freeShipping(false)
                .description(description)
                .detailLoaded(true)
                .build();
    }

    private static Product unconfirmedDetailProduct(long id, String title, String category, long price,
                                                    String description) {
        return Product.builder()
                .id(id)
                .title(title)
                .price(price)
                .rating(4.5)
                .reviewCount(12)
                .inventory(5)
                .canAddToCart(true)
                .showable(true)
                .available(true)
                .published(true)
                .imageUrl("https://example.test/img/" + id + ".jpg")
                .productUrl("https://basalam.com/p/" + id)
                .vendorName("فروشنده " + id)
                .categoryTitle(category)
                .preparationDays(2)
                .freeShipping(false)
                .description(description)
                .detailLoaded(true)
                .build();
    }

    private static JsonNode toolJson(AgentSession session, String id) {
        for (LlmMessage message : session.history) {
            if ("tool".equals(message.role()) && id.equals(message.toolCallId())) {
                return Json.parse(message.content());
            }
        }
        throw new AssertionError("No tool result for " + id);
    }

    @SafeVarargs
    private static LlmToolCall recommendCall(String id, Map<String, Object>... items) {
        return FakeLlmClient.call(id, "recommend", FakeLlmClient.args("products", List.of(items)));
    }

    private static void assertWholeSetEvaluationContract(LlmRequest request) {
        LlmMessage system = request.messages().get(0);
        assertEquals("system", system.role());
        String prompt = system.content();
        assertTrue(prompt.contains("before calling recommend"), "missing pre-recommend self-evaluation");
        assertTrue(prompt.contains("complete recommendation set"));
        assertTrue(prompt.contains("meaningful semantic diversity"));
        assertTrue(prompt.contains("not merely a different brand, seller, price, color, or minor spec"));
        assertTrue(prompt.contains("category label alone"));
        assertTrue(prompt.contains("never a rigid category-ID or category-count rule"));
        assertTrue(prompt.contains("essentially the same product"));
        assertTrue(prompt.contains("easiest-to-find"));
        assertTrue(prompt.contains("Would a user expecting alternatives be disappointed"));
        assertTrue(prompt.contains("Could another useful search improve the set"));
        assertTrue(prompt.contains("Relevance always outranks diversity"));
        assertTrue(prompt.contains("explicit same-product-type request"));
        assertTrue(prompt.contains("similar products are allowed"));
        assertTrue(prompt.contains("alternatives are unavailable"));
        assertTrue(prompt.contains("do not expose chain-of-thought"));
        assertTrue(prompt.contains("never pad results with bad matches"));

        LlmTool recommendTool = request.tools().stream()
                .filter(t -> "recommend".equals(t.name()))
                .findFirst()
                .orElseThrow();
        String description = recommendTool.description();
        assertTrue(description.contains("complete recommendation set"));
        assertTrue(description.contains("meaningful diversity of product type/use/value"));
        assertTrue(description.contains("search further before finalizing"));
        assertTrue(description.contains("never pad with unrelated or over-budget products"));
        assertTrue(description.contains("narrow or explicit same-product-type requests"));
        assertTrue(description.contains("concrete supporting evidence"));
        assertTrue(description.contains("material tradeoff or uncertainty"));
        assertTrue(description.contains("is_saleable=true"));
        assertTrue(description.contains("numeric score"));
        assertTrue(description.contains("Keep this set self-evaluation internal"));

        JsonNode schema = Json.parse(Json.write(recommendTool.parameters()));
        String reasonDescription = schema.path("properties").path("products").path("items")
                .path("properties").path("reason").path("description").asText();
        assertTrue(reasonDescription.contains("distinct role or meaningful difference"));
        // Internal self-evaluation must stay internal: no new chain-of-thought/category arguments.
        assertEquals(1, schema.path("properties").size());
        assertTrue(schema.path("properties").has("products"));
        JsonNode itemProperties = schema.path("properties").path("products").path("items").path("properties");
        assertEquals(2, itemProperties.size());
        assertTrue(itemProperties.has("product_id"));
        assertTrue(itemProperties.has("reason"));
        assertFalse(itemProperties.has("self_evaluation"));
        assertFalse(itemProperties.has("category"));
    }

    @Test
    void promptAndRecommendContractRequireInternalWholeSetEvaluationWithoutCategoryCountRules() {
        AppConfig config = rialConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            assertWholeSetEvaluationContract(req);
            return FakeLlmClient.text("پایانی");
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "یک هدیه مناسب می‌خواهم");
            assertEquals(1, llm.requests.size());
            assertWholeSetEvaluationContract(llm.requests.get(0));
        }
    }

    @Test
    void scenarioA_similarProductsTriggerTargetedAlternativeSearchesAndVariedRelevantSet() {
        AppConfig config = rialConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        String category = "لوازم کوهنوردی";

        Product flashlight1 = searchProduct(1L, "چراغ قوه کوهنوردی", category, 4_000_000L);
        Product flashlight2 = searchProduct(2L, "چراغ قوه کوهنوردی مدل دوم", category, 4_500_000L);
        Product flashlight3 = searchProduct(3L, "چراغ قوه کوهنوردی مدل سوم", category, 5_000_000L);
        Product compass = searchProduct(4L, "قطب نما کوهنوردی", category, 3_500_000L);
        Product socks = searchProduct(5L, "جوراب کوهنوردی", category, 1_200_000L);
        api.searchResultsByQuery.put("هدیه کوهنوردی", List.of(flashlight1, flashlight2, flashlight3));
        api.searchResultsByQuery.put("قطب نما کوهنوردی", List.of(compass));
        api.searchResultsByQuery.put("جوراب کوهنوردی", List.of(socks));
        api.details.put(1L, detailProduct(1L, "چراغ قوه کوهنوردی", category, 4_000_000L,
                "چراغ قوه با نور قوی برای مسیرهای تاریک"));
        api.details.put(2L, detailProduct(2L, "چراغ قوه کوهنوردی مدل دوم", category, 4_500_000L,
                "چراغ قوه با نور قوی برای مسیرهای تاریک"));
        api.details.put(3L, detailProduct(3L, "چراغ قوه کوهنوردی مدل سوم", category, 5_000_000L,
                "چراغ قوه با نور قوی برای مسیرهای تاریک"));
        api.details.put(4L, detailProduct(4L, "قطب نما کوهنوردی", category, 3_500_000L,
                "قطب نمای جیبی و سبک برای مسیرهای کوهستان"));
        api.details.put(5L, detailProduct(5L, "جوراب کوهنوردی", category, 1_200_000L,
                "جوراب گرم و ضخیم برای مسیرهای کوهستان"));

        String reasonFlashlight = "چراغ قوه با نور قوی برای مسیرهای تاریک مناسب است";
        String reasonCompass = "قطب نما جیبی و سبک برای مسیرهای کوهستان مناسب است";
        String reasonSocks = "جوراب گرم و ضخیم برای مسیرهای کوهستان مناسب است";
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> {
                assertWholeSetEvaluationContract(req);
                yield FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s1", "search_products",
                                FakeLlmClient.args("q", "هدیه کوهنوردی")));
            }
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 1L)),
                    FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 2L)),
                    FakeLlmClient.call("d3", "get_product_details", FakeLlmClient.args("product_id", 3L)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s2", "search_products",
                            FakeLlmClient.args("q", "قطب نما کوهنوردی")));
            case 3 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s3", "search_products",
                            FakeLlmClient.args("q", "جوراب کوهنوردی")));
            case 4 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d4", "get_product_details", FakeLlmClient.args("product_id", 4L)),
                    FakeLlmClient.call("d5", "get_product_details", FakeLlmClient.args("product_id", 5L)));
            case 5 -> FakeLlmClient.toolCalls(10, 5,
                    recommendCall("r1",
                            Map.of("product_id", 1L, "reason", reasonFlashlight),
                            Map.of("product_id", 4L, "reason", reasonCompass),
                            Map.of("product_id", 5L, "reason", reasonSocks)));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه‌ای برای پدرِ اهل کوه، تا یک میلیون تومان");

            assertEquals(AgentState.PRESENT, session.state);
            assertEquals(List.of("هدیه کوهنوردی", "قطب نما کوهنوردی", "جوراب کوهنوردی"),
                    api.searchQueries);
            assertEquals(List.of(1L, 4L, 5L),
                    session.recommendations.stream().map(Recommendation::productId).toList());
            assertEquals(List.of(reasonFlashlight, reasonCompass, reasonSocks),
                    session.recommendations.stream().map(Recommendation::reason).toList());
            assertTrue(session.recommendations.stream()
                    .allMatch(r -> Boolean.TRUE.equals(
                            session.detailedProducts.get(r.productId()).saleable())));
            // Distinct semantic product types are accepted even though all share one broad category.
            assertTrue(session.recommendations.stream().allMatch(r ->
                    category.equals(session.detailedProducts.get(r.productId()).categoryTitle())));
            assertEquals(3, session.recommendations.stream()
                    .map(r -> session.detailedProducts.get(r.productId()).title())
                    .distinct().count());
        }
    }

    @Test
    void scenarioB_explicitSameProductTypeRequestAllowsSimilarSaleableProducts() {
        AppConfig config = rialConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        String category = "لوازم کوهنوردی";
        Product pocket = searchProduct(11L, "چراغ قوه جیبی کوچک", category, 2_000_000L);
        Product rechargeable = searchProduct(12L, "چراغ قوه شارژی قوی", category, 5_000_000L);
        Product headlamp = searchProduct(13L, "چراغ پیشانی کوهنوردی", category, 6_000_000L);
        api.searchResultsByQuery.put("چراغ قوه کوهنوردی", List.of(pocket, rechargeable, headlamp));
        api.details.put(11L, detailProduct(11L, "چراغ قوه جیبی کوچک", category, 2_000_000L,
                "چراغ قوه جیبی با نور متوسط برای استفاده روزمره"));
        api.details.put(12L, detailProduct(12L, "چراغ قوه شارژی قوی", category, 5_000_000L,
                "چراغ قوه شارژی با نور قوی برای مسیرهای طولانی"));
        api.details.put(13L, detailProduct(13L, "چراغ پیشانی کوهنوردی", category, 6_000_000L,
                "چراغ پیشانی با نور قوی و بند محکم برای کوهنوردی"));

        String reasonPocket = "چراغ قوه جیبی کوچک برای استفاده روزمره مناسب است";
        String reasonRechargeable = "چراغ قوه شارژی قوی برای مسیرهای طولانی مناسب است";
        String reasonHeadlamp = "چراغ پیشانی با نور قوی و بند محکم برای کوهنوردی مناسب است";
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products",
                            FakeLlmClient.args("q", "چراغ قوه کوهنوردی")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 11L)),
                    FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 12L)),
                    FakeLlmClient.call("d3", "get_product_details", FakeLlmClient.args("product_id", 13L)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    recommendCall("r1",
                            Map.of("product_id", 11L, "reason", reasonPocket),
                            Map.of("product_id", 12L, "reason", reasonRechargeable),
                            Map.of("product_id", 13L, "reason", reasonHeadlamp)));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "سه چراغ قوه برای کوهنوردی تا یک میلیون تومان می‌خواهم");

            assertEquals(AgentState.PRESENT, session.state);
            assertEquals(List.of("چراغ قوه کوهنوردی"), api.searchQueries);
            assertEquals(List.of(11L, 12L, 13L),
                    session.recommendations.stream().map(Recommendation::productId).toList());
            assertEquals(List.of(reasonPocket, reasonRechargeable, reasonHeadlamp),
                    session.recommendations.stream().map(Recommendation::reason).toList());
            assertTrue(session.recommendations.stream()
                    .allMatch(r -> Boolean.TRUE.equals(
                            session.detailedProducts.get(r.productId()).saleable())));
        }
    }

    @Test
    void scenarioC_narrowSpecificRequestPrioritizesTypeAndDistinguishesSpecsPriceAndUse() {
        AppConfig config = rialConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        String category = "لوازم کوهنوردی";
        Product pocketTool = searchProduct(21L, "چاقو چندکاره جیبی", category, 2_500_000L);
        Product mountainTool = searchProduct(22L, "چاقو چندکاره کوهنوردی", category, 4_500_000L);
        Product travelTool = searchProduct(23L, "چاقو چندکاره حرفه‌ای", category, 7_000_000L);
        Product giftCard = searchProduct(24L, "کارت هدیه", "هدیه", 1_000_000L);
        api.searchResultsByQuery.put("چاقو چندکاره کوهنوردی",
                List.of(pocketTool, mountainTool, travelTool, giftCard));
        api.details.put(21L, detailProduct(21L, "چاقو چندکاره جیبی", category, 2_500_000L,
                "چاقو چندکاره با ده ابزار برای استفاده روزمره"));
        api.details.put(22L, detailProduct(22L, "چاقو چندکاره کوهنوردی", category, 4_500_000L,
                "چاقو چندکاره با تیغه فولادی و دسته ضدلغزش برای کوهستان"));
        api.details.put(23L, detailProduct(23L, "چاقو چندکاره حرفه‌ای", category, 7_000_000L,
                "چاقو چندکاره با ابزار بیشتر برای سفرهای طولانی"));

        String reasonPocket = "چاقو چندکاره با ده ابزار برای استفاده روزمره مناسب است";
        String reasonMountain = "چاقو چندکاره با تیغه فولادی و دسته ضدلغزش برای کوهستان مناسب است";
        String reasonTravel = "چاقو چندکاره با ابزار بیشتر برای سفرهای طولانی مناسب است";
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products",
                            FakeLlmClient.args("q", "چاقو چندکاره کوهنوردی")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 21L)),
                    FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 22L)),
                    FakeLlmClient.call("d3", "get_product_details", FakeLlmClient.args("product_id", 23L)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    recommendCall("r1",
                            Map.of("product_id", 21L, "reason", reasonPocket),
                            Map.of("product_id", 22L, "reason", reasonMountain),
                            Map.of("product_id", 23L, "reason", reasonTravel)));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "یک چاقوی چندکاره کوهنوردی خوب تا یک میلیون تومان می‌خواهم");

            assertEquals(AgentState.PRESENT, session.state);
            assertEquals(List.of(21L, 22L, 23L),
                    session.recommendations.stream().map(Recommendation::productId).toList());
            assertEquals(List.of(reasonPocket, reasonMountain, reasonTravel),
                    session.recommendations.stream().map(Recommendation::reason).toList());
            assertFalse(session.recommendations.stream().anyMatch(r -> r.productId() == 24L));
            assertFalse(session.detailedProducts.containsKey(24L));
            String message = session.assistantMessage;
            assertTrue(message.contains(reasonPocket));
            assertTrue(message.contains(reasonMountain));
            assertTrue(message.contains(reasonTravel));
            assertTrue(message.contains("2,500,000 ریال"));
            assertTrue(message.contains("4,500,000 ریال"));
            assertTrue(message.contains("7,000,000 ریال"));
            assertFalse(message.contains("کارت هدیه"));
        }
    }

    @Test
    void scenarioD_irrelevantAndOverBudgetAlternativesAreNotForcedAndLimitationIsExplained() {
        AppConfig config = rialConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        String category = "لوازم کوهنوردی";
        Product flashlight = searchProduct(31L, "چراغ قوه کوهنوردی", category, 8_000_000L);
        Product overBudgetCompass = searchProduct(32L, "قطب نما کوهنوردی", category, 12_000_000L);
        Product irrelevantGiftCard = searchProduct(33L, "کارت هدیه", "هدیه", 500_000L);
        api.searchResultsByQuery.put("هدیه کوهنوردی", List.of(flashlight));
        api.searchResultsByQuery.put("قطب نما کوهنوردی", List.of(overBudgetCompass, irrelevantGiftCard));
        api.searchResultsByQuery.put("جایگزین کوهنوردی", List.of(overBudgetCompass, irrelevantGiftCard));
        api.details.put(31L, detailProduct(31L, "چراغ قوه کوهنوردی", category, 8_000_000L,
                "چراغ قوه با نور قوی برای مسیرهای تاریک"));

        String transparentReason = "چراغ قوه تنها گزینه مناسب در بودجه است";
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products",
                            FakeLlmClient.args("q", "هدیه کوهنوردی")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 31L)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s2", "search_products",
                            FakeLlmClient.args("q", "قطب نما کوهنوردی")));
            case 3 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s3", "search_products",
                            FakeLlmClient.args("q", "جایگزین کوهنوردی")));
            case 4 -> FakeLlmClient.toolCalls(10, 5,
                    recommendCall("r1", Map.of("product_id", 31L, "reason", transparentReason)));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه کوهنوردی تا یک میلیون تومان می‌خواهم");

            assertEquals(AgentState.PRESENT, session.state);
            assertNotNull(session.budgetToman);
            assertEquals(1_000_000L, session.budgetToman);
            assertEquals(List.of("هدیه کوهنوردی", "قطب نما کوهنوردی", "جایگزین کوهنوردی"),
                    api.searchQueries);
            assertEquals(List.of(31L),
                    session.recommendations.stream().map(Recommendation::productId).toList());
            assertEquals(transparentReason, session.recommendations.get(0).reason());
            assertFalse(session.candidates.containsKey(32L), "over-budget candidate must be filtered by code");
            assertTrue(session.candidates.containsKey(33L));
            assertFalse(session.recommendations.stream().anyMatch(r -> r.productId() == 33L));
            JsonNode secondSearch = toolJson(session, "s2");
            for (JsonNode product : secondSearch.get("products")) {
                assertTrue(product.get("id").asLong() != 32L,
                        "over-budget product must not be returned as a candidate");
            }
            String message = session.assistantMessage;
            assertTrue(message.contains("چراغ قوه کوهنوردی"));
            assertTrue(message.contains("تنها گزینه مناسب در بودجه"));
            assertFalse(message.contains("قطب نما کوهنوردی"));
            assertFalse(message.contains("کارت هدیه"));
        }
    }

    @Test
    void scenarioE_diverseButUnconfirmedSaleabilityCandidateIsRejected() {
        AppConfig config = rialConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        String category = "لوازم کوهنوردی";
        Product flashlight = searchProduct(41L, "چراغ قوه کوهنوردی", category, 5_000_000L);
        Product unconfirmedCompass = searchProduct(42L, "قطب نما کوهنوردی", category, 4_000_000L);
        Product socks = searchProduct(43L, "جوراب کوهنوردی", category, 2_000_000L);
        api.searchResultsByQuery.put("هدیه کوهنوردی",
                List.of(flashlight, unconfirmedCompass, socks));
        api.details.put(41L, detailProduct(41L, "چراغ قوه کوهنوردی", category, 5_000_000L,
                "چراغ قوه با نور قوی برای مسیرهای تاریک"));
        api.details.put(42L, unconfirmedDetailProduct(42L, "قطب نما کوهنوردی", category, 4_000_000L,
                "قطب نمای جیبی و سبک برای مسیرهای کوهستان"));
        api.details.put(43L, detailProduct(43L, "جوراب کوهنوردی", category, 2_000_000L,
                "جوراب گرم و ضخیم برای مسیرهای کوهستان"));

        String reasonFlashlight = "چراغ قوه با نور قوی مناسب است";
        String reasonCompass = "قطب نما جیبی مناسب است";
        String reasonSocks = "جوراب گرم و ضخیم مناسب است";
        AtomicReference<String> rejectedError = new AtomicReference<>();
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products",
                            FakeLlmClient.args("q", "هدیه کوهنوردی")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 41L)),
                    FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 42L)),
                    FakeLlmClient.call("d3", "get_product_details", FakeLlmClient.args("product_id", 43L)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    recommendCall("r-bad",
                            Map.of("product_id", 41L, "reason", reasonFlashlight),
                            Map.of("product_id", 42L, "reason", reasonCompass),
                            Map.of("product_id", 43L, "reason", reasonSocks)));
            case 3 -> {
                rejectedError.set(FakeLlmClient.lastToolContent(req));
                yield FakeLlmClient.toolCalls(10, 5,
                        recommendCall("r-ok",
                                Map.of("product_id", 41L, "reason", reasonFlashlight),
                                Map.of("product_id", 43L, "reason", reasonSocks)));
            }
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه کوهنوردی تا یک میلیون تومان می‌خواهم");

            assertEquals(AgentState.PRESENT, session.state);
            assertNotNull(rejectedError.get());
            assertTrue(rejectedError.get().contains("saleability"));
            assertTrue(rejectedError.get().contains("is_saleable=true"));
            assertEquals(List.of(41L, 43L),
                    session.recommendations.stream().map(Recommendation::productId).toList());
            assertEquals(List.of(reasonFlashlight, reasonSocks),
                    session.recommendations.stream().map(Recommendation::reason).toList());
            assertTrue(session.candidates.containsKey(42L));
            assertFalse(Boolean.TRUE.equals(session.detailedProducts.get(42L).saleable()));
            assertTrue(session.recommendations.stream().noneMatch(r -> r.productId() == 42L));
            assertTrue(session.recommendations.stream()
                    .allMatch(r -> Boolean.TRUE.equals(
                            session.detailedProducts.get(r.productId()).saleable())));
        }
    }
}
