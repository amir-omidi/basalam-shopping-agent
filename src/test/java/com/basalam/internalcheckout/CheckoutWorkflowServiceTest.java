package com.basalam.internalcheckout;

import com.basalam.internalcheckout.config.CheckoutCredentials;
import com.basalam.internalcheckout.domain.CheckoutValidationException;
import com.basalam.internalcheckout.gateway.InternalBasalamCheckoutGateway;
import com.basalam.internalcheckout.gateway.MockCheckoutGateway;
import com.basalam.internalcheckout.gateway.OfficialBasalamCheckoutGateway;
import com.basalam.internalcheckout.service.CheckoutService;
import com.basalam.internalcheckout.workflow.CheckoutWorkflowService;
import com.basalam.internalcheckout.workflow.CheckoutWorkflowSessionNotFoundException;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckoutWorkflowServiceTest {
    private static CheckoutWorkflowService newService() {
        CheckoutService checkoutService = new CheckoutService(
                new MockCheckoutGateway(),
                new InternalBasalamCheckoutGateway(new CheckoutCredentials("", "")),
                new OfficialBasalamCheckoutGateway(""));
        return new CheckoutWorkflowService(checkoutService);
    }

    private static JsonNode product(long id, String name, long price) {
        return Json.parse("""
                {
                  "id": "%d",
                  "name": "%s",
                  "price": %d,
                  "priceLabel": "%s",
                  "sellerName": "فروشنده نمونه",
                  "productUrl": "https://basalam.com/product/%d/test"
                }
                """.formatted(id, name, price, "قیمت نمونه", id));
    }

    private static Map<String, Object> start(CheckoutWorkflowService service, JsonNode product) {
        return service.start(Json.parse(Json.write(Map.of("product", product))));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> stage(Map<String, Object> view, int index) {
        return ((List<Map<String, Object>>) view.get("stages")).get(index);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> operations(Map<String, Object> stage) {
        return (List<Map<String, Object>>) stage.get("operations");
    }

    private static Map<String, Object> finish(CheckoutWorkflowService service, String sessionId) {
        Map<String, Object> view = service.get(sessionId);
        for (int i = 0; i < 10 && !Boolean.TRUE.equals(view.get("completed")); i++) {
            view = service.advance(sessionId);
        }
        return view;
    }

    @Test
    void startValidatesProductInputStrictly() {
        CheckoutWorkflowService service = newService();
        assertThrows(CheckoutValidationException.class, () -> service.start(Json.parse("{}")));
        assertThrows(CheckoutValidationException.class,
                () -> service.start(Json.parse("{\"product\":\"wrong\"}")));
        assertThrows(CheckoutValidationException.class,
                () -> service.start(Json.parse("{\"product\":{\"name\":\"x\"},\"extra\":true}")));
        assertThrows(CheckoutValidationException.class,
                () -> service.start(Json.parse("{\"product\":{\"id\":\"abc\",\"name\":\"x\"}}")));
        assertThrows(CheckoutValidationException.class,
                () -> service.start(Json.parse("{\"product\":{\"id\":101,\"name\":\"x\",\"quantity\":0}}")));
        assertThrows(CheckoutValidationException.class,
                () -> service.start(Json.parse("{\"product\":{\"id\":101,\"name\":\"x\",\"variationId\":-1}}")));
        assertThrows(CheckoutValidationException.class,
                () -> service.start(Json.parse("""
                        {"product":{"id":101,"name":"x","productUrl":"https://basalam.com/product/202/a"}}
                        """)));
        assertThrows(CheckoutValidationException.class,
                () -> service.start(Json.parse("""
                        {"product":{"id":101,"name":"x","unknownField":"value"}}
                        """)));
    }

    @Test
    void workflowRunsAllStagesWithBackendGeneratedRequestsAndHonestMockResults() {
        CheckoutWorkflowService service = newService();
        Map<String, Object> initial = start(service, product(101, "محصول آزمایشی", 250_000));

        assertEquals("روند بررسی خرید", initial.get("title"));
        assertEquals("در حال بررسی مسیر ثبت سفارش و آماده‌سازی درخواست‌های خرید...", initial.get("subtitle"));
        assertEquals("in_progress", initial.get("status"));
        assertEquals(false, initial.get("completed"));
        assertEquals(7, ((Number) initial.get("totalStages")).intValue());
        assertEquals(1, ((Number) initial.get("completedStages")).intValue());
        assertNull(initial.get("summary"));
        assertEquals("basket_request", initial.get("nextStageId"));

        String sessionId = (String) initial.get("sessionId");
        Map<String, Object> productView = castMap(initial.get("product"));
        assertEquals("محصول آزمایشی", productView.get("name"));
        assertEquals(101L, ((Number) productView.get("productId")).longValue());
        assertEquals(250_000L, ((Number) productView.get("effectivePrice")).longValue());
        assertEquals(1L, ((Number) productView.get("quantity")).longValue());
        assertNull(productView.get("variationId"));

        Map<String, Object> stage1 = stage(initial, 0);
        assertEquals("product_analysis", stage1.get("id"));
        assertEquals("completed", stage1.get("status"));
        assertEquals(List.of("id", "order", "title", "subtitle", "status", "eventMessage", "explanation",
                        "operations", "limitations", "unresolvedNotice", "technicalDetails"),
                new ArrayList<>(stage1.keySet()));

        Map<String, Object> completed = finish(service, sessionId);
        assertEquals("completed", completed.get("status"));
        assertEquals(true, completed.get("completed"));
        assertEquals(7, ((Number) completed.get("completedStages")).intValue());
        assertNull(completed.get("nextStageId"));
        assertNotNull(completed.get("summary"));

        // Stage 2: basket request built by the existing backend builder and mock-tested only.
        Map<String, Object> basketOp = operations(stage(completed, 1)).get(0);
        assertEquals("internal.basket.add-item", basketOp.get("operationId"));
        assertEquals("POST", basketOp.get("method"));
        assertEquals("/web/v1/order/basket/item", basketOp.get("path"));
        assertEquals("mock", basketOp.get("executionMode"));
        assertEquals("MOCK_RESULT", basketOp.get("executionStatus"));
        assertEquals(false, basketOp.get("realBasalamExecution"));
        JsonNode basketPreview = Json.parse(Json.write(basketOp.get("preview")));
        assertEquals(101, basketPreview.path("body").path("productId").asInt());
        assertEquals(1, basketPreview.path("body").path("quantity").asInt());
        assertTrue(basketPreview.path("body").has("variationId"));
        assertTrue(basketPreview.path("body").get("variationId").isNull());
        JsonNode basketResult = Json.parse(Json.write(basketOp.get("result")));
        assertEquals("MOCK_RESULT", basketResult.path("status").asText());
        assertEquals(true, basketResult.path("executed").asBoolean());
        assertEquals(true, basketResult.path("synthetic").asBoolean());
        assertTrue(String.valueOf(basketOp.get("executionNote")).contains("Mock"));
        assertTrue(String.valueOf(basketOp.get("executionNote")).contains("سبد واقعی باسلام تغییر نکرد"));

        // Stage 3: shipping/address discovery and constructible previews.
        List<Map<String, Object>> shippingOps = operations(stage(completed, 2));
        assertEquals(List.of(
                        "internal.shipping.rates.read",
                        "internal.shipping.rates.select",
                        "internal.address.select",
                        "internal.delivery.select"),
                shippingOps.stream().map(op -> op.get("operationId")).toList());
        assertEquals("MOCK_RESULT", shippingOps.get(0).get("executionStatus"));
        assertEquals("PREVIEW_ONLY", shippingOps.get(1).get("executionStatus"));
        assertEquals("preview_only", shippingOps.get(1).get("executionMode"));
        for (Map<String, Object> op : shippingOps) {
            assertEquals(false, op.get("realBasalamExecution"));
            assertFalse("live".equals(op.get("executionMode")));
        }
        assertEquals(false, shippingOps.get(1).get("liveExecutionAllowed"));
        assertEquals(false, shippingOps.get(2).get("liveExecutionAllowed"));
        assertEquals(false, shippingOps.get(3).get("liveExecutionAllowed"));

        // Stage 4: Factor semantics.
        Map<String, Object> factorStage = stage(completed, 3);
        List<Map<String, Object>> factorOps = operations(factorStage);
        assertEquals(List.of("internal.factor.create", "internal.factor.add-items"),
                factorOps.stream().map(op -> op.get("operationId")).toList());
        assertEquals("/web/v1/order/factors", factorOps.get(0).get("path"));
        assertEquals("/web/v1/order/factors/items", factorOps.get(1).get("path"));
        JsonNode factorItemsPreview = Json.parse(Json.write(factorOps.get(1).get("preview")));
        assertEquals(101, factorItemsPreview.path("body").path("items").get(0).path("product_id").asInt());
        assertEquals(1, factorItemsPreview.path("body").path("items").get(0).path("quantity").asInt());
        assertTrue(String.valueOf(factorStage.get("unresolvedNotice")).contains("Factor"));
        assertTrue(String.valueOf(factorStage.get("unresolvedNotice")).contains("Invoice قابل پرداخت"));
        assertTrue(String.valueOf(factorStage.get("explanation")).contains("به‌طور خودکار به Invoice قابل پرداخت تبدیل نمی‌شود"));

        // Stage 5: Payable invoice paths and explicit unresolved transition notice.
        Map<String, Object> invoiceStage = stage(completed, 4);
        List<Map<String, Object>> invoiceOps = operations(invoiceStage);
        assertEquals(List.of("internal.invoice.payable", "internal.invoice.unpaid",
                        "internal.invoice.get", "internal.invoice.payment-drivers"),
                invoiceOps.stream().map(op -> op.get("operationId")).toList());
        assertEquals("/web/v1/order/invoice/payable", invoiceOps.get(0).get("path"));
        assertEquals("/web/v1/order/invoice/unpaid", invoiceOps.get(1).get("path"));
        assertEquals("/web/v1/order/invoice/7002", invoiceOps.get(2).get("path"));
        assertEquals("/web/v1/order/invoice/7002/payment-drivers", invoiceOps.get(3).get("path"));
        assertEquals("MOCK_RESULT", invoiceOps.get(0).get("executionStatus"));
        assertEquals("PREVIEW_ONLY", invoiceOps.get(1).get("executionStatus"));
        assertEquals(
                "مسیرهای Factor و Invoice شناسایی شده‌اند، اما تبدیل قطعی Factor یا سبد خرید به فاکتور قابل پرداخت هنوز تأیید نشده است.",
                invoiceStage.get("unresolvedNotice"));

        // Stage 6: wallet + mixed payment payloads, mock only, never a completed payment.
        Map<String, Object> paymentStage = stage(completed, 5);
        List<Map<String, Object>> paymentOps = operations(paymentStage);
        assertEquals(2, paymentOps.size());
        Map<String, Object> walletOp = paymentOps.get(0);
        Map<String, Object> mixedOp = paymentOps.get(1);
        assertEquals("internal.invoice.payment", walletOp.get("operationId"));
        assertEquals("POST", walletOp.get("method"));
        assertEquals("/web/v1/order/invoice/7002/payment", walletOp.get("path"));
        assertEquals("mock", walletOp.get("executionMode"));
        assertEquals("MOCK_RESULT", walletOp.get("executionStatus"));
        assertEquals(false, walletOp.get("realBasalamExecution"));
        assertEquals(true, walletOp.get("financialOperation"));
        assertEquals("NOT_VERIFIED", walletOp.get("realPayment"));
        assertTrue(String.valueOf(walletOp.get("executionNote"))
                .contains("ساختار درخواست پرداخت با کیف پول از کدهای سمت کاربر باسلام استخراج و بازسازی شده است."));
        assertTrue(String.valueOf(walletOp.get("executionNote")).contains("پرداخت واقعی انجام نشد"));

        JsonNode walletPreview = Json.parse(Json.write(walletOp.get("preview")));
        assertEquals(250000, walletPreview.path("body").path("payDrivers").path("wallet").path("amount").asInt());
        assertFalse(walletPreview.path("body").has("invoiceId"));
        assertEquals("mock", Json.parse(Json.write(walletOp.get("result"))).path("mode").asText());
        assertEquals(true, Json.parse(Json.write(walletOp.get("result"))).path("synthetic").asBoolean());
        assertEquals(true, Json.parse(Json.write(walletOp.get("result"))).path("executed").asBoolean());

        assertEquals("preview_only", mixedOp.get("executionMode"));
        assertEquals("PREVIEW_ONLY", mixedOp.get("executionStatus"));
        assertEquals(false, mixedOp.get("realBasalamExecution"));
        JsonNode mixedPreview = Json.parse(Json.write(mixedOp.get("preview")));
        assertEquals(125000, mixedPreview.path("body").path("payDrivers").path("wallet").path("amount").asInt());
        assertEquals(125000, mixedPreview.path("body").path("payDrivers").path("onlinePayment").path("amount").asInt());
        assertTrue(String.valueOf(mixedOp.get("executionNote")).contains("هیچ پرداختی را اجرا نکرده است"));
        assertEquals("NOT_VERIFIED", mixedOp.get("realPayment"));
        assertTrue(String.valueOf(paymentStage.get("explanation")).contains("LIVE_EXECUTION_DISABLED"));
        assertEquals(false, castMap(paymentStage.get("technicalDetails")).get("realPaymentVerified"));

        // Stage 7: official order verification endpoints, explicitly unverified because no real order exists.
        Map<String, Object> verificationStage = stage(completed, 6);
        assertEquals("unverified", verificationStage.get("status"));
        List<Map<String, Object>> verificationOps = operations(verificationStage);
        assertEquals(List.of("official.customer-orders.list", "official.customer-orders.get"),
                verificationOps.stream().map(op -> op.get("operationId")).toList());
        assertEquals("/v1/customer-orders", verificationOps.get(0).get("path"));
        assertEquals("/v1/customer-orders/8001", verificationOps.get(1).get("path"));
        assertTrue(String.valueOf(verificationStage.get("eventMessage")).contains("سفارش واقعی برای تأیید وجود ندارد"));
        assertTrue(String.valueOf(verificationStage.get("explanation")).contains("سفارش واقعی ایجاد یا تأیید نشد"));

        // Final summary is backend-computed and honest.
        Map<String, Object> summary = castMap(completed.get("summary"));
        assertEquals("بررسی مسیر خرید به پایان رسید", summary.get("title"));
        assertEquals(
                "زیرساخت ساخت درخواست‌ها و بررسی مسیر خرید پیاده‌سازی شده است؛ اما تکمیل خرید واقعی همچنان به تأیید چند مرحله از APIهای داخلی باسلام نیاز دارد.",
                summary.get("finalMessage"));
        assertEquals(false, summary.get("realPurchaseCompleted"));
        assertEquals(false, summary.get("realPaymentConfirmed"));
        Map<String, Object> counts = castMap(summary.get("counts"));
        assertEquals(7, ((Number) counts.get("stagesTotal")).intValue());
        assertEquals(6, ((Number) counts.get("stagesCompleted")).intValue());
        assertEquals(1, ((Number) counts.get("stagesUnverified")).intValue());
        assertEquals(0, ((Number) counts.get("realBasalamRequests")).intValue());
        assertEquals(0, ((Number) counts.get("realBasketMutations")).intValue());
        assertEquals(0, ((Number) counts.get("realPayments")).intValue());
        assertEquals(0, ((Number) counts.get("liveExecutions")).intValue());
        assertTrue(((Number) counts.get("mockExecutions")).intValue() >= 3);
        assertTrue(((Number) counts.get("previewOnlyOperations")).intValue() > 0);
        assertTrue(((List<?>) summary.get("achievements")).stream()
                .map(String::valueOf).anyMatch(s -> s.contains("کیف پول")));
        assertTrue(((List<?>) summary.get("limitations")).stream()
                .map(String::valueOf).anyMatch(s -> s.contains("Factor")));
        assertFalse(String.valueOf(summary.get("finalMessage")).contains("بک‌اند داخلی خرید در دسترس نیست"));
    }

    @Test
    void advanceAfterCompletionIsIdempotentAndUnknownSessionIsRejected() {
        CheckoutWorkflowService service = newService();
        Map<String, Object> initial = start(service, product(303, "محصول دوم", 90_000));
        String sessionId = (String) initial.get("sessionId");
        Map<String, Object> completed = finish(service, sessionId);
        Map<String, Object> again = service.advance(sessionId);
        assertEquals(completed, again);
        assertThrows(CheckoutWorkflowSessionNotFoundException.class, () -> service.get("wf_missing"));
        assertThrows(CheckoutWorkflowSessionNotFoundException.class, () -> service.advance("wf_missing"));
        assertThrows(CheckoutWorkflowSessionNotFoundException.class, () -> service.get("../bad"));
    }

    @Test
    void aSecondProductStartsAFreshWorkflowWithNoStaleData() {
        CheckoutWorkflowService service = newService();
        Map<String, Object> first = start(service, product(111, "محصول اول", 120_000));
        Map<String, Object> firstDone = finish(service, (String) first.get("sessionId"));

        JsonNode secondProduct = Json.parse("""
                {
                  "id": "product-222",
                  "name": "محصول دوم",
                  "priceLabel": "۸۵٬۰۰۰ تومان",
                  "variationId": 2222,
                  "quantity": 3
                }
                """);
        Map<String, Object> second = start(service, secondProduct);
        assertFalse(first.get("sessionId").equals(second.get("sessionId")));
        assertEquals(1, ((Number) second.get("completedStages")).intValue());
        assertEquals("basket_request", second.get("nextStageId"));
        assertNull(second.get("summary"));

        Map<String, Object> secondProductView = castMap(second.get("product"));
        assertEquals("محصول دوم", secondProductView.get("name"));
        assertEquals(222L, ((Number) secondProductView.get("productId")).longValue());
        assertEquals(3L, ((Number) secondProductView.get("quantity")).longValue());
        assertEquals(2222L, ((Number) secondProductView.get("variationId")).longValue());
        assertEquals(85_000L, ((Number) secondProductView.get("effectivePrice")).longValue());
        assertEquals("priceLabel", secondProductView.get("priceSource"));

        Map<String, Object> secondBasket = finish(service, (String) second.get("sessionId"));
        Map<String, Object> basketOp = operations(stage(secondBasket, 1)).get(0);
        JsonNode basketPreview = Json.parse(Json.write(basketOp.get("preview")));
        assertEquals(222, basketPreview.path("body").path("productId").asInt());
        assertEquals(3, basketPreview.path("body").path("quantity").asInt());
        assertEquals(2222, basketPreview.path("body").path("variationId").asInt());
        JsonNode factorItems = Json.parse(Json.write(
                operations(stage(secondBasket, 3)).get(1).get("preview")));
        assertEquals(222, factorItems.path("body").path("items").get(0).path("product_id").asInt());
        assertEquals(2222, factorItems.path("body").path("items").get(0).path("variation_id").asInt());
        assertEquals(3, factorItems.path("body").path("items").get(0).path("quantity").asInt());
        JsonNode wallet = Json.parse(Json.write(
                operations(stage(secondBasket, 5)).get(0).get("preview")));
        assertEquals(85_000, wallet.path("body").path("payDrivers").path("wallet").path("amount").asInt());

        // First session remains isolated at its own old product.
        Map<String, Object> firstAgain = service.get((String) first.get("sessionId"));
        assertEquals("محصول اول", castMap(firstAgain.get("product")).get("name"));
        assertEquals("completed", firstAgain.get("status"));
        assertEquals("completed", firstDone.get("status"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        return (Map<String, Object>) value;
    }
}
