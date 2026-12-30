package com.basalam;

import com.basalam.basalam.ProductUrl;
import com.basalam.checkout.CheckoutStart;
import com.basalam.checkout.ManualCheckoutGateway;
import com.basalam.checkout.MockCheckoutGateway;
import com.basalam.config.AppConfig;
import com.basalam.model.Product;
import com.basalam.support.FakeBasalamApi;
import com.basalam.support.TestData;
import com.basalam.util.Json;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductUrlTest {
    @Test
    void acceptsCanonicalBasalamStorefrontUrls() {
        assertEquals("https://basalam.com/p/123",
                ProductUrl.validateOrNull("https://basalam.com/p/123"));
        assertEquals("https://www.basalam.com/p/123?variant=4",
                ProductUrl.validateOrNull("https://www.basalam.com/p/123?variant=4"));
        assertEquals("http://BASALAM.COM/p/abc",
                ProductUrl.validateOrNull("http://BASALAM.COM/p/abc"));
    }

    @Test
    void rejectsMissingMalformedAndUntrustedUrls() {
        for (String invalid : new String[] {
                null,
                "",
                "   ",
                "not a url",
                "basalam.com/p/1",
                "//basalam.com/p/1",
                "https://basalam.com",
                "https://basalam.com/",
                "javascript:alert(1)",
                "ftp://basalam.com/p/1",
                "https://user@basalam.com/p/1",
                "https://basalam.com.evil.example/p/1",
                "https://evil.example/?next=https://basalam.com/p/1",
                "https://sub.basalam.com/p/1",
                "https://basalam.com:443/p/1",
                "https://basalam.com:8443/p/1",
                "https://user:pass@basalam.com/p/1",
                "https://basalam.com@evil.example/p/1",
                "https://basalam.com\\@evil.example/p/1",
                "javascript:alert(1)",
                "data:text/html,<script>alert(1)</script>",
                "https://basalam.com/p/1 with space",
                "https://basalam.com/p/\n1"
        }) {
            assertNull(ProductUrl.validateOrNull(invalid), "should reject: " + invalid);
        }
    }

    @Test
    void productConstructionCanonicalizesUrlsForDirectCallersAndLegacyConstructor() {
        Product valid = Product.builder().id(7L).title("کالا")
                .productUrl("https://www.basalam.com/p/7?variant=2").build();
        assertEquals("https://www.basalam.com/p/7?variant=2", valid.productUrl());

        Product untrusted = Product.builder().id(7L).title("کالا")
                .productUrl("https://evil.example/p/7").build();
        assertNull(untrusted.productUrl());

        Product port = Product.builder().id(7L).title("کالا")
                .productUrl("https://basalam.com:8443/p/7").build();
        assertNull(port.productUrl());

        Product legacy = new Product(
                7L, "کالا", 1_000L, 4.0, 1, 2, 1, true, true,
                "https://example.test/p.jpg", "https://evil.example/p/7",
                "فروشنده", 1L, "دسته", 1, false, false, false, "خلاصه", false);
        assertNull(legacy.productUrl());
    }

    @Test
    void checkoutStartAndAllCheckoutGatewaysRejectUntrustedProductUrls() {
        CheckoutStart direct = new CheckoutStart(
                "راهنما https://evil.example/p/1 و javascript:alert(1) و https://basalam.com/p/9",
                "https://evil.example/p/2");
        assertNull(direct.productLink());
        assertFalse(direct.instructions().contains("evil.example"));
        assertFalse(direct.instructions().contains("javascript:"));
        assertTrue(direct.instructions().contains("https://basalam.com/p/9"));
        assertTrue(direct.instructions().contains("لینک نامعتبر حذف شد"));

        Product valid = Product.builder().id(7L).title("کالا")
                .productUrl("https://basalam.com/p/7").build();
        Product untrusted = Product.builder().id(7L).title("کالا")
                .productUrl("https://evil.example/p/7").build();

        AppConfig config = TestData.config().checkoutMode("manual").build();
        ManualCheckoutGateway manual = new ManualCheckoutGateway(new FakeBasalamApi(), config);
        CheckoutStart manualValid = manual.beginCheckout(valid);
        assertEquals("https://basalam.com/p/7", manualValid.productLink());
        assertTrue(manualValid.instructions().contains("لینک محصول: https://basalam.com/p/7"));
        CheckoutStart manualInvalid = manual.beginCheckout(untrusted);
        assertNull(manualInvalid.productLink());
        assertFalse(manualInvalid.instructions().contains("evil.example"));
        assertTrue(manualInvalid.instructions().contains("لینک محصول در پاسخ API موجود نبود"));

        MockCheckoutGateway mock = new MockCheckoutGateway();
        assertEquals("https://basalam.com/p/7", mock.beginCheckout(valid).productLink());
        assertNull(mock.beginCheckout(untrusted).productLink());
        assertFalse(mock.beginCheckout(untrusted).instructions().contains("http"));
    }

    @Test
    void nullUrlSerializesExplicitlyInStructuredData() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("productUrl", ProductUrl.validateOrNull("https://evil.example/p/1"));
        String json = Json.write(data);
        assertTrue(json.contains("\"productUrl\":null"));
    }
}
