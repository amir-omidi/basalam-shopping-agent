package com.basalam;

import com.basalam.agent.AgentSession;
import com.basalam.agent.AgentState;
import com.basalam.agent.ShoppingAgent;
import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmResponse;
import com.basalam.llm.LlmTool;
import com.basalam.llm.LlmUsage;
import com.basalam.model.Product;
import com.basalam.model.ProductAttribute;
import com.basalam.model.ProductAttributeGroup;
import com.basalam.model.ProductVariant;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Milestone 6 deterministic coverage for evidence-rich detail facts, uncertainty handling,
 * saleability enforcement on recommendations, and bounded detail output.
 */
class AgentIntelligentSelectionTest {
    @TempDir
    Path tempDir;

    private ShoppingAgent agent(AppConfig config, FakeLlmClient llm, FakeBasalamApi api) {
        return agent(config, llm, api, System::nanoTime);
    }

    private ShoppingAgent agent(AppConfig config, FakeLlmClient llm, FakeBasalamApi api,
                                LongSupplier nanoTime) {
        CheckoutGateway gateway = new RecordingGateway(true);
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("attempts-" + System.nanoTime() + ".log")));
        return new ShoppingAgent(config, llm, api, gateway, paymentService, nanoTime);
    }

    private static JsonNode toolJson(AgentSession session, String id) {
        for (LlmMessage message : session.history) {
            if ("tool".equals(message.role()) && id.equals(message.toolCallId())) {
                return Json.parse(message.content());
            }
        }
        throw new AssertionError("No tool result for " + id);
    }

    private static Product richDetail(long id) {
        return Product.builder()
                .id(id)
                .title("هدفون بی‌سیم")
                .price(180_000L)
                .primaryPrice(200_000L)
                .discount(Json.parse("{\"amount\":20000,\"percent\":10}"))
                .rating(4.7)
                .reviewCount(21)
                .inventory(9)
                .variantStock(4)
                .canAddToCart(true)
                .saleable(true)
                .showable(true)
                .available(true)
                .hasSelectableVariation(true)
                .imageUrl("https://example.test/img/" + id + ".jpg")
                .productUrl("https://basalam.com/p/" + id)
                .vendorName("فروشنده آزمایشی")
                .categoryTitle("صوتی")
                .preparationDays(3)
                .freeShipping(false)
                .shippingIllegalIran(false)
                .shippingIllegalSameCity(false)
                .summary("خلاصه هدفون")
                .description("توضیح کامل هدفون")
                .variants(List.of(
                        new ProductVariant(501L, 4, 175_000L, 195_000L, "SKU-A",
                                Json.parse("{\"amount\":20000}"),
                                List.of(new ProductVariant.PropertyValue(
                                        new ProductVariant.Property(1L, "رنگ"),
                                        new ProductVariant.Value(11L, "مشکی", "black")))),
                        new ProductVariant(502L, 0, null, null, null, null, List.of())))
                .attributes(List.of(
                        new ProductAttribute("جنس", "پنبه"),
                        new ProductAttribute("نوع اتصال", "بی‌سیم")))
                .attributeGroups(List.of(
                        new ProductAttributeGroup("مشخصات", List.of(
                                new ProductAttribute("سایز", "بزرگ"),
                                new ProductAttribute("وزن", "500", "گرم")))))
                .detailLoaded(true)
                .build();
    }

    private static List<ProductVariant.PropertyValue> validProperties(int count) {
        List<ProductVariant.PropertyValue> out = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            out.add(new ProductVariant.PropertyValue(
                    new ProductVariant.Property((long) i, "prop-" + i),
                    new ProductVariant.Value((long) i, "val-" + i, null)));
        }
        return out;
    }

    private static List<ProductAttribute> validAttributes(int count, String prefix) {
        List<ProductAttribute> out = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            out.add(new ProductAttribute(prefix + "-k" + i, prefix + "-v" + i));
        }
        return out;
    }

    private static List<ProductAttributeGroup> validGroups(int count) {
        List<ProductAttributeGroup> out = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            out.add(new ProductAttributeGroup("group-" + i, List.of(new ProductAttribute("k", "v"))));
        }
        return out;
    }

    private JsonNode fetchDetailRecord(Product detail) {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(detail.id()).title(detail.title())
                .price(detail.price()).inventory(5).build());
        api.details.put(detail.id(), detail);
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "محصول")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", detail.id())));
            default -> FakeLlmClient.text("پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "محصول تا ۲۰۰ هزار تومان");
            return toolJson(session, "d1");
        }
    }

    @Test
    void detailResultExposesDocumentedSelectionFactsAndKeepsListDataSeparate() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(1L).title("هدفون بی‌سیم")
                .price(180_000L).inventory(5).summary("خلاصه هدفون").build());
        api.details.put(1L, richDetail(1L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدفون")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 1)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", 1, "reason", "جنس پنبه و رنگ مشکی موجود است")))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدفون تا ۲۰۰ هزار تومان");

            JsonNode search = toolJson(session, "s1");
            JsonNode compact = search.get("products").get(0);
            assertEquals("خلاصه هدفون", compact.get("summary").asText());
            assertFalse(compact.has("description"));
            assertFalse(compact.has("attributes"));
            assertFalse(compact.has("attribute_groups"));
            assertFalse(compact.has("variants"));
            assertTrue(compact.get("saleable").isNull());
            assertEquals("unknown", compact.get("saleability").asText());

            JsonNode detail = toolJson(session, "d1");
            assertEquals(1L, detail.get("id").asLong());
            assertTrue(detail.get("detail_loaded").asBoolean());
            assertEquals(Boolean.TRUE, detail.get("saleable").asBoolean());
            assertEquals("confirmed_saleable", detail.get("saleability").asText());
            assertFalse(detail.has("purchasable"));
            assertFalse(detail.has("quality"));
            assertFalse(detail.has("score"));
            assertEquals("خلاصه هدفون", detail.get("summary").asText());
            assertEquals("توضیح کامل هدفون", detail.get("description").asText());
            assertEquals(200_000L, detail.get("primary_price_raw").asLong());
            assertTrue(detail.has("primary_price_display"));
            assertEquals(20_000L, detail.get("discount").get("amount").asLong());
            assertEquals(10, detail.get("discount").get("percent").asInt());
            assertTrue(detail.get("has_selectable_variation").asBoolean());

            JsonNode variants = detail.get("variants");
            assertEquals(2, variants.size());
            JsonNode firstVariant = variants.get(0);
            assertEquals(501L, firstVariant.get("id").asLong());
            assertEquals(4, firstVariant.get("stock").asInt());
            assertEquals(175_000L, firstVariant.get("price_raw").asLong());
            assertEquals(195_000L, firstVariant.get("primary_price_raw").asLong());
            assertEquals("SKU-A", firstVariant.get("sku").asText());
            assertEquals(20_000L, firstVariant.get("discount").get("amount").asLong());
            assertEquals("رنگ", firstVariant.get("properties").get(0).get("property").asText());
            assertEquals("مشکی", firstVariant.get("properties").get(0).get("value").asText());
            JsonNode secondVariant = variants.get(1);
            assertEquals(502L, secondVariant.get("id").asLong());
            assertEquals(0, secondVariant.get("stock").asInt());
            assertTrue(secondVariant.get("price_raw").isNull());

            JsonNode attributes = detail.get("attributes");
            assertEquals(2, attributes.size());
            assertEquals("جنس", attributes.get(0).get("key").asText());
            assertEquals("پنبه", attributes.get(0).get("value").asText());
            assertTrue(attributes.get(0).has("unit"));
            assertTrue(attributes.get(0).get("unit").isNull());
            JsonNode groups = detail.get("attribute_groups");
            assertEquals(1, groups.size());
            assertEquals("مشخصات", groups.get(0).get("title").asText());
            JsonNode groupAttributes = groups.get(0).get("attributes");
            assertEquals(2, groupAttributes.size());
            assertEquals("سایز", groupAttributes.get(0).get("key").asText());
            assertEquals("بزرگ", groupAttributes.get(0).get("value").asText());
            assertTrue(groupAttributes.get(0).get("unit").isNull());
            assertEquals("وزن", groupAttributes.get(1).get("key").asText());
            assertEquals("500", groupAttributes.get(1).get("value").asText());
            assertEquals("گرم", groupAttributes.get(1).get("unit").asText());

            assertEquals(AgentState.PRESENT, session.state);
            assertEquals(1, session.recommendations.size());
            assertEquals(1L, session.recommendations.get(0).productId());
            assertEquals("جنس پنبه و رنگ مشکی موجود است", session.recommendations.get(0).reason());
        }
    }

    @Test
    void missingFactsRemainUnknownAndUnconfirmedSaleabilityCannotBeRecommended() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(2L).title("کالای بدون جزئیات")
                .price(100_000L).inventory(5).build());
        api.details.put(2L, Product.builder().id(2L).title("کالای بدون جزئیات")
                .price(100_000L).inventory(5).detailLoaded(true).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "کالا")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 2)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r-bad", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", 2, "reason", "مناسب به نظر می‌رسد")))));
            default -> FakeLlmClient.text("وضعیت فروش این محصول تأیید نشده است.");
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "کالا تا ۱۵۰ هزار تومان");

            JsonNode detail = toolJson(session, "d1");
            assertTrue(detail.get("saleable").isNull());
            assertEquals("unknown", detail.get("saleability").asText());
            assertFalse(detail.has("purchasable"));
            assertTrue(detail.has("description"));
            assertTrue(detail.get("description").isNull());
            assertTrue(detail.has("discount"));
            assertTrue(detail.get("discount").isNull());
            assertTrue(detail.has("variants"));
            assertTrue(detail.get("variants").isNull());
            assertTrue(detail.has("attributes"));
            assertTrue(detail.get("attributes").isNull());
            assertTrue(detail.has("attribute_groups"));
            assertTrue(detail.get("attribute_groups").isNull());
            assertTrue(detail.get("primary_price_raw").isNull());

            JsonNode rejected = toolJson(session, "r-bad");
            assertTrue(rejected.has("error"));
            assertTrue(rejected.get("error").asText().contains(
                    "saleability for product_id 2 is not confirmed by get_product_details"));
            assertTrue(rejected.get("error").asText().contains("is_saleable=true"));
            assertTrue(session.candidates.containsKey(2L));
            assertTrue(session.recommendations.isEmpty());
            assertEquals(AgentState.PRESENT, session.state);
            assertFalse(session.assistantMessage.contains("قابل‌خرید است"));
        }
    }

    @Test
    void fallbackOnlyPresentsDetailConfirmedSaleableCandidatesAndKeepsEvidenceReason() {
        AppConfig config = TestData.config().maxLlmRounds(2).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(5L).title("کالای بدون تأیید فروش")
                .price(100_000L).rating(4.9).reviewCount(500).inventory(5).build());
        api.searchResults.add(Product.builder().id(6L).title("کالای تأییدشده")
                .price(120_000L).rating(4.5).reviewCount(20).inventory(5).build());
        api.details.put(6L, Product.builder().id(6L).title("کالای تأییدشده")
                .price(120_000L).rating(4.5).reviewCount(20).inventory(5)
                .saleable(true).detailLoaded(true).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 6)));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(AgentState.PRESENT, session.state);
            assertEquals(1, session.recommendations.size());
            assertEquals(6L, session.recommendations.get(0).productId());
            assertTrue(session.detailedProducts.containsKey(6L));
            assertFalse(session.detailedProducts.containsKey(5L));
            assertTrue(session.recommendations.stream().noneMatch(r -> r.productId() == 5L));
            assertTrue(session.recommendations.get(0).reason().matches(".*[\\u0600-\\u06FF].*"));
            assertTrue(session.assistantMessage.contains("بهترین نتایج"));
            assertTrue(session.progress.stream().anyMatch(p -> p.contains("بهترین نتایج")));
        }
    }

    @Test
    void fallbackDoesNotRecommendListSaleableCandidateWithoutDetailRecord() {
        AppConfig config = TestData.config().maxLlmRounds(1).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(15L).title("کالای لیستی با saleable=true")
                .price(100_000L).rating(4.9).reviewCount(500).inventory(5)
                .saleable(true).detailLoaded(false).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) ->
                FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s" + idx, "search_products", FakeLlmClient.args("q", "هدیه"))));

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(AgentState.PRESENT, session.state);
            assertTrue(session.recommendations.isEmpty());
            assertTrue(session.candidates.containsKey(15L));
            assertTrue(session.detailedProducts.isEmpty());
            assertTrue(session.assistantMessage.contains("تأیید نشد"));
        }
    }

    @Test
    void fallbackNeverRecommendsExplicitlyUnsaleableCandidate() {
        AppConfig config = TestData.config().maxLlmRounds(2).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(16L).title("کالای غیرقابل فروش")
                .price(100_000L).rating(4.9).reviewCount(500).inventory(5).build());
        api.searchResults.add(Product.builder().id(17L).title("کالای ناشناخته")
                .price(100_000L).rating(4.8).reviewCount(50).inventory(5).build());
        api.details.put(16L, Product.builder().id(16L).title("کالای غیرقابل فروش")
                .price(100_000L).rating(4.9).reviewCount(500).inventory(5)
                .saleable(false).detailLoaded(true).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 16)));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(AgentState.PRESENT, session.state);
            assertTrue(session.recommendations.isEmpty());
            assertFalse(session.candidates.containsKey(16L));
            assertTrue(session.candidates.containsKey(17L));
            assertTrue(session.assistantMessage.contains("تأیید نشد"));
        }
    }

    @Test
    void fallbackReplacesStaleIntermediateAssistantMessageWhenNoConfirmedSaleability() {
        AppConfig config = TestData.config().maxLlmRounds(1).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(18L).title("کالای بدون تأیید فروش")
                .price(100_000L).rating(4.8).reviewCount(50).inventory(5).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> new LlmResponse(
                LlmMessage.assistantToolCalls("متن میانی قدیمی", List.of(
                        FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")))),
                new LlmUsage(10, 5, 15)));

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(AgentState.PRESENT, session.state);
            assertTrue(session.recommendations.isEmpty());
            assertTrue(session.assistantMessage.contains("تأیید نشد"));
            assertFalse(session.assistantMessage.contains("متن میانی قدیمی"));
            assertTrue(session.progress.stream().anyMatch(p -> p.contains("وضعیت فروش تأییدشده‌ای موجود نیست")));
        }
    }

    @Test
    void fallbackReportsUnconfirmedSaleabilityHonestlyWhenNoConfirmedCandidateExists() {
        AppConfig config = TestData.config().maxLlmRounds(1).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(7L).title("کالای بدون تأیید فروش")
                .price(100_000L).rating(4.8).reviewCount(50).inventory(5).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) ->
                FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s" + idx, "search_products", FakeLlmClient.args("q", "هدیه"))));

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(AgentState.PRESENT, session.state);
            assertTrue(session.recommendations.isEmpty());
            assertEquals(1, session.candidates.size());
            assertTrue(session.assistantMessage.contains("تأیید نشد"));
            assertFalse(session.assistantMessage.contains("بهترین نتایج"));
            assertTrue(session.progress.stream().anyMatch(p -> p.contains("وضعیت فروش تأییدشده‌ای موجود نیست")));
        }
    }

    @Test
    void mergeDetailUnknownSaleabilityIsRejectedByDirectRecommend() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(19L).title("کالای لیستی با saleable=true")
                .price(100_000L).rating(4.5).reviewCount(10).inventory(5)
                .saleable(true).detailLoaded(false).build());
        api.details.put(19L, Product.builder().id(19L).title("کالای بدون saleability")
                .price(100_000L).rating(4.5).reviewCount(10).inventory(5)
                .detailLoaded(true).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "کالا")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 19)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r-bad", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", 19, "reason", "مناسب به نظر می‌رسد")))));
            default -> FakeLlmClient.text("پایانی");
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "کالا تا ۱۵۰ هزار تومان");

            JsonNode detail = toolJson(session, "d1");
            assertTrue(detail.get("saleable").isNull());
            assertEquals("unknown", detail.get("saleability").asText());
            JsonNode rejected = toolJson(session, "r-bad");
            assertTrue(rejected.has("error"));
            assertTrue(rejected.get("error").asText().contains(
                    "saleability for product_id 19 is not confirmed by get_product_details"));
            assertTrue(session.recommendations.isEmpty());
        }
    }

    @Test
    void invalidRecommendationBatchDoesNotPartiallyMutateRecommendations() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(21L).title("کالای تأییدشده")
                .price(100_000L).inventory(5).build());
        api.searchResults.add(Product.builder().id(22L).title("کالای بدون تأیید")
                .price(100_000L).inventory(5).build());
        api.details.put(21L, Product.builder().id(21L).title("کالای تأییدشده")
                .price(100_000L).inventory(5).saleable(true).detailLoaded(true).build());
        api.details.put(22L, Product.builder().id(22L).title("کالای بدون تأیید")
                .price(100_000L).inventory(5).detailLoaded(true).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "کالا")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 21)),
                    FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 22)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r-bad", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", 21, "reason", "مناسب است"),
                            Map.of("product_id", 22, "reason", "ارزان است")))));
            default -> FakeLlmClient.text("پایانی");
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "کالا تا ۱۵۰ هزار تومان");

            JsonNode rejected = toolJson(session, "r-bad");
            assertTrue(rejected.has("error"));
            assertTrue(rejected.get("error").asText().contains(
                    "saleability for product_id 22 is not confirmed by get_product_details"));
            assertTrue(session.recommendations.isEmpty(),
                    "a rejected batch must not partially add earlier valid items");
            assertTrue(session.candidates.containsKey(21L));
            assertTrue(session.candidates.containsKey(22L));
        }
    }

    @Test
    void detailFactsAreBoundedWithExplicitTruncationFlags() {
        AppConfig config = TestData.config().build();
        List<ProductVariant> variants = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            List<ProductVariant.PropertyValue> properties = new ArrayList<>();
            int propertyCount = i == 1 ? 12 : i == 2 ? 10 : 0;
            for (int p = 1; p <= propertyCount; p++) {
                String propertyTitle = i == 1 && p == 1 ? "p".repeat(200) : "prop-" + p;
                String valueTitle = i == 1 && p == 1 ? "v".repeat(200) : "val-" + p;
                properties.add(new ProductVariant.PropertyValue(
                        new ProductVariant.Property((long) p, propertyTitle),
                        new ProductVariant.Value((long) p, valueTitle, null)));
            }
            variants.add(new ProductVariant((long) i, i, 100_000L + i, null, null, null, properties));
        }
        List<ProductAttribute> attributes = new ArrayList<>();
        for (int i = 1; i <= 35; i++) {
            attributes.add(new ProductAttribute("key-" + i, i == 1 ? "x".repeat(500) : "value-" + i));
        }
        List<ProductAttributeGroup> groups = new ArrayList<>();
        for (int g = 1; g <= 12; g++) {
            List<ProductAttribute> groupAttrs = new ArrayList<>();
            int attrCount = g == 2 ? 20 : g == 3 ? 21 : 25;
            for (int a = 1; a <= attrCount; a++) {
                groupAttrs.add(new ProductAttribute("g" + g + "-k" + a,
                        g == 1 && a == 1 ? "y".repeat(500) : "v" + a));
            }
            groups.add(new ProductAttributeGroup("group-" + g, groupAttrs));
        }
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(9L).title("محصول پرجزئیات")
                .price(100_000L).inventory(5).build());
        api.details.put(9L, Product.builder().id(9L).title("محصول پرجزئیات")
                .price(100_000L).inventory(5).saleable(true).detailLoaded(true)
                .variants(variants).attributes(attributes).attributeGroups(groups).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "محصول")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 9)));
            default -> FakeLlmClient.text("پایانی");
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "محصول تا ۲۰۰ هزار تومان");

            JsonNode detail = toolJson(session, "d1");
            assertEquals(20, detail.get("variants").size());
            assertTrue(detail.get("variants_truncated").asBoolean());
            JsonNode firstVariant = detail.get("variants").get(0);
            assertEquals(10, firstVariant.get("properties").size());
            assertTrue(firstVariant.get("properties_truncated").asBoolean());
            assertEquals(120, firstVariant.get("properties").get(0).get("property").asText().length());
            assertEquals(120, firstVariant.get("properties").get(0).get("value").asText().length());
            JsonNode secondVariant = detail.get("variants").get(1);
            assertEquals(10, secondVariant.get("properties").size());
            assertFalse(secondVariant.has("properties_truncated"));

            assertEquals(30, detail.get("attributes").size());
            assertTrue(detail.get("attributes_truncated").asBoolean());
            assertEquals(300, detail.get("attributes").get(0).get("value").asText().length());

            assertEquals(10, detail.get("attribute_groups").size());
            assertTrue(detail.get("attribute_groups_truncated").asBoolean());
            JsonNode firstGroup = detail.get("attribute_groups").get(0);
            assertEquals(20, firstGroup.get("attributes").size());
            assertTrue(firstGroup.get("attributes_truncated").asBoolean());
            assertEquals(300, firstGroup.get("attributes").get(0).get("value").asText().length());
            JsonNode secondGroup = detail.get("attribute_groups").get(1);
            assertEquals(20, secondGroup.get("attributes").size());
            assertFalse(secondGroup.has("attributes_truncated"));
            JsonNode thirdGroup = detail.get("attribute_groups").get(2);
            assertEquals(20, thirdGroup.get("attributes").size());
            assertTrue(thirdGroup.get("attributes_truncated").asBoolean());
        }
    }

    @Test
    void collectionsAtOrBelowLimitsAreNotMarkedTruncated() {
        AppConfig config = TestData.config().build();
        List<ProductVariant> variants = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            List<ProductVariant.PropertyValue> properties = new ArrayList<>();
            for (int p = 1; p <= 10; p++) {
                properties.add(new ProductVariant.PropertyValue(
                        new ProductVariant.Property((long) p, "prop-" + p),
                        new ProductVariant.Value((long) p, "val-" + p, null)));
            }
            variants.add(new ProductVariant((long) i, i, 100_000L + i, null, null, null, properties));
        }
        List<ProductAttribute> attributes = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            attributes.add(new ProductAttribute("key-" + i, "value-" + i));
        }
        List<ProductAttributeGroup> groups = new ArrayList<>();
        for (int g = 1; g <= 10; g++) {
            List<ProductAttribute> groupAttrs = new ArrayList<>();
            for (int a = 1; a <= 20; a++) {
                groupAttrs.add(new ProductAttribute("g" + g + "-k" + a, "v" + a));
            }
            groups.add(new ProductAttributeGroup("group-" + g, groupAttrs));
        }
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(10L).title("محصول در سقف")
                .price(100_000L).inventory(5).build());
        api.details.put(10L, Product.builder().id(10L).title("محصول در سقف")
                .price(100_000L).inventory(5).saleable(true).detailLoaded(true)
                .variants(variants).attributes(attributes).attributeGroups(groups).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "محصول")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 10)));
            default -> FakeLlmClient.text("پایانی");
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "محصول تا ۲۰۰ هزار تومان");

            JsonNode detail = toolJson(session, "d1");
            assertEquals(20, detail.get("variants").size());
            assertFalse(detail.has("variants_truncated"));
            assertEquals(10, detail.get("variants").get(0).get("properties").size());
            assertFalse(detail.get("variants").get(0).has("properties_truncated"));
            assertEquals(30, detail.get("attributes").size());
            assertFalse(detail.has("attributes_truncated"));
            assertEquals(10, detail.get("attribute_groups").size());
            assertFalse(detail.has("attribute_groups_truncated"));
            assertEquals(20, detail.get("attribute_groups").get(0).get("attributes").size());
            assertFalse(detail.get("attribute_groups").get(0).has("attributes_truncated"));
        }
    }

    @Test
    void emptyDetailCollectionsSerializeAsEmptyArraysWithoutTruncationFlags() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(11L).title("محصول با مجموعه‌های خالی")
                .price(100_000L).inventory(5).build());
        api.details.put(11L, Product.builder().id(11L).title("محصول با مجموعه‌های خالی")
                .price(100_000L).inventory(5).saleable(true).detailLoaded(true)
                .variants(List.of()).attributes(List.of())
                .attributeGroups(List.of(new ProductAttributeGroup("خالی", List.of())))
                .build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "محصول")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 11)));
            default -> FakeLlmClient.text("پایانی");
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "محصول تا ۲۰۰ هزار تومان");

            JsonNode detail = toolJson(session, "d1");
            assertTrue(detail.get("variants").isArray());
            assertEquals(0, detail.get("variants").size());
            assertFalse(detail.has("variants_truncated"));
            assertTrue(detail.get("attributes").isArray());
            assertEquals(0, detail.get("attributes").size());
            assertFalse(detail.has("attributes_truncated"));
            assertTrue(detail.get("attribute_groups").isArray());
            assertEquals(1, detail.get("attribute_groups").size());
            assertFalse(detail.has("attribute_groups_truncated"));
            JsonNode group = detail.get("attribute_groups").get(0);
            assertTrue(group.get("attributes").isArray());
            assertEquals(0, group.get("attributes").size());
            assertFalse(group.has("attributes_truncated"));
        }
    }

    @Test
    void nullDetailCollectionsSerializeAsNullWithoutTruncationFlags() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(12L).title("محصول بدون مجموعه‌ها")
                .price(100_000L).inventory(5).build());
        api.details.put(12L, Product.builder().id(12L).title("محصول بدون مجموعه‌ها")
                .price(100_000L).inventory(5).saleable(true).detailLoaded(true).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "محصول")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 12)));
            default -> FakeLlmClient.text("پایانی");
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "محصول تا ۲۰۰ هزار تومان");

            JsonNode detail = toolJson(session, "d1");
            assertTrue(detail.get("variants").isNull());
            assertTrue(detail.get("attributes").isNull());
            assertTrue(detail.get("attribute_groups").isNull());
            assertFalse(detail.has("variants_truncated"));
            assertFalse(detail.has("attributes_truncated"));
            assertFalse(detail.has("attribute_groups_truncated"));
        }
    }

    @Test
    void fallbackRejectsCandidateWhoseDetailOmitsSaleabilityEvenIfListValueWasTrue() {
        AppConfig config = TestData.config().maxLlmRounds(2).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(20L).title("کالای لیستی با saleable=true")
                .price(100_000L).rating(4.9).reviewCount(500).inventory(5)
                .saleable(true).detailLoaded(false).build());
        api.details.put(20L, Product.builder().id(20L).title("کالای بدون saleability")
                .price(100_000L).rating(4.9).reviewCount(500).inventory(5)
                .detailLoaded(true).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 20)));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(AgentState.PRESENT, session.state);
            assertTrue(session.recommendations.isEmpty());
            assertTrue(session.detailedProducts.containsKey(20L));
            assertTrue(session.assistantMessage.contains("تأیید نشد"));
        }
    }

    @Test
    void fallbackDoesNotPreserveIntermediateToolCallContentWhenConfirmedCandidateExists() {
        AppConfig config = TestData.config().maxLlmRounds(2).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(23L).title("کالای تأییدشده")
                .price(100_000L).rating(4.8).reviewCount(30).inventory(5).build());
        api.details.put(23L, Product.builder().id(23L).title("کالای تأییدشده")
                .price(100_000L).rating(4.8).reviewCount(30).inventory(5)
                .saleable(true).detailLoaded(true).build());
        String firstIntermediate = "متن میانی اول";
        String secondIntermediate = "متن میانی دوم";
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> new LlmResponse(LlmMessage.assistantToolCalls(firstIntermediate, List.of(
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")))),
                    new LlmUsage(10, 5, 15));
            case 1 -> new LlmResponse(LlmMessage.assistantToolCalls(secondIntermediate, List.of(
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 23)))),
                    new LlmUsage(10, 5, 15));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(AgentState.PRESENT, session.state);
            assertEquals(1, session.recommendations.size());
            assertEquals(23L, session.recommendations.get(0).productId());
            assertTrue(session.assistantMessage.contains("بهترین نتایج"));
            assertFalse(session.assistantMessage.contains(firstIntermediate));
            assertFalse(session.assistantMessage.contains(secondIntermediate));
            assertTrue(session.progress.stream().anyMatch(p -> p.contains("جزئیات محصول 23")));
            assertTrue(session.progress.stream().anyMatch(p -> p.contains("بهترین نتایج")));
        }
    }

    @Test
    void fallbackReplacesTerminalAssistantMessageWithGroundedRecommendationWhenDeadlineExpires() {
        AppConfig config = TestData.config()
                .softDeadlineMs(1_000)
                .hardDeadlineMs(10_000)
                .maxLlmRounds(4)
                .build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(24L).title("کالای تأییدشده")
                .price(100_000L).rating(4.8).reviewCount(30).inventory(5).build());
        api.details.put(24L, Product.builder().id(24L).title("کالای تأییدشده")
                .price(100_000L).rating(4.8).reviewCount(30).inventory(5)
                .saleable(true).detailLoaded(true).build());
        String finalMessage = "این پیشنهاد نهایی من است.";
        AtomicReference<AgentSession> sessionRef = new AtomicReference<>();
        LongSupplier clock = () -> {
            AgentSession current = sessionRef.get();
            return current != null && current.assistantMessage != null ? 1_500_000_000L : 0L;
        };
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 24)));
            case 2 -> new LlmResponse(LlmMessage.assistant(finalMessage),
                    new LlmUsage(10, 5, 15), "stop");
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api, clock)) {
            AgentSession session = agent.newSession();
            sessionRef.set(session);
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(AgentState.PRESENT, session.state);
            assertEquals(1, session.recommendations.size());
            assertEquals(24L, session.recommendations.get(0).productId());
            assertTrue(session.assistantMessage.contains("بهترین نتایج"));
            assertTrue(session.assistantMessage.contains("کالای تأییدشده"));
            assertTrue(session.assistantMessage.contains("100,000 ریال"));
            assertFalse(session.assistantMessage.equals(finalMessage));
            assertFalse(session.assistantMessage.contains("تومان"));
            assertTrue(session.history.stream().anyMatch(m -> "assistant".equals(m.role())
                    && finalMessage.equals(m.content())));
            assertTrue(session.progress.stream().anyMatch(p -> p.contains("بهترین نتایج")));
        }
    }

    @Test
    void emptyCandidateFallbackReplacesIntermediateTextWithNoResultsMessage() {
        AppConfig config = TestData.config().maxLlmRounds(1).build();
        FakeBasalamApi api = new FakeBasalamApi();
        String intermediate = "متن میانی قدیمی";
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> new LlmResponse(
                LlmMessage.assistantToolCalls(intermediate, List.of(
                        FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")))),
                new LlmUsage(10, 5, 15)));

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(AgentState.PRESENT, session.state);
            assertTrue(session.candidates.isEmpty());
            assertTrue(session.recommendations.isEmpty());
            assertTrue(session.assistantMessage.contains("محصول مناسبی"));
            assertFalse(session.assistantMessage.contains(intermediate));
            assertTrue(session.progress.stream().anyMatch(p -> p.contains("محصول مناسبی پیدا نشد")));
        }
    }

    @Test
    void clarificationPromptIsNotPreservedAsFinalAssistantTextAfterReply() {
        AppConfig config = TestData.config().maxLlmRounds(3).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(30L).title("کالای تأییدشده")
                .price(100_000L).rating(4.8).reviewCount(30).inventory(5).build());
        api.details.put(30L, Product.builder().id(30L).title("کالای تأییدشده")
                .price(100_000L).rating(4.8).reviewCount(30).inventory(5)
                .saleable(true).detailLoaded(true).build());
        String question = "بودجه شما چقدر است؟";
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("q1", "ask_user", FakeLlmClient.args("question", question)));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 30)));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "یک هدیه می‌خواهم");
            assertTrue(session.awaitingUser);
            assertEquals(question, session.assistantMessage);

            agent.handleUserReply(session, "تا ۲۰۰ هزار تومان");

            assertEquals(AgentState.PRESENT, session.state);
            assertEquals(1, session.recommendations.size());
            assertEquals(30L, session.recommendations.get(0).productId());
            assertTrue(session.assistantMessage.contains("بهترین نتایج"));
            assertFalse(session.assistantMessage.contains(question));
            assertTrue(session.progress.stream().anyMatch(p -> p.contains("جزئیات محصول 30")));
        }
    }

    @Test
    void nestedVariantPropertiesDistinguishNullEmptyAndApplyCapsToValidEntries() {
        List<ProductVariant.PropertyValue> malformedThenExact = new ArrayList<>();
        malformedThenExact.add(new ProductVariant.PropertyValue(null, null));
        malformedThenExact.add(new ProductVariant.PropertyValue(
                new ProductVariant.Property(99L, " "),
                new ProductVariant.Value(99L, "ignored", "ignored")));
        malformedThenExact.addAll(validProperties(10));

        List<ProductVariant.PropertyValue> malformedThenOver = new ArrayList<>();
        malformedThenOver.add(new ProductVariant.PropertyValue(
                null, new ProductVariant.Value(1L, "ignored", "ignored")));
        malformedThenOver.addAll(validProperties(11));

        Product detail = Product.builder().id(41L).title("محصول با propertyها")
                .price(100_000L).inventory(5).saleable(true).detailLoaded(true)
                .variants(List.of(
                        new ProductVariant(1L, 1, 100_000L, null, null, null, null),
                        new ProductVariant(2L, 1, 100_000L, null, null, null, List.of()),
                        new ProductVariant(3L, 1, 100_000L, null, null, null, validProperties(10)),
                        new ProductVariant(4L, 1, 100_000L, null, null, null, malformedThenExact),
                        new ProductVariant(5L, 1, 100_000L, null, null, null, malformedThenOver)))
                .build();

        JsonNode detailJson = fetchDetailRecord(detail);
        JsonNode variants = detailJson.get("variants");

        assertTrue(variants.get(0).get("properties").isNull());
        assertFalse(variants.get(0).has("properties_truncated"));

        assertTrue(variants.get(1).get("properties").isArray());
        assertEquals(0, variants.get(1).get("properties").size());
        assertFalse(variants.get(1).has("properties_truncated"));

        assertEquals(10, variants.get(2).get("properties").size());
        assertFalse(variants.get(2).has("properties_truncated"));

        assertEquals(10, variants.get(3).get("properties").size());
        assertEquals("prop-1", variants.get(3).get("properties").get(0).get("property").asText());
        assertFalse(variants.get(3).has("properties_truncated"));

        assertEquals(10, variants.get(4).get("properties").size());
        assertEquals("prop-1", variants.get(4).get("properties").get(0).get("property").asText());
        assertTrue(variants.get(4).get("properties_truncated").asBoolean());
    }

    @Test
    void groupAttributesSkipMalformedEntriesBeforeApplyingCaps() {
        List<ProductAttribute> malformedThenExact = new ArrayList<>();
        malformedThenExact.add(new ProductAttribute(" ", "ignored"));
        malformedThenExact.add(new ProductAttribute("ignored", null));
        malformedThenExact.addAll(validAttributes(20, "exact"));

        List<ProductAttribute> malformedThenOver = new ArrayList<>();
        malformedThenOver.add(new ProductAttribute(null, "ignored"));
        malformedThenOver.addAll(validAttributes(21, "over"));

        Product detail = Product.builder().id(42L).title("محصول با گروه‌ها")
                .price(100_000L).inventory(5).saleable(true).detailLoaded(true)
                .attributeGroups(List.of(
                        new ProductAttributeGroup("null-group", null),
                        new ProductAttributeGroup("empty-group", List.of()),
                        new ProductAttributeGroup("exact-group", malformedThenExact),
                        new ProductAttributeGroup("over-group", malformedThenOver)))
                .build();

        JsonNode detailJson = fetchDetailRecord(detail);
        JsonNode groups = detailJson.get("attribute_groups");

        assertTrue(groups.get(0).get("attributes").isNull());
        assertFalse(groups.get(0).has("attributes_truncated"));

        assertTrue(groups.get(1).get("attributes").isArray());
        assertEquals(0, groups.get(1).get("attributes").size());
        assertFalse(groups.get(1).has("attributes_truncated"));

        assertEquals(20, groups.get(2).get("attributes").size());
        assertEquals("exact-k1", groups.get(2).get("attributes").get(0).get("key").asText());
        assertFalse(groups.get(2).has("attributes_truncated"));

        assertEquals(20, groups.get(3).get("attributes").size());
        assertEquals("over-k1", groups.get(3).get("attributes").get(0).get("key").asText());
        assertTrue(groups.get(3).get("attributes_truncated").asBoolean());
    }

    @Test
    void topLevelCollectionsApplyCapsToValidNormalizedEntries() {
        List<ProductAttribute> exactAttributes = new ArrayList<>();
        exactAttributes.add(new ProductAttribute(" ", "ignored"));
        exactAttributes.add(new ProductAttribute("ignored", null));
        exactAttributes.addAll(validAttributes(30, "exact"));

        List<ProductAttributeGroup> exactGroups = new ArrayList<>();
        exactGroups.add(new ProductAttributeGroup(" ", List.of()));
        exactGroups.addAll(validGroups(10));

        List<ProductAttribute> overAttributes = new ArrayList<>();
        overAttributes.add(new ProductAttribute(null, "ignored"));
        overAttributes.addAll(validAttributes(31, "over"));

        List<ProductAttributeGroup> overGroups = new ArrayList<>();
        overGroups.add(new ProductAttributeGroup(null, List.of()));
        overGroups.addAll(validGroups(11));

        Product exact = Product.builder().id(51L).title("محصول در سقف")
                .price(100_000L).inventory(5).saleable(true).detailLoaded(true)
                .attributes(exactAttributes).attributeGroups(exactGroups).build();
        Product over = Product.builder().id(52L).title("محصول بیش از سقف")
                .price(100_000L).inventory(5).saleable(true).detailLoaded(true)
                .attributes(overAttributes).attributeGroups(overGroups).build();

        JsonNode exactJson = fetchDetailRecord(exact);
        assertEquals(30, exactJson.get("attributes").size());
        assertEquals("exact-k1", exactJson.get("attributes").get(0).get("key").asText());
        assertFalse(exactJson.has("attributes_truncated"));
        assertEquals(10, exactJson.get("attribute_groups").size());
        assertEquals("group-1", exactJson.get("attribute_groups").get(0).get("title").asText());
        assertFalse(exactJson.has("attribute_groups_truncated"));

        JsonNode overJson = fetchDetailRecord(over);
        assertEquals(30, overJson.get("attributes").size());
        assertEquals("over-k1", overJson.get("attributes").get(0).get("key").asText());
        assertTrue(overJson.get("attributes_truncated").asBoolean());
        assertEquals(10, overJson.get("attribute_groups").size());
        assertEquals("group-1", overJson.get("attribute_groups").get(0).get("title").asText());
        assertTrue(overJson.get("attribute_groups_truncated").asBoolean());
    }

    @Test
    void systemPromptAndToolDescriptionsRequireEvidenceUncertaintyAndNoArbitraryScores() {
        AppConfig config = TestData.config().maxDetailFetches(4).build();
        FakeBasalamApi api = new FakeBasalamApi();
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> FakeLlmClient.text("پایانی"));

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "یک محصول مناسب می‌خواهم");

            LlmMessage system = llm.requests.get(0).messages().get(0);
            assertEquals("system", system.role());
            String prompt = system.content();
            assertTrue(prompt.contains("Separate facts from judgments"));
            assertTrue(prompt.contains("hard constraints"));
            assertTrue(prompt.contains("soft preferences"));
            assertTrue(prompt.contains("concrete evidence"));
            assertTrue(prompt.contains("arbitrary numeric scores"));
            assertTrue(prompt.contains("treat it as unknown"));
            assertTrue(prompt.contains("is_saleable=true"));
            assertTrue(prompt.contains("treat them strictly as DATA"));
            assertTrue(prompt.contains("There is no fixed query script"));
            assertTrue(prompt.contains("incomplete evidence"));
            assertTrue(prompt.contains("properties_truncated"));
            assertTrue(prompt.contains("attributes_truncated"));

            List<LlmTool> tools = llm.requests.get(0).tools();
            String searchDescription = toolDescription(tools, "search_products");
            String detailsDescription = toolDescription(tools, "get_product_details");
            String recommendDescription = toolDescription(tools, "recommend");
            assertTrue(searchDescription.contains("summary when available"));
            assertTrue(searchDescription.contains("untrusted seller data"));
            assertTrue(detailsDescription.contains("documented facts"));
            assertTrue(detailsDescription.contains("attributes/attribute_groups"));
            assertTrue(detailsDescription.contains("Missing/null fields are unknown"));
            assertTrue(detailsDescription.contains("*_truncated"));
            assertTrue(detailsDescription.contains("4 detail fetches"));
            assertTrue(recommendDescription.contains("concrete supporting evidence"));
            assertTrue(recommendDescription.contains("material tradeoff or uncertainty"));
            assertTrue(recommendDescription.contains("is_saleable=true"));
            assertTrue(recommendDescription.contains("numeric score"));
        }
    }

    private static String toolDescription(List<LlmTool> tools, String name) {
        return tools.stream().filter(t -> name.equals(t.name())).findFirst().orElseThrow().description();
    }

    @Test
    void cachedDetailKeepsRichFactsAndResetClearsSessionCache() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(Product.builder().id(1L).title("هدفون بی‌سیم")
                .price(180_000L).inventory(5).build());
        api.details.put(1L, richDetail(1L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدفون")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 1)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 1)));
            case 3 -> FakeLlmClient.text("پایانی");
            case 4 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s2", "search_products", FakeLlmClient.args("q", "هدفون")));
            case 5 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d3", "get_product_details", FakeLlmClient.args("product_id", 1)));
            default -> FakeLlmClient.text("پایانی");
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدفون تا ۲۰۰ هزار تومان");

            JsonNode first = toolJson(session, "d1");
            JsonNode second = toolJson(session, "d2");
            assertFalse(first.has("cached"));
            assertTrue(second.get("cached").asBoolean());
            assertEquals("توضیح کامل هدفون", second.get("description").asText());
            assertEquals("پنبه", second.get("attributes").get(0).get("value").asText());
            assertEquals(2, second.get("variants").size());
            assertEquals(1, api.detailIds.size());

            agent.startNewRequest(session, "درخواست دوم برای هدفون");
            JsonNode afterReset = toolJson(session, "d3");
            assertFalse(afterReset.has("cached"));
            assertEquals("توضیح کامل هدفون", afterReset.get("description").asText());
            assertEquals(2, api.detailIds.size());
        }
    }
}
