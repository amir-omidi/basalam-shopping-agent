package com.basalam.internalcheckout.builder;

import com.basalam.internalcheckout.config.CheckoutEndpointRegistry;
import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.internalcheckout.domain.CheckoutUnsupportedException;
import com.basalam.internalcheckout.domain.CheckoutValidationException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.basalam.util.Json;

import java.util.List;
import java.util.Set;

/**
 * Dispatches only registry allowlisted builder-supported operation IDs. There is no arbitrary
 * URL, method or path input anywhere in the builder surface.
 */
public final class CheckoutRequestBuilderRegistry {
    private final BasketRequestBuilder basket = new BasketRequestBuilder();
    private final ShippingAddressRequestBuilder shippingAddress = new ShippingAddressRequestBuilder();
    private final FactorRequestBuilder factor = new FactorRequestBuilder();
    private final InvoiceRequestBuilder invoice = new InvoiceRequestBuilder();
    private final PaymentRequestBuilder payment = new PaymentRequestBuilder();

    private static final Set<String> BASKET_OPS = Set.of(
            "internal.basket.read", "internal.basket.summary", "internal.basket.items",
            "internal.basket.add-item", "internal.basket.add-batch", "internal.basket.delete-item",
            "internal.basket.inactive-list", "internal.basket.inactive-restore", "official.basket.read");
    private static final Set<String> SHIPPING_OPS = Set.of(
            "internal.shipping.rates.read", "internal.shipping.rates.select", "internal.address.read",
            "internal.address.delete", "internal.address.select", "internal.delivery.select");
    private static final Set<String> FACTOR_OPS = Set.of(
            "internal.factor.create", "internal.factor.add-items", "internal.factor.get", "internal.factor.delete");
    private static final Set<String> INVOICE_OPS = Set.of(
            "internal.invoice.payable", "internal.invoice.unpaid", "internal.invoice.get", "internal.invoice.delete",
            "official.invoice.payable", "official.invoice.unpaid",
            "official.customer-orders.list", "official.customer-orders.get", "official.pay-methods");
    private static final Set<String> PAYMENT_OPS = Set.of(
            "internal.invoice.payment", "internal.factor.payment", "internal.invoice.payment-drivers",
            "official.invoice.payment", "official.wallet.balance", "official.wallet.spend-credit");

    public CheckoutRequestPreview preview(String operationId, JsonNode input) {
        CheckoutEndpoint endpoint = CheckoutEndpointRegistry.require(operationId);
        if (!endpoint.builderSupported()) {
            throw new CheckoutUnsupportedException(operationId,
                    "این عملیات در منبع مشاهده شده اما قرارداد ورودی آن بازسازی نشده است؛ اجرا و ساخت درخواست پشتیبانی نمی‌شود.");
        }
        JsonNode safeInput = normalizeInput(input);
        if (BASKET_OPS.contains(operationId)) return basket.build(endpoint, safeInput);
        if (SHIPPING_OPS.contains(operationId)) return shippingAddress.build(endpoint, safeInput);
        if (FACTOR_OPS.contains(operationId)) return factor.build(endpoint, safeInput);
        if (INVOICE_OPS.contains(operationId)) return invoice.build(endpoint, safeInput);
        if (PAYMENT_OPS.contains(operationId)) return payment.build(endpoint, safeInput);
        throw new CheckoutUnsupportedException(operationId, "برای این عملیات builder پیاده‌سازی نشده است.");
    }

    private JsonNode normalizeInput(JsonNode input) {
        if (input == null || input.isNull()) {
            return Json.MAPPER.createObjectNode();
        }
        if (!input.isObject()) {
            throw new CheckoutValidationException("ورودی درخواست معتبر نیست.",
                    List.of("فیلد «input» باید JSON object باشد."));
        }
        ObjectNode copy = ((ObjectNode) input).deepCopy();
        return copy;
    }
}
