package com.basalam.internalcheckout;

import com.basalam.internalcheckout.builder.CheckoutRequestBuilderRegistry;
import com.basalam.internalcheckout.config.CheckoutEndpointRegistry;
import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.internalcheckout.domain.CheckoutUnsupportedException;
import com.basalam.internalcheckout.domain.CheckoutValidationException;
import com.basalam.internalcheckout.service.CheckoutService;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckoutRegistryAndBuilderTest {
    private final CheckoutRequestBuilderRegistry builders = new CheckoutRequestBuilderRegistry();

    private JsonNode body(CheckoutRequestPreview preview) {
        return Json.MAPPER.valueToTree(preview.body());
    }

    private CheckoutRequestPreview preview(String op, String json) {
        return builders.preview(op, Json.parse(json));
    }

    @Test
    void registryContainsStableAllowlistedMetadataAndSafeExecutionFlags() {
        var all = CheckoutEndpointRegistry.all();
        assertEquals(39, all.size());
        assertEquals(all.size(), all.stream().map(CheckoutEndpoint::id).distinct().count());
        assertTrue(CheckoutEndpointRegistry.find("internal.basket.read").isPresent());
        assertTrue(CheckoutEndpointRegistry.find("not.real").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> CheckoutEndpointRegistry.require("https://evil.example/x"));

        Set<String> unsupported = all.stream().filter(e -> !e.builderSupported())
                .map(CheckoutEndpoint::id).collect(Collectors.toSet());
        assertEquals(Set.of(
                "internal.basket.echo-update",
                "internal.address.create",
                "internal.address.update",
                "internal.factor.address.update",
                "internal.factor.method"), unsupported);

        for (CheckoutEndpoint e : all) {
            assertNotNull(e.id());
            assertFalse(e.purpose().isBlank());
            assertFalse(e.evidence().label().isBlank());
            assertFalse(e.implementationStatus().isBlank());
            assertFalse(e.testStatus().isBlank());
            assertFalse(e.sideEffect().isBlank());
            if (e.liveExecutionAllowed()) {
                assertEquals("GET", e.method(), e.id());
                assertEquals("READ_ONLY", e.sideEffect(), e.id());
                assertFalse(e.stateChanging(), e.id());
            }
            if (e.stateChanging()) {
                assertFalse(e.liveExecutionAllowed(), e.id());
            }
            assertFalse(e.official() && "POST".equals(e.method()) && e.liveExecutionAllowed(),
                    e.id() + " POST must never be live-read-only");
        }
        CheckoutEndpoint balance = CheckoutEndpointRegistry.require("official.wallet.balance");
        assertEquals("POST", balance.method());
        assertEquals("READ_SEMANTICS_POST_BLOCKED", balance.sideEffect());
        assertFalse(balance.liveExecutionAllowed());
        CheckoutEndpoint spend = CheckoutEndpointRegistry.require("official.wallet.spend-credit");
        assertTrue(spend.stateChanging());
        assertFalse(spend.liveExecutionAllowed());
    }

    @Test
    void everyBuilderSupportedSampleInputBuildsValidPreviewWithoutArbitraryUrlOrMethod() {
        for (CheckoutEndpoint e : CheckoutEndpointRegistry.all()) {
            if (!e.builderSupported()) continue;
            JsonNode sample = com.basalam.internalcheckout.config.CheckoutOperationCatalog.sampleInput(e.id());
            CheckoutRequestPreview p = builders.preview(e.id(), sample);
            assertEquals(e.id(), p.operation());
            assertEquals(e.method(), p.method());
            assertEquals(e.baseUrl(), p.baseUrl());
            assertTrue(p.url().startsWith(e.baseUrl() + p.resolvedPath()), e.id());
            assertTrue(Set.of(
                    CheckoutEndpointRegistry.INTERNAL_BASE,
                    CheckoutEndpointRegistry.INACTIVE_BASE,
                    CheckoutEndpointRegistry.OFFICIAL_BASE).contains(p.baseUrl()));
            assertFalse(p.resolvedPath().contains(".."));
            assertNotNull(p.headersDescription());
            assertTrue(p.headersDescription().containsKey("Authorization"));
            assertFalse(String.valueOf(p.headersDescription().get("Authorization")).contains("mock-secret"));
            assertFalse(p.headersDescription().containsKey("Host"));
        }
    }

    @Test
    void unsupportedOperationsAreExplicitlyRejectedByBuilder() {
        CheckoutUnsupportedException ex = assertThrows(CheckoutUnsupportedException.class,
                () -> builders.preview("internal.basket.echo-update", Json.parse("{}")));
        assertTrue(ex.getMessage().contains("پشتیبانی"));
        assertThrows(CheckoutUnsupportedException.class,
                () -> builders.preview("internal.address.create", Json.parse("{}")));
        assertThrows(CheckoutUnsupportedException.class,
                () -> builders.preview("internal.factor.method", Json.parse("{}")));
    }

    @Test
    void basketBuilderUsesCamelCaseBodyAndLightQueryAndValidatesInput() {
        CheckoutRequestPreview p = preview("internal.basket.add-item",
                "{\"productId\":10001,\"quantity\":2,\"variationId\":20001,\"light\":false}");
        assertEquals("POST", p.method());
        assertEquals("false", p.query().get("light"));
        JsonNode body = body(p);
        assertEquals(10001, body.get("productId").asLong());
        assertEquals(2, body.get("quantity").asLong());
        assertEquals(20001, body.get("variationId").asLong());
        assertFalse(body.has("product_id"));
        assertFalse(p.liveReadOnlyAllowed());
        assertEquals("MOCK_ONLY_LIVE_EXECUTION_DISABLED", p.executionReason());

        CheckoutValidationException missing = assertThrows(CheckoutValidationException.class,
                () -> preview("internal.basket.add-item", "{}"));
        assertFalse(missing.validationErrors().isEmpty());
        CheckoutValidationException unknown = assertThrows(CheckoutValidationException.class,
                () -> preview("internal.basket.add-item", "{\"productId\":1,\"token\":\"abc\"}"));
        assertTrue(unknown.validationErrors().stream().anyMatch(e -> e.contains("token")));
        assertThrows(CheckoutValidationException.class,
                () -> preview("internal.basket.add-item", "{\"productId\":-2}"));
    }

    @Test
    void factorBuilderPreservesSeparateFactorContractAndSnakeCaseItems() {
        CheckoutRequestPreview create = preview("internal.factor.create", "{\"userId\":123,\"vendorId\":3001}");
        assertEquals(123, body(create).get("userId").asLong());
        assertEquals(3001, body(create).get("vendorId").asLong());
        assertTrue(create.payloadUncertainty().contains("Invoice"));

        CheckoutRequestPreview items = preview("internal.factor.add-items",
                "{\"factorId\":9001,\"type\":\"default\",\"items\":[{\"quantity\":1,\"product_id\":10001,\"variation_id\":20001}]}");
        JsonNode b = body(items);
        assertEquals(9001, b.get("factorId").asLong());
        assertEquals("default", b.get("type").asText());
        assertEquals(10001, b.get("items").get(0).get("product_id").asLong());
        assertEquals(20001, b.get("items").get(0).get("variation_id").asLong());
        assertFalse(b.get("items").get(0).has("productId"));
        assertThrows(CheckoutValidationException.class,
                () -> preview("internal.factor.add-items", "{\"factorId\":9001,\"items\":[]}"));
    }

    @Test
    void walletPayloadBranchesFollowSourceObservedRules() {
        // Full wallet
        CheckoutRequestPreview full = preview("internal.invoice.payment",
                "{\"invoiceId\":7002,\"payableAmount\":250000,\"amount\":250000,\"paymentType\":\"wallet\",\"userId\":123,\"surface\":\"web\"}");
        JsonNode fullBody = body(full);
        assertFalse(fullBody.has("invoiceId"), "invoice wrapper strips top-level invoiceId");
        assertEquals(250000, fullBody.path("payDrivers").path("wallet").path("amount").asLong());
        assertFalse(fullBody.path("payDrivers").has("onlinePayment"));
        assertEquals("https://basalam.com/cart/payment/result?userId=123", fullBody.path("callback").asText());
        assertEquals("POST", full.method());
        assertFalse(full.payloadSemanticsVerified());
        assertTrue(full.wrapperBehavior().contains("invoiceId"));

        // Partial wallet + online + service fee
        CheckoutRequestPreview partial = preview("internal.invoice.payment",
                "{\"invoiceId\":7002,\"payableAmount\":250000,\"amount\":100000,\"paymentType\":\"wallet\",\"serviceFee\":{\"applied\":true,\"amount\":5000},\"userId\":123}");
        JsonNode partialBody = body(partial);
        assertEquals(150000, partialBody.path("payDrivers").path("onlinePayment").path("amount").asLong());
        assertEquals(100000, partialBody.path("payDrivers").path("wallet").path("amount").asLong());
        assertTrue(partialBody.path("service_fee").path("applied").asBoolean());
        assertEquals(5000, partialBody.path("service_fee").path("amount").asLong());
        assertFalse(partialBody.has("invoiceId"));

        // Vendor balance + online remainder
        CheckoutRequestPreview vendor = preview("internal.invoice.payment",
                "{\"invoiceId\":7002,\"payableAmount\":250000,\"amount\":100000,\"paymentType\":\"vendor_balance\"}");
        JsonNode vendorBody = body(vendor);
        assertEquals(100000, vendorBody.path("payDrivers").path("vendor_balance").path("amount").asLong());
        assertEquals(150000, vendorBody.path("payDrivers").path("onlinePayment").path("amount").asLong());
        assertFalse(vendorBody.has("invoiceId"));

        // Gold / Barghman paired with online remainder and wallet amount
        CheckoutRequestPreview gold = preview("internal.invoice.payment",
                "{\"invoiceId\":7002,\"payableAmount\":250000,\"amount\":120000,\"paymentType\":\"gold\"}");
        assertEquals(130000, body(gold).path("payDrivers").path("onlinePayment").path("amount").asLong());
        assertEquals(120000, body(gold).path("payDrivers").path("wallet").path("amount").asLong());
        CheckoutRequestPreview barghman = preview("internal.invoice.payment",
                "{\"invoiceId\":7002,\"payableAmount\":250000,\"amount\":250000,\"paymentType\":\"barghmanInstallment\"}");
        assertEquals(250000, body(barghman).path("payDrivers").path("wallet").path("amount").asLong());
        assertFalse(body(barghman).path("payDrivers").has("onlinePayment"));

        // payLines uses full payable and providerCode
        CheckoutRequestPreview payLines = preview("internal.invoice.payment",
                "{\"invoiceId\":7002,\"payableAmount\":250000,\"amount\":120000,\"paymentType\":\"payLines\",\"providerCode\":\"SP1\"}");
        assertEquals(250000, body(payLines).path("payDrivers").path("payLines").path("amount").asLong());
        assertEquals("SP1", body(payLines).path("payDrivers").path("payLines").path("optionCode").asText());
        assertEquals("SP1", body(payLines).path("optionCode").asText());
        assertThrows(CheckoutValidationException.class,
                () -> preview("internal.invoice.payment",
                        "{\"invoiceId\":7002,\"payableAmount\":250000,\"paymentType\":\"payLines\"}"));

        // other method
        CheckoutRequestPreview other = preview("internal.invoice.payment",
                "{\"invoiceId\":7002,\"payableAmount\":250000,\"paymentType\":\"other\",\"otherMethodId\":99,\"otherMethodName\":\"Mock other\"}");
        assertEquals(250000, body(other).path("payDrivers").path("onlinePayment").path("amount").asLong());
        assertEquals("99", body(other).path("payDrivers").path("onlinePayment").path("optionCode").asText());
        assertEquals("Mock other", body(other).path("optionCode").asText());

        // named gateway
        CheckoutRequestPreview azki = preview("internal.invoice.payment",
                "{\"invoiceId\":7002,\"payableAmount\":250000,\"paymentType\":\"azki\"}");
        assertEquals(250000, body(azki).path("payDrivers").path("azki").path("amount").asLong());
        assertEquals("azki", body(azki).path("optionCode").asText());

        // cash
        CheckoutRequestPreview cash = preview("internal.invoice.payment",
                "{\"invoiceId\":7002,\"payableAmount\":250000,\"paymentType\":\"cash\"}");
        assertEquals(250000, body(cash).path("payDrivers").path("onlinePayment").path("amount").asLong());

        // validation: amount > payable, unsupported cardTransfer, unknown field
        assertThrows(CheckoutValidationException.class, () -> preview("internal.invoice.payment",
                "{\"invoiceId\":7002,\"payableAmount\":250000,\"amount\":300000,\"paymentType\":\"wallet\"}"));
        assertThrows(CheckoutValidationException.class, () -> preview("internal.invoice.payment",
                "{\"invoiceId\":7002,\"payableAmount\":250000,\"paymentType\":\"cardTransfer\"}"));
        assertThrows(CheckoutValidationException.class, () -> preview("internal.invoice.payment",
                "{\"invoiceId\":7002,\"payableAmount\":250000,\"paymentType\":\"wallet\",\"url\":\"https://evil.example\"}"));
    }

    @Test
    void factorPaymentEnvelopeDiffersFromInvoicePayment() {
        CheckoutRequestPreview p = preview("internal.factor.payment",
                "{\"factorId\":9001,\"factorOrderId\":9002,\"payableAmount\":250000,\"amount\":250000,\"paymentType\":\"wallet\",\"userId\":123,\"vendorOwnerHashId\":\"mock-vendor-owner-hash\"}");
        JsonNode b = body(p);
        assertEquals(9002, b.get("invoiceId").asLong(), "factor payment keeps invoiceId from factor.order.id");
        assertEquals(250000, b.path("payDrivers").path("wallet").path("amount").asLong());
        assertEquals("https://basalam.com/account/chats/factor/payment/result?userId=123&identifier=mock-vendor-owner-hash",
                b.path("callback").asText());
        assertTrue(p.wrapperBehavior().contains("بدون حذف invoiceId"));
        assertEquals("/web/v1/order/factors/9001/payment", p.resolvedPath());
    }

    @Test
    void officialPaymentUsesDocumentedEnvelopeAndRejectsUnsafeCallback() {
        CheckoutRequestPreview p = preview("official.invoice.payment",
                "{\"invoiceId\":7002,\"payDrivers\":{\"mock_driver\":{\"amount\":250000,\"option_code\":\"mock\"}},\"callback\":\"https://mock.invalid/payment/callback\",\"optionCode\":\"mock\"}");
        JsonNode b = body(p);
        assertTrue(b.has("pay_drivers"));
        assertFalse(b.has("payDrivers"));
        assertEquals(250000, b.path("pay_drivers").path("mock_driver").path("amount").asLong());
        assertEquals("mock", b.path("pay_drivers").path("mock_driver").path("option_code").asText());
        assertEquals("mock", b.path("option_code").asText());
        assertEquals("https://mock.invalid/payment/callback", b.path("callback").asText());
        assertTrue(p.payloadUncertainty().contains("wallet"));
        assertThrows(CheckoutValidationException.class, () -> preview("official.invoice.payment",
                "{\"invoiceId\":1,\"payDrivers\":{\"mock_driver\":{\"amount\":10}},\"callback\":\"http://evil.example/cb\"}"));
        assertThrows(CheckoutValidationException.class, () -> preview("official.invoice.payment",
                "{\"invoiceId\":1,\"payDrivers\":{},\"callback\":\"https://mock.invalid/cb\"}"));
        assertThrows(CheckoutValidationException.class, () -> preview("official.invoice.payment",
                "{\"invoiceId\":1,\"payDrivers\":{\"Wallet\":{\"amount\":10}},\"callback\":\"https://mock.invalid/cb\"}"));
    }

    @Test
    void officialWalletBalanceAndSpendCreditValidateDocumentedSchemas() {
        CheckoutRequestPreview balance = preview("official.wallet.balance",
                "{\"userId\":123,\"filters\":[{\"cash\":true,\"settleable\":true,\"vendor\":false,\"customer\":true,\"gold\":false,\"salam_tamin\":false}]}");
        assertEquals(123, body(balance).path("filters").size() == 1 ? 123 : 0);
        assertTrue(body(balance).path("filters").isArray());
        assertFalse(balance.liveReadOnlyAllowed());
        assertTrue(balance.payloadUncertainty().contains("POST"));
        assertThrows(CheckoutValidationException.class, () -> preview("official.wallet.balance",
                "{\"userId\":123,\"filters\":[{\"unknown\":true}]}"));

        CheckoutRequestPreview spend = preview("official.wallet.spend-credit",
                "{\"userId\":123,\"reference_id\":456,\"amount\":10000,\"description\":\"Mock only\",\"reason_id\":1,\"types\":[1,2],\"settleable\":true,\"references\":{\"order_id\":456,\"payment_method\":1},\"first_spent_from_cash\":false}");
        JsonNode sb = body(spend);
        assertEquals(456, sb.get("reference_id").asLong());
        assertEquals(10000, sb.get("amount").asLong());
        assertEquals(456, sb.path("references").path("order_id").asLong());
        assertFalse(spend.liveReadOnlyAllowed());
        assertTrue(spend.payloadUncertainty().contains("جایگزین پرداخت Invoice نیست"));
        assertThrows(CheckoutValidationException.class, () -> preview("official.wallet.spend-credit",
                "{\"userId\":123,\"reference_id\":0,\"amount\":10,\"description\":\"x\"}"));
        assertThrows(CheckoutValidationException.class, () -> preview("official.wallet.spend-credit",
                "{\"userId\":123,\"reference_id\":1,\"amount\":0,\"description\":\"x\"}"));
    }
}
