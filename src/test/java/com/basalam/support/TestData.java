package com.basalam.support;

import com.basalam.config.AppConfig;
import com.basalam.config.PriceUnit;
import com.basalam.model.Product;

public final class TestData {
    private TestData() {}

    public static Product product(long id, String title, Long price) {
        return Product.builder()
                .id(id)
                .title(title)
                .price(price)
                .rating(4.4)
                .reviewCount(10)
                .inventory(5)
                .canAddToCart(true)
                .saleable(true)
                .imageUrl("https://example.test/img/" + id + ".jpg")
                .productUrl("https://basalam.com/p/" + id)
                .vendorName("فروشنده " + id)
                .vendorId(100L + id)
                .categoryTitle("دسته‌بندی")
                .preparationDays(2)
                .freeShipping(false)
                .summary("خلاصه محصول " + id)
                .build();
    }

    public static AppConfig.Builder config() {
        return new AppConfig.Builder()
                .basalamBaseUrl("http://127.0.0.1:1")
                .llmBaseUrl("http://127.0.0.1:1/v1")
                .llmApiKey("test-key-not-real")
                .llmModel("test-model")
                .priceUnit(PriceUnit.TOMAN)
                .checkoutMode("mock")
                .maxLlmRounds(6)
                .maxUniqueProducts(100)
                .compactRecordsLimit(20)
                .maxDetailFetches(5)
                .maxRecommendations(3)
                .softDeadlineMs(45_000)
                .hardDeadlineMs(90_000)
                .httpConnectTimeoutMs(500)
                .httpRequestTimeoutMs(1000)
                .httpMaxRetries(0)
                .paymentLogPath("target/test-payment-attempts.log");
    }
}
