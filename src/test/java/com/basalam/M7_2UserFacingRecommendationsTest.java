package com.basalam;

import com.basalam.agent.AgentSession;
import com.basalam.agent.AgentState;
import com.basalam.agent.Recommendation;
import com.basalam.agent.ShoppingAgent;
import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.CheckoutStart;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.config.PriceUnit;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmResponse;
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
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Milestone 7.2 regression coverage for user-facing recommendations: structured /api/state
 * exposure, Iranian rial display, validated direct URLs, honest unverified attributes,
 * grounded Persian comparison text, and preserved M6 saleability enforcement.
 */
class M7_2UserFacingRecommendationsTest {
    @TempDir
    Path tempDir;

    private ShoppingAgent agent(AppConfig config, FakeLlmClient llm, FakeBasalamApi api) {
        CheckoutGateway gateway = new RecordingGateway(true);
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("m72-attempts-" + System.nanoTime() + ".log")));
        return new ShoppingAgent(config, llm, api, gateway, paymentService);
    }

    private static final String REGRESSION_REQUEST =
            "یه ماگ سرامیکی با طرح گیمینگ می‌خوام؛ اگر چند گزینه مناسب پیدا کردی، از بینشون مقایسه کن و بهترین گزینه‌ها رو پیشنهاد بده.";

    private static Product.Builder mug(long id, String title, long price, String vendor,
                                       double rating, int reviews, String url, int prepDays) {
        return Product.builder()
                .id(id)
                .title(title)
                .price(price)
                .rating(rating)
                .reviewCount(reviews)
                .imageUrl("https://example.test/img/" + id + ".jpg")
                .vendorName(vendor)
                .vendorId(1000L + id)
                .categoryTitle("ماگ و فنجان")
                .preparationDays(prepDays)
                .freeShipping(false)
                .productUrl(url);
    }

    @Test
    void regressionScenarioExposesGroundedRecommendationsAndPersianComparison() {
        AppConfig config = TestData.config().priceUnit(PriceUnit.RIAL).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(mug(53482927L, "ماگ سرامیکی گیمینگ طرح رد دد 2", 4_800_000L,
                "ایران تِک", 0.0, 0, "https://basalam.com/p/53482927", 1).build());
        api.searchResults.add(mug(72764927L, "ماگ سرامیک اساسین کرید گیمینگ کد 175", 5_640_000L,
                "فروشگاه آپادانا 🍀", 0.0, 0, null, 4).build());
        api.searchResults.add(mug(19676383L, "ماگ طرح بازی جی تی ای GTA V کد gtav-48", 2_740_000L,
                "چاپین (چاپ هدیه برای شما ✅)", 5.0, 1, "https://evil.example/p/19676383", 1).build());

        api.details.put(53482927L, mug(53482927L, "ماگ سرامیکی گیمینگ طرح رد دد 2", 4_800_000L,
                        "ایران تِک", 0.0, 0, null, 1)
                .inventory(1).variantStock(1).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .attributes(List.of(
                        new ProductAttribute("جنس", "سرامیک"),
                        new ProductAttribute("وزن", "345", "گرم")))
                .variants(List.of(new ProductVariant(9001L, 1, 4_800_000L, null, "SKU-RDR2",
                        null, List.of(new ProductVariant.PropertyValue(
                                new ProductVariant.Property(1L, "طرح"),
                                new ProductVariant.Value(1L, "رد دد 2", null))))))
                .detailLoaded(true).build());
        api.details.put(72764927L, mug(72764927L, "ماگ سرامیک اساسین کرید گیمینگ کد 175", 5_640_000L,
                        "فروشگاه آپادانا 🍀", 0.0, 0, null, 4)
                .inventory(5).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .detailLoaded(true).build());
        api.details.put(19676383L, mug(19676383L, "ماگ طرح بازی جی تی ای GTA V کد gtav-48", 2_740_000L,
                        "چاپین (چاپ هدیه برای شما ✅)", 5.0, 1, null, 1)
                .inventory(30).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .detailLoaded(true).build());

        String reason1 = "جنس سرامیک و طرح رد دد موجود است";
        String reason2 = "ماگ سرامیک اساسین کرید مطابق درخواست شما است";
        String reason3 = "گزینه مناسب با امتیاز خوب";
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "ماگ گیمینگ")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 53482927L)),
                    FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 72764927L)),
                    FakeLlmClient.call("d3", "get_product_details", FakeLlmClient.args("product_id", 19676383L)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", 53482927L, "reason", reason1),
                            Map.of("product_id", 72764927L, "reason", reason2),
                            Map.of("product_id", 19676383L, "reason", reason3)))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, REGRESSION_REQUEST);

            assertEquals(AgentState.PRESENT, session.state);
            assertEquals(3, session.recommendations.size());
            assertEquals(List.of(53482927L, 72764927L, 19676383L),
                    session.recommendations.stream().map(r -> r.productId()).toList());

            String viewText = Json.write(agent.view(session));
            assertFalse(viewText.contains("تومان"));
            assertFalse(viewText.contains("com.basalam.model.Product"));
            JsonNode view = Json.parse(viewText);

            // Existing top-level fields remain present for backward compatibility.
            assertTrue(view.has("assistantMessage"));
            assertTrue(view.has("recommendations"));
            assertTrue(view.has("checkout"));
            assertTrue(view.has("priceUnit"));
            assertTrue(view.has("priceUnitLabel"));
            assertEquals("RIAL", view.get("priceUnit").asText());
            assertEquals("ریال", view.get("priceUnitLabel").asText());
            assertEquals("IRR", view.get("currency").asText());
            assertEquals("ریال", view.get("currencyLabel").asText());

            JsonNode recs = view.get("recommendations");
            assertEquals(3, recs.size());
            JsonNode first = recs.get(0);
            // Legacy recommendation keys are preserved.
            for (String legacyKey : List.of("id", "title", "priceRaw", "priceDisplay", "rating",
                    "reviewCount", "reason", "saleability", "imageUrl", "productUrl", "vendor",
                    "freeShipping", "preparationDays")) {
                assertTrue(first.has(legacyKey), "missing legacy key " + legacyKey);
            }
            assertEquals(53482927L, first.get("id").asLong());
            assertEquals("ماگ سرامیکی گیمینگ طرح رد دد 2", first.get("title").asText());
            assertEquals(4_800_000L, first.get("priceRaw").asLong());
            assertEquals("4,800,000 ریال", first.get("priceDisplay").asText());
            assertEquals("IRR", first.get("currency").asText());
            assertEquals("ریال", first.get("currencyLabel").asText());
            assertEquals("RIAL", first.get("priceUnit").asText());
            assertEquals("ریال", first.get("priceUnitLabel").asText());
            assertEquals("ایران تِک", first.get("vendor").asText());
            assertEquals("https://basalam.com/p/53482927", first.get("productUrl").asText());
            assertEquals("https://example.test/img/53482927.jpg", first.get("imageUrl").asText());
            assertEquals(0.0, first.get("rating").asDouble());
            assertEquals(0, first.get("reviewCount").asInt());
            assertEquals(reason1, first.get("reason").asText());
            assertEquals("confirmed_saleable", first.get("saleability").asText());
            assertTrue(first.get("saleable").asBoolean());
            assertTrue(first.get("detailLoaded").asBoolean());
            assertEquals("detail", first.get("evidenceLevel").asText());
            assertTrue(first.get("availability").get("confirmed").asBoolean());
            assertEquals("detail_is_saleable", first.get("availability").get("source").asText());
            assertEquals(1, first.get("availability").get("inventory").asInt());
            assertEquals("detail", first.get("saleabilityEvidence").get("source").asText());
            assertEquals("is_saleable", first.get("saleabilityEvidence").get("field").asText());
            assertTrue(first.get("saleabilityEvidence").get("value").asBoolean());
            assertEquals(1, first.get("preparationDays").asInt());
            assertFalse(first.get("freeShipping").asBoolean());
            assertEquals(1, first.get("shipping").get("preparationDays").asInt());
            assertFalse(first.get("shipping").get("freeShipping").asBoolean());
            assertFalse(first.get("attributes").isNull());
            assertEquals("جنس", first.get("attributes").get(0).get("key").asText());
            assertEquals("سرامیک", first.get("attributes").get(0).get("value").asText());
            assertEquals("گرم", first.get("attributes").get(1).get("unit").asText());
            assertEquals(1, first.get("variants").size());
            assertEquals(9001L, first.get("variants").get(0).get("id").asLong());
            assertEquals("4,800,000 ریال", first.get("variants").get(0).get("price_display").asText());
            assertEquals("طرح", first.get("variants").get(0).get("properties").get(0).get("property").asText());

            JsonNode second = recs.get(1);
            assertEquals(72764927L, second.get("id").asLong());
            assertEquals(5_640_000L, second.get("priceRaw").asLong());
            assertEquals("5,640,000 ریال", second.get("priceDisplay").asText());
            assertEquals("فروشگاه آپادانا 🍀", second.get("vendor").asText());
            assertTrue(second.has("productUrl"));
            assertTrue(second.get("productUrl").isNull());
            assertTrue(second.has("attributes"));
            assertTrue(second.get("attributes").isNull());
            assertTrue(second.has("variants"));
            assertTrue(second.get("variants").isNull());
            assertEquals(4, second.get("preparationDays").asInt());

            JsonNode third = recs.get(2);
            assertEquals(19676383L, third.get("id").asLong());
            assertEquals(2_740_000L, third.get("priceRaw").asLong());
            assertEquals("2,740,000 ریال", third.get("priceDisplay").asText());
            assertEquals(5.0, third.get("rating").asDouble());
            assertEquals(1, third.get("reviewCount").asInt());
            assertTrue(third.get("productUrl").isNull(), "untrusted host must not be exposed");
            assertTrue(third.get("attributes").isNull());
            assertTrue(third.get("variants").isNull());

            String message = session.assistantMessage;
            assertNotNull(message);
            assertFalse(message.contains("تومان"));

            // Actual products, rial prices, sellers, verified facts, reasons, and links.
            assertTrue(message.contains("ماگ سرامیکی گیمینگ طرح رد دد 2"));
            assertTrue(message.contains("ماگ سرامیک اساسین کرید گیمینگ کد 175"));
            assertTrue(message.contains("ماگ طرح بازی جی تی ای GTA V کد gtav-48"));
            assertTrue(message.contains("4,800,000 ریال"));
            assertTrue(message.contains("5,640,000 ریال"));
            assertTrue(message.contains("2,740,000 ریال"));
            assertTrue(message.contains("ایران تِک"));
            assertTrue(message.contains("فروشگاه آپادانا 🍀"));
            assertTrue(message.contains("چاپین (چاپ هدیه برای شما ✅)"));
            assertTrue(message.contains("لینک مستقیم: https://basalam.com/p/53482927"));
            assertFalse(message.contains("evil.example"));
            assertTrue(message.contains("لینک مستقیم: در داده‌های فعلی در دسترس نیست"));
            assertTrue(message.contains("جنس: سرامیک"));
            assertTrue(message.contains("وزن: 345 گرم"));
            assertTrue(message.contains("ویژگی‌های تکمیلی (مانند جنس) در داده‌های محصول ثبت نشده است."));
            assertTrue(message.contains(reason1));
            assertTrue(message.contains(reason2));
            assertTrue(message.contains(reason3));
            assertTrue(message.contains("تأییدشده از جزئیات محصول (is_saleable=true)"));
            assertTrue(message.contains("مبنای شواهد: جزئیات محصول (detail)"));
            assertTrue(message.contains("آماده‌سازی: 1 روز"));
            assertTrue(message.contains("آماده‌سازی: 4 روز"));
            assertTrue(message.contains("ارسال رایگان: خیر"));

            // Multi-option comparison is derived from the same structured prices/ratings/prep times.
            assertTrue(message.contains("مقایسه:"));
            assertTrue(message.contains("ارزان‌ترین گزینه «ماگ طرح بازی جی تی ای GTA V کد gtav-48» با قیمت 2,740,000 ریال است"));
            assertTrue(message.contains("اختلاف با گران‌ترین گزینه: 2,900,000 ریال"));
            assertTrue(message.contains("بیشترین امتیاز ثبت‌شده مربوط به «ماگ طرح بازی جی تی ای GTA V کد gtav-48» است (5.0 از ۵ با 1 نظر)"));
            assertTrue(message.contains("کمترین زمان آماده‌سازی مربوط به «ماگ سرامیکی گیمینگ طرح رد دد 2» با 1 روز است"));

            // Natural-language / structured-data consistency.
            for (int i = 0; i < recs.size(); i++) {
                JsonNode rec = recs.get(i);
                assertTrue(message.contains(rec.get("title").asText()));
                assertTrue(message.contains(rec.get("priceDisplay").asText()));
                assertTrue(message.contains(rec.get("vendor").asText()));
                assertTrue(message.contains(rec.get("reason").asText()));
                if (rec.get("productUrl").isNull()) {
                    assertTrue(message.contains("لینک مستقیم: در داده‌های فعلی در دسترس نیست"));
                } else {
                    assertTrue(message.contains(rec.get("productUrl").asText()));
                }
            }
        }
    }

    @Test
    void explicitTomanConfigStillPresentsRialWithoutDividingOrTrustingLlmText() {
        AppConfig config = TestData.config().priceUnit(PriceUnit.TOMAN).build();
        assertEquals(PriceUnit.RIAL, AppConfig.fromEnv(Map.of()).priceUnit);
        assertEquals(PriceUnit.RIAL, AppConfig.fromEnv(Map.of("BASALAM_PRICE_UNIT", "UNKNOWN")).priceUnit);
        assertEquals(PriceUnit.TOMAN, AppConfig.fromEnv(Map.of("BASALAM_PRICE_UNIT", "TOMAN")).priceUnit);

        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(mug(501L, "ماگ تست ریال", 1_234_567L, "فروشنده تست",
                4.2, 3, "https://basalam.com/p/501", 2).build());
        api.details.put(501L, mug(501L, "ماگ تست ریال", 1_234_567L, "فروشنده تست",
                        4.2, 3, null, 2)
                .inventory(2).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .detailLoaded(true).build());

        String contradictoryLlmText = "قیمت این ماگ 123,456 تومان است.";
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "ماگ")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 501L)));
            case 2 -> new LlmResponse(
                    LlmMessage.assistantToolCalls(contradictoryLlmText, List.of(
                            FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products", List.of(
                                    Map.of("product_id", 501L, "reason", "گزینه مناسب")))))),
                    new LlmUsage(10, 5, 15), "tool_calls");
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "یه ماگ مناسب می‌خوام");

            JsonNode view = Json.parse(Json.write(agent.view(session)));
            assertEquals("RIAL", view.get("priceUnit").asText());
            JsonNode rec = view.get("recommendations").get(0);
            assertEquals(1_234_567L, rec.get("priceRaw").asLong());
            assertEquals("1,234,567 ریال", rec.get("priceDisplay").asText());
            assertEquals("https://basalam.com/p/501", rec.get("productUrl").asText());

            assertTrue(session.assistantMessage.contains("1,234,567 ریال"));
            assertFalse(session.assistantMessage.contains("تومان"));
            assertFalse(session.assistantMessage.contains("123,456"));
            assertFalse(session.assistantMessage.contains("123,457"));
            assertFalse(session.assistantMessage.contains(contradictoryLlmText));
            assertTrue(session.history.stream().anyMatch(m -> "assistant".equals(m.role())
                    && m.content() != null && m.content().contains(contradictoryLlmText)));
        }
    }

    @Test
    void unconfirmedSaleabilityCandidateIsNeverRecommendedOrPresentedAsPurchasable() {
        AppConfig config = TestData.config().priceUnit(PriceUnit.RIAL).build();
        FakeBasalamApi api = new FakeBasalamApi();
        Product candidate = Product.builder().id(77L).title("کالای بدون تأیید فروش")
                .price(150_000L).inventory(4).imageUrl("https://example.test/img/77.jpg")
                .productUrl("https://basalam.com/p/77").vendorName("فروشنده 77").build();
        api.searchResults.add(candidate);
        api.details.put(77L, Product.builder().id(77L).title("کالای بدون تأیید فروش")
                .price(150_000L).inventory(4).canAddToCart(true)
                .productUrl("https://basalam.com/p/77").vendorName("فروشنده 77")
                .detailLoaded(true).build());

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "کالا")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 77L)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", 77L, "reason", "مناسب است")))));
            default -> FakeLlmClient.text("");
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "کالای مناسب می‌خوام");

            assertTrue(session.recommendations.isEmpty());
            JsonNode view = Json.parse(Json.write(agent.view(session)));
            assertEquals(0, view.get("recommendations").size());
            assertTrue(session.state == AgentState.PRESENT, "state=" + session.state + " msg=" + session.assistantMessage);
            assertTrue(session.assistantMessage.contains("تأیید نشد"),
                    "actual message: " + session.assistantMessage);
            assertFalse(session.assistantMessage.contains("کالای بدون تأیید فروش"));
            assertFalse(session.assistantMessage.contains("150,000 ریال"));
        }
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
    void recommendationReasonsRejectUnsupportedContradictoryUrlsAndNewlineClaims() {
        AppConfig config = TestData.config().priceUnit(PriceUnit.RIAL).build();
        FakeBasalamApi api = new FakeBasalamApi();
        long[] ids = {801L, 802L, 803L};
        for (long id : ids) {
            api.searchResults.add(mug(id, "ماگ سرامیکی " + id, 1_000_000L + id,
                    "فروشنده " + id, 4.0, 2, "https://basalam.com/p/" + id, 1).build());
            api.details.put(id, mug(id, "ماگ سرامیکی " + id, 1_000_000L + id,
                            "فروشنده " + id, 4.0, 2, null, 1)
                    .inventory(2).variantStock(2).canAddToCart(true).saleable(true)
                    .showable(true).available(true).published(true)
                    .attributes(List.of(new ProductAttribute("جنس", "سرامیک")))
                    .description("ماگ سرامیکی ساده")
                    .detailLoaded(true).build());
        }
        String reason1 = "جنس چرم طبیعی با ابعاد 30 سانتی و ارسال رایگان و موجودی 99 عدد است";
        String reason2 = "قیمت این محصول 123456 تومان است";
        String reason3 = "گزینه مناسب\nhttps://evil.example/p/3";
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "ماگ")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 801L)),
                    FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 802L)),
                    FakeLlmClient.call("d3", "get_product_details", FakeLlmClient.args("product_id", 803L)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", 801L, "reason", reason1),
                            Map.of("product_id", 802L, "reason", reason2),
                            Map.of("product_id", 803L, "reason", reason3)))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "ماگ مناسب می‌خوام");

            assertEquals(3, session.recommendations.size());
            for (Recommendation rec : session.recommendations) {
                String reason = rec.reason();
                assertNotNull(reason);
                assertTrue(reason.contains("ریال"), "grounded fallback must use rial: " + reason);
                assertFalse(reason.contains("تومان"));
                assertFalse(reason.contains("123456"));
                assertFalse(reason.contains("چرم"));
                assertFalse(reason.contains("ابعاد"));
                assertFalse(reason.contains("99"));
                assertFalse(reason.contains("ارسال رایگان"));
                assertFalse(reason.contains("evil.example"));
                assertFalse(reason.contains("\n"));
            }
            JsonNode view = Json.parse(Json.write(agent.view(session)));
            for (JsonNode rec : view.get("recommendations")) {
                String reason = rec.get("reason").asText();
                assertFalse(reason.contains("تومان"));
                assertFalse(reason.contains("evil.example"));
                assertFalse(reason.contains("چرم"));
            }
            assertFalse(session.assistantMessage.contains("تومان"));
            assertFalse(session.assistantMessage.contains("evil.example"));
            assertFalse(session.assistantMessage.contains("چرم"));
        }
    }

    @Test
    void searchOnlyVariantsAttributesGroupsAndSummaryAreNeverExposedAsDetailConfirmed() {
        AppConfig config = TestData.config().priceUnit(PriceUnit.RIAL).build();
        FakeBasalamApi api = new FakeBasalamApi();
        Product searchOnly = mug(901L, "ماگ سرامیکی 901", 2_000_000L,
                "فروشنده 901", 4.0, 2, "https://basalam.com/p/901", 1)
                .summary("خلاصه فهرست")
                .variants(List.of(new ProductVariant(10L, 4, 2_000_000L, null, "LIST-SKU",
                        null, List.of(new ProductVariant.PropertyValue(
                        new ProductVariant.Property(1L, "رنگ"),
                        new ProductVariant.Value(1L, "لیست-نادرست", null))))))
                .attributes(List.of(new ProductAttribute("جنس", "الیاف-تست")))
                .attributeGroups(List.of(new ProductAttributeGroup("گروه-لیست",
                        List.of(new ProductAttribute("کد", "لیست-کد")))))
                .build();
        api.searchResults.add(searchOnly);
        api.details.put(901L, mug(901L, "ماگ سرامیکی 901", 2_000_000L,
                        "فروشنده 901", 4.0, 2, null, 1)
                .inventory(2).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .description("توضیح معتبر جزئیات")
                .detailLoaded(true).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "ماگ")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 901L)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", 901L, "reason", "گزینه مناسب")))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "ماگ مناسب می‌خوام");

            JsonNode detail = toolJson(session, "d1");
            assertTrue(detail.get("variants").isNull(), "search/list variants must not become detail variants");
            assertEquals("search_or_list", detail.get("variants_evidence_level").asText());
            assertTrue(detail.get("attributes").isNull());
            assertEquals("search_or_list", detail.get("attributes_evidence_level").asText());
            assertTrue(detail.get("attribute_groups").isNull());
            assertEquals("search_or_list", detail.get("attribute_groups_evidence_level").asText());
            assertTrue(detail.get("summary").isNull(), "search/list summary must not be upgraded to detail summary");
            assertEquals("توضیح معتبر جزئیات", detail.get("description").asText());

            JsonNode view = Json.parse(Json.write(agent.view(session)));
            JsonNode rec = view.get("recommendations").get(0);
            assertTrue(rec.get("variants").isNull());
            assertEquals("search_or_list", rec.get("variantsEvidenceLevel").asText());
            assertTrue(rec.get("attributes").isNull());
            assertEquals("search_or_list", rec.get("attributesEvidenceLevel").asText());
            assertTrue(rec.get("attributeGroups").isNull());
            assertEquals("search_or_list", rec.get("attributeGroupsEvidenceLevel").asText());
            assertTrue(rec.get("summary").isNull());
            assertTrue(rec.get("availability").get("confirmed").asBoolean());

            String message = session.assistantMessage;
            assertTrue(message.contains("فقط در داده‌های فهرست/جست‌وجو موجود است"));
            assertTrue(message.contains("توضیح معتبر جزئیات"));
            assertFalse(message.contains("لیست-نادرست"));
            assertFalse(message.contains("الیاف-تست"));
            assertFalse(message.contains("لیست-کد"));
            assertFalse(message.contains("خلاصه فهرست"));
        }
    }

    @Test
    void detailProvidedVariantsAttributesAndGroupsAreExposedWithDetailProvenance() {
        AppConfig config = TestData.config().priceUnit(PriceUnit.RIAL).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(mug(902L, "ماگ تست 902", 2_100_000L,
                "فروشنده 902", 4.5, 3, "https://basalam.com/p/902", 2)
                .variants(List.of(new ProductVariant(10L, 1, 2_100_000L, null, "LIST-SKU",
                        null, List.of(new ProductVariant.PropertyValue(
                        new ProductVariant.Property(1L, "رنگ"),
                        new ProductVariant.Value(1L, "لیست-نادرست", null))))))
                .build());
        api.details.put(902L, mug(902L, "ماگ تست 902", 2_100_000L,
                        "فروشنده 902", 4.5, 3, null, 2)
                .inventory(3).variantStock(3).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .summary("خلاصه جزئیات")
                .description("توضیح جزئیات")
                .attributes(List.of(new ProductAttribute("جنس", "پنبه")))
                .attributeGroups(List.of(new ProductAttributeGroup("مشخصات",
                        List.of(new ProductAttribute("سایز", "بزرگ")))))
                .variants(List.of(new ProductVariant(20L, 3, 2_100_000L, null, "DETAIL-SKU",
                        null, List.of(new ProductVariant.PropertyValue(
                        new ProductVariant.Property(2L, "رنگ"),
                        new ProductVariant.Value(2L, "آبی", null))))))
                .detailLoaded(true).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "ماگ")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 902L)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", 902L, "reason", "جنس پنبه و رنگ آبی موجود است")))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "ماگ مناسب می‌خوام");

            JsonNode detail = toolJson(session, "d1");
            assertEquals("detail", detail.get("variants_evidence_level").asText());
            assertEquals(20L, detail.get("variants").get(0).get("id").asLong());
            assertEquals("detail", detail.get("attributes_evidence_level").asText());
            assertEquals("پنبه", detail.get("attributes").get(0).get("value").asText());
            assertEquals("detail", detail.get("attribute_groups_evidence_level").asText());
            assertEquals("خلاصه جزئیات", detail.get("summary").asText());

            JsonNode view = Json.parse(Json.write(agent.view(session)));
            JsonNode rec = view.get("recommendations").get(0);
            assertEquals("detail", rec.get("variantsEvidenceLevel").asText());
            assertEquals(20L, rec.get("variants").get(0).get("id").asLong());
            assertEquals("detail", rec.get("attributesEvidenceLevel").asText());
            assertEquals("detail", rec.get("attributeGroupsEvidenceLevel").asText());
            assertEquals("جنس پنبه و رنگ آبی موجود است", rec.get("reason").asText());

            String message = session.assistantMessage;
            assertTrue(message.contains("جنس: پنبه"));
            assertTrue(message.contains("سایز: بزرگ"));
            assertTrue(message.contains("رنگ: آبی"));
            assertTrue(message.contains("خلاصه محصول: خلاصه جزئیات"));
            assertTrue(message.contains("توضیحات محصول: توضیح جزئیات"));
            assertFalse(message.contains("لیست-نادرست"));
        }
    }

    @Test
    void characteristicSummaryUsesDetailEvidenceAndReportsTruncationHonestly() {
        AppConfig config = TestData.config().priceUnit(PriceUnit.RIAL).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(mug(951L, "محصول ویژگی 951", 1_000_000L,
                "فروشنده 951", 4.0, 1, "https://basalam.com/p/951", 1).build());
        api.searchResults.add(mug(952L, "محصول ویژگی 952", 1_100_000L,
                "فروشنده 952", 4.0, 1, "https://basalam.com/p/952", 1).build());
        api.searchResults.add(mug(953L, "محصول ویژگی 953", 1_200_000L,
                "فروشنده 953", 4.0, 1, "https://basalam.com/p/953", 1).build());
        api.details.put(951L, mug(951L, "محصول ویژگی 951", 1_000_000L,
                        "فروشنده 951", 4.0, 1, null, 1)
                .inventory(2).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .summary("خلاصه معتبر محصول")
                .description("توضیح معتبر محصول")
                .attributes(List.of(new ProductAttribute("جنس", "سرامیک")))
                .attributeGroups(List.of(new ProductAttributeGroup("مشخصات",
                        List.of(new ProductAttribute("وزن", "250", "گرم")))))
                .variants(List.of(new ProductVariant(1L, 2, 1_000_000L, null, "SKU-951",
                        null, List.of(new ProductVariant.PropertyValue(
                        new ProductVariant.Property(1L, "رنگ"),
                        new ProductVariant.Value(1L, "آبی", null))))))
                .detailLoaded(true).build());
        List<ProductAttribute> manyAttributes = List.of(
                new ProductAttribute("k1", "v1"),
                new ProductAttribute("k2", "v2"),
                new ProductAttribute("k3", "v3"),
                new ProductAttribute("k4", "v4"),
                new ProductAttribute("k5", "v5"));
        api.details.put(952L, mug(952L, "محصول ویژگی 952", 1_100_000L,
                        "فروشنده 952", 4.0, 1, null, 1)
                .inventory(2).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .attributes(manyAttributes)
                .detailLoaded(true).build());
        api.details.put(953L, mug(953L, "محصول ویژگی 953", 1_200_000L,
                        "فروشنده 953", 4.0, 1, null, 1)
                .inventory(2).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .summary("خلاصه دوم")
                .description("توضیح دوم")
                .detailLoaded(true).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "محصول")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 951L)),
                    FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 952L)),
                    FakeLlmClient.call("d3", "get_product_details", FakeLlmClient.args("product_id", 953L)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", 951L, "reason", "گزینه مناسب"),
                            Map.of("product_id", 952L, "reason", "گزینه مناسب"),
                            Map.of("product_id", 953L, "reason", "گزینه مناسب")))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "محصول مناسب می‌خوام");

            String message = session.assistantMessage;
            assertTrue(message.contains("جنس: سرامیک"));
            assertTrue(message.contains("وزن: 250 گرم"));
            assertTrue(message.contains("رنگ: آبی"));
            assertTrue(message.contains("خلاصه محصول: خلاصه معتبر محصول"));
            assertTrue(message.contains("توضیحات محصول: توضیح معتبر محصول"));
            assertTrue(message.contains("k4: v4"));
            assertFalse(message.contains("k5: v5"));
            assertTrue(message.contains("… (فهرست ویژگی‌ها کوتاه شده است)"));
            assertTrue(message.contains("خلاصه محصول: خلاصه دوم"));
            assertTrue(message.contains("توضیحات محصول: توضیح دوم"));
            assertFalse(message.contains("ویژگی‌های تکمیلی (مانند جنس) در داده‌های محصول ثبت نشده است."));
        }
    }

    @Test
    void stateAndCheckoutSerializationRevalidateProductUrlsAndInstructions() {
        AppConfig config = TestData.config().priceUnit(PriceUnit.RIAL).build();
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> FakeLlmClient.text(""));
        try (ShoppingAgent agent = agent(config, llm, new FakeBasalamApi())) {
            AgentSession session = agent.newSession();
            session.checkoutStart = new CheckoutStart(
                    "راهنما https://evil.example/p/1 و javascript:alert(1) و https://basalam.com/p/5",
                    "https://evil.example/p/6");
            JsonNode view = Json.parse(Json.write(agent.view(session)));
            assertTrue(view.get("checkout").get("productLink").isNull());
            String instructions = view.get("checkout").get("instructions").asText();
            assertFalse(instructions.contains("evil.example"));
            assertFalse(instructions.contains("javascript:"));
            assertTrue(instructions.contains("https://basalam.com/p/5"));
            assertTrue(instructions.contains("لینک نامعتبر حذف شد"));
        }
    }

    @Test
    void availabilityConfirmedRequiresDetailEvidenceAndNeverTrustsListSaleability() {
        AppConfig config = TestData.config().priceUnit(PriceUnit.RIAL).build();
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> FakeLlmClient.text(""));
        try (ShoppingAgent agent = agent(config, llm, new FakeBasalamApi())) {
            AgentSession session = agent.newSession();
            Product listOnly = Product.builder().id(1L).title("کالای فهرست")
                    .price(100_000L).saleable(true).detailLoaded(false).build();
            session.candidates.put(1L, listOnly);
            session.recommendations.add(new Recommendation(1L, "گزینه مناسب"));
            JsonNode view = Json.parse(Json.write(agent.view(session)));
            JsonNode rec = view.get("recommendations").get(0);
            assertTrue(rec.get("saleable").isNull());
            assertEquals("unknown", rec.get("saleability").asText());
            assertEquals("search", rec.get("evidenceLevel").asText());
            JsonNode availability = rec.get("availability");
            assertFalse(availability.get("confirmed").asBoolean());
            assertTrue(availability.get("saleable").isNull());
            assertEquals("unknown", availability.get("saleability").asText());
            assertEquals("search_or_list_unknown", availability.get("source").asText());
            JsonNode evidence = rec.get("saleabilityEvidence");
            assertTrue(evidence.get("value").isNull());
            assertEquals("unknown", evidence.get("status").asText());
            assertFalse(evidence.get("confirmedSaleable").asBoolean());
            assertFalse(evidence.get("confirmedUnsaleable").asBoolean());
        }
    }

    @Test
    void oversizedAndDeeplyNestedDiscountPayloadsAreBoundedInDetailAndState() {
        AppConfig config = TestData.config().priceUnit(PriceUnit.RIAL).build();
        ObjectNode discount = JsonNodeFactory.instance.objectNode();
        ObjectNode nested = discount;
        for (int i = 0; i < 25; i++) {
            ObjectNode child = JsonNodeFactory.instance.objectNode();
            nested.set("n" + i, child);
            nested = child;
        }
        nested.put("leaf", "L".repeat(4000));
        discount.put("longText", "T".repeat(4000));
        ArrayNode bigArray = JsonNodeFactory.instance.arrayNode();
        for (int i = 0; i < 500; i++) {
            bigArray.add("item-" + i);
        }
        discount.set("bigArray", bigArray);
        ObjectNode manyKeys = JsonNodeFactory.instance.objectNode();
        for (int i = 0; i < 100; i++) {
            manyKeys.put("key-" + i, "value-" + i);
        }
        discount.set("manyKeys", manyKeys);

        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(mug(960L, "ماگ تخفیف بزرگ", 3_000_000L,
                "فروشنده 960", 4.0, 1, "https://basalam.com/p/960", 1).build());
        api.details.put(960L, mug(960L, "ماگ تخفیف بزرگ", 3_000_000L,
                        "فروشنده 960", 4.0, 1, null, 1)
                .inventory(3).variantStock(3).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .discount(discount.deepCopy())
                .variants(List.of(new ProductVariant(1L, 3, 3_000_000L, null, "SKU-960",
                        discount.deepCopy(), List.of())))
                .detailLoaded(true).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "ماگ")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 960L)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", 960L, "reason", "گزینه مناسب")))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "ماگ مناسب می‌خوام");

            JsonNode detail = toolJson(session, "d1");
            assertTrue(detail.get("discount_truncated").asBoolean());
            assertTrue(Json.write(detail.get("discount")).length() < 4000);
            JsonNode variant = detail.get("variants").get(0);
            assertTrue(variant.get("discount_truncated").asBoolean());
            assertTrue(Json.write(variant.get("discount")).length() < 4000);

            JsonNode view = Json.parse(Json.write(agent.view(session)));
            JsonNode recVariant = view.get("recommendations").get(0).get("variants").get(0);
            assertTrue(recVariant.get("discount_truncated").asBoolean());
            assertTrue(Json.write(recVariant.get("discount")).length() < 4000);
            assertFalse(Json.write(view).contains("L".repeat(250)));
            assertFalse(Json.write(view).contains("T".repeat(250)));
        }
    }

    @Test
    void recommendationReasonsRejectMarkupAndContradictoryNegation() {
        AppConfig config = TestData.config().priceUnit(PriceUnit.RIAL)
                .maxDetailFetches(6).maxRecommendations(6).build();
        FakeBasalamApi api = new FakeBasalamApi();
        long[] ids = {811L, 812L, 813L, 814L, 815L, 816L};
        for (long id : ids) {
            api.searchResults.add(mug(id, "ماگ تست " + id, 1_000_000L + id,
                    "فروشنده " + id, 4.0, 2, "https://basalam.com/p/" + id, 1).build());
            api.details.put(id, mug(id, "ماگ تست " + id, 1_000_000L + id,
                            "فروشنده " + id, 4.0, 2, null, 1)
                    .inventory(2).variantStock(2).canAddToCart(true).saleable(true)
                    .showable(true).available(true).published(true)
                    .attributes(List.of(new ProductAttribute("جنس", "پنبه"),
                            new ProductAttribute("رنگ", "مشکی")))
                    .detailLoaded(true).build());
        }
        String validCotton = "جنس پنبه و رنگ مشکی موجود است";
        String validNormalized = "گزینه مناسب و باکیفیت";
        String[] reasons = {
                "<قیمت ۹۹۹ تومان> گزینه مناسب",
                "<جنس چرم> گزینه مناسب",
                "موجود نیست",
                "بدون پنبه",
                validCotton,
                "گزینه\nمناسب\tو باکیفیت"
        };
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "ماگ")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 811L)),
                    FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", 812L)),
                    FakeLlmClient.call("d3", "get_product_details", FakeLlmClient.args("product_id", 813L)),
                    FakeLlmClient.call("d4", "get_product_details", FakeLlmClient.args("product_id", 814L)),
                    FakeLlmClient.call("d5", "get_product_details", FakeLlmClient.args("product_id", 815L)),
                    FakeLlmClient.call("d6", "get_product_details", FakeLlmClient.args("product_id", 816L)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", 811L, "reason", reasons[0]),
                            Map.of("product_id", 812L, "reason", reasons[1]),
                            Map.of("product_id", 813L, "reason", reasons[2]),
                            Map.of("product_id", 814L, "reason", reasons[3]),
                            Map.of("product_id", 815L, "reason", reasons[4]),
                            Map.of("product_id", 816L, "reason", reasons[5])))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "ماگ مناسب می‌خوام");

            assertEquals(6, session.recommendations.size());
            for (int i = 0; i < 4; i++) {
                String reason = session.recommendations.get(i).reason();
                assertNotNull(reason);
                assertTrue(reason.contains("ریال"), "rejected reason must use rial fallback: " + reason);
                for (String forbidden : List.of("<", ">", "تومان", "999", "۹۹۹", "چرم", "نیست", "بدون")) {
                    assertFalse(reason.contains(forbidden), "unexpected '" + forbidden + "' in " + reason);
                }
            }
            assertEquals(validCotton, session.recommendations.get(4).reason());
            assertEquals(validNormalized, session.recommendations.get(5).reason());

            JsonNode view = Json.parse(Json.write(agent.view(session)));
            JsonNode recs = view.get("recommendations");
            assertEquals(6, recs.size());
            assertEquals(AgentState.PRESENT, session.state);
            assertEquals("PRESENT", view.get("state").asText());
            assertEquals(session.assistantMessage, view.get("assistantMessage").asText());
            for (int i = 0; i < 6; i++) {
                assertEquals(session.recommendations.get(i).reason(), recs.get(i).get("reason").asText());
            }
            String message = session.assistantMessage;
            assertTrue(message.contains(validCotton));
            assertTrue(message.contains(validNormalized));
            assertFalse(message.contains("<قیمت"));
            assertFalse(message.contains("<جنس"));
            assertFalse(message.contains("تومان"));
            assertFalse(message.contains("چرم"));
            assertFalse(message.contains("بدون پنبه"));
        }
    }

    @Test
    void searchListAvailabilityIsNotPresentedAsDetailConfirmedAfterMerge() {
        AppConfig config = TestData.config().priceUnit(PriceUnit.RIAL).build();
        FakeBasalamApi api = new FakeBasalamApi();
        long mergedId = 970L;
        long detailId = 971L;
        api.searchResults.add(mug(mergedId, "ماگ 970", 2_000_000L,
                "فروشنده 970", 4.0, 2, "https://basalam.com/p/970", 1)
                .inventory(5).variantStock(5).canAddToCart(true)
                .showable(true).available(true).published(true)
                .detailLoaded(false).build());
        api.searchResults.add(mug(detailId, "ماگ 971", 2_100_000L,
                "فروشنده 971", 4.2, 3, "https://basalam.com/p/971", 1).build());
        api.details.put(mergedId, mug(mergedId, "ماگ 970", 2_000_000L,
                        "فروشنده 970", 4.0, 2, null, 1)
                .saleable(true).detailLoaded(true).build());
        api.details.put(detailId, mug(detailId, "ماگ 971", 2_100_000L,
                        "فروشنده 971", 4.2, 3, null, 1)
                .inventory(3).variantStock(3).canAddToCart(true).saleable(true)
                .showable(true).available(true).detailLoaded(true).build());
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "ماگ")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", mergedId)),
                    FakeLlmClient.call("d2", "get_product_details", FakeLlmClient.args("product_id", detailId)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", mergedId, "reason", "گزینه مناسب"),
                            Map.of("product_id", detailId, "reason", "گزینه مناسب")))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "ماگ مناسب می‌خوام");

            JsonNode mergedDetail = toolJson(session, "d1");
            assertTrue(mergedDetail.get("detail_loaded").asBoolean());
            assertEquals("confirmed_saleable", mergedDetail.get("saleability").asText());
            for (String field : List.of("inventory", "can_add_to_cart", "available",
                    "showable", "published", "variants_stock")) {
                assertTrue(mergedDetail.get(field).isNull(),
                        field + " from search/list must not appear as detail-confirmed");
            }
            assertEquals("search_or_list", mergedDetail.get("inventory_evidence_level").asText());
            JsonNode mergedEvidence = mergedDetail.get("availability_evidence");
            for (String field : List.of("inventory", "can_add_to_cart", "available",
                    "showable", "published", "variants_stock")) {
                assertEquals("search_or_list", mergedEvidence.get(field).get("source").asText());
                assertFalse(mergedEvidence.get(field).get("confirmed").asBoolean());
            }
            assertEquals(5, mergedEvidence.get("inventory").get("value").asInt());

            JsonNode providedDetail = toolJson(session, "d2");
            assertEquals(3, providedDetail.get("inventory").asInt());
            assertEquals(3, providedDetail.get("variants_stock").asInt());
            assertTrue(providedDetail.get("can_add_to_cart").asBoolean());
            assertTrue(providedDetail.get("available").asBoolean());
            assertTrue(providedDetail.get("showable").asBoolean());
            assertTrue(providedDetail.get("published").isNull());
            assertEquals("detail", providedDetail.get("inventory_evidence_level").asText());
            JsonNode providedEvidence = providedDetail.get("availability_evidence");
            for (String field : List.of("inventory", "can_add_to_cart", "available",
                    "showable", "variants_stock")) {
                assertEquals("detail", providedEvidence.get(field).get("source").asText());
                assertTrue(providedEvidence.get(field).get("confirmed").asBoolean());
            }

            JsonNode view = Json.parse(Json.write(agent.view(session)));
            JsonNode mergedRec = view.get("recommendations").get(0);
            for (String field : List.of("inventory", "canAddToCart", "available",
                    "showable", "published", "variantStock")) {
                assertTrue(mergedRec.get(field).isNull(),
                        field + " from search/list must not appear as detail-confirmed in view");
            }
            assertTrue(mergedRec.get("availability").get("confirmed").asBoolean());
            for (String field : List.of("inventory", "canAddToCart", "available",
                    "showable", "published", "variantStock")) {
                assertTrue(mergedRec.get("availability").get(field).isNull());
                JsonNode fieldEvidence = mergedRec.get("availabilityEvidence").get(field);
                assertEquals("search_or_list", fieldEvidence.get("source").asText());
                assertFalse(fieldEvidence.get("confirmed").asBoolean());
            }
            assertEquals(5, mergedRec.get("availabilityEvidence").get("inventory").get("value").asInt());

            JsonNode providedRec = view.get("recommendations").get(1);
            assertEquals(3, providedRec.get("inventory").asInt());
            assertEquals(3, providedRec.get("variantStock").asInt());
            assertTrue(providedRec.get("canAddToCart").asBoolean());
            assertTrue(providedRec.get("available").asBoolean());
            assertTrue(providedRec.get("showable").asBoolean());
            assertTrue(providedRec.get("availability").get("inventory").isInt());
            assertEquals(3, providedRec.get("availability").get("inventory").asInt());
            JsonNode providedViewEvidence = providedRec.get("availabilityEvidence");
            for (String field : List.of("inventory", "canAddToCart", "available",
                    "showable", "variantStock")) {
                assertEquals("detail", providedViewEvidence.get(field).get("source").asText());
                assertTrue(providedViewEvidence.get(field).get("confirmed").asBoolean());
            }

            Product stored = session.detailedProducts.get(mergedId);
            assertEquals(5, stored.inventory());
            assertEquals(Boolean.TRUE, stored.canAddToCart());
            assertEquals(Boolean.TRUE, stored.available());
            assertFalse(stored.inventoryDetailConfirmed());
            assertFalse(stored.canAddToCartDetailConfirmed());
            assertFalse(stored.availableDetailConfirmed());
            assertFalse(stored.showableDetailConfirmed());
            assertFalse(stored.publishedDetailConfirmed());
            assertFalse(stored.variantStockDetailConfirmed());
        }
    }
}
