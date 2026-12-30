package com.basalam.internalcheckout.service;

import com.basalam.internalcheckout.builder.PaymentPayloadBuilder;
import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parses responses conservatively. Unknown root fields are preserved/reported as unknown rather
 * than silently mapped to invented domain fields.
 */
public final class CheckoutResponseParser {
    public record ParsedResponse(
            Map<String, Object> parsed,
            List<String> unknownFields,
            boolean unknownStructure,
            String message) {}

    private static final Set<String> BASKET_FIELDS = Set.of(
            "id", "itemCount", "showRecipientMobile", "deliveryMethod", "payableAmount", "totalPrice",
            "credit", "optionCode", "serviceFee", "costs", "items", "payDrivers", "address", "errors",
            "vendors", "errorsCount", "coupon", "origins", "item_count", "show_recipient_mobile",
            "delivery_method", "error_count", "option_code", "_fixtureNote");
    private static final Set<String> FACTOR_FIELDS = Set.of(
            "id", "userId", "vendorId", "status", "costs", "items", "order", "_fixtureNote");
    private static final Set<String> INVOICE_FIELDS = Set.of(
            "id", "status", "payableAmount", "totalPrice", "credit", "optionCode", "serviceFee",
            "deliveryMethod", "costs", "items", "address", "payDrivers", "vendors", "_fixtureNote");
    private static final Set<String> PAYMENT_RESULT_FIELDS = Set.of("url", "payment_id", "_fixtureNote");
    private static final Set<String> ORDER_LIST_FIELDS = Set.of("data", "next_cursor", "previous_cursor", "pagination");
    private static final Set<String> ORDER_DETAIL_FIELDS = Set.of(
            "id", "hash_id", "amount", "paid_at", "created_at", "customer", "parcels", "status");
    private static final Set<String> SPEND_FIELDS = Set.of(
            "id", "created_at", "updated_at", "deleted_at", "amount", "description", "user_id",
            "client_id", "reference_id", "reason", "rollback_reason", "items", "references");

    public ParsedResponse parse(CheckoutEndpoint endpoint, JsonNode raw) {
        if (raw == null || raw.isNull()) {
            return new ParsedResponse(
                    Map.of("structureStatus", "UNKNOWN_RESPONSE_STRUCTURE"),
                    List.of(), true,
                    "پاسخ سرور خالی یا ناموجود بود؛ ساختار پاسخ ناشناخته است.");
        }
        String op = endpoint.id();
        if ("official.wallet.balance".equals(op)) {
            if (raw.isArray()) {
                List<Object> items = new ArrayList<>();
                boolean allNumbers = true;
                for (JsonNode node : raw) {
                    if (!node.isNumber()) allNumbers = false;
                    items.add(Json.MAPPER.convertValue(node, Object.class));
                }
                Map<String, Object> parsed = new LinkedHashMap<>();
                parsed.put("structureStatus", allNumbers ? "RECOGNIZED_RESPONSE_SHAPE" : "UNKNOWN_RESPONSE_STRUCTURE");
                parsed.put("rootType", "array");
                parsed.put("items", items);
                parsed.put("unitsAndOrder", "UNVERIFIED");
                if (allNumbers) return new ParsedResponse(parsed, List.of(), false,
                        "آرایهٔ اعداد دریافت شد؛ واحد و ترتیب عناصر UNVERIFIED است.");
                return new ParsedResponse(parsed, List.of("items"), true,
                        "آرایه دریافت شد اما عناصر عدد صحیح نیستند؛ ساختار پاسخ ناشناخته است.");
            }
            return unknownRoot(List.of(), "پاسخ موجودی کیف پول آرایهٔ عددی مورد انتظار نبود.");
        }
        if (!raw.isObject()) {
            return unknownRoot(List.of(), "ریشهٔ پاسخ JSON object نیست؛ ساختار پاسخ ناشناخته است.");
        }
        Set<String> expected = expectedFields(op);
        List<String> observed = new ArrayList<>();
        raw.fieldNames().forEachRemaining(observed::add);
        List<String> unknown = new ArrayList<>();
        boolean recognized = false;
        for (String name : observed) {
            if (expected.contains(name)) recognized = true;
            else unknown.add(name);
        }
        if (!recognized) {
            Map<String, Object> parsed = new LinkedHashMap<>();
            parsed.put("structureStatus", "UNKNOWN_RESPONSE_STRUCTURE");
            parsed.put("observedRootFields", observed);
            return new ParsedResponse(parsed, unknown, true,
                    "هیچ فیلد ریشهٔ شناخته‌شده‌ای در پاسخ یافت نشد؛ ساختار پاسخ ناشناخته است.");
        }
        Map<String, Object> parsed = new LinkedHashMap<>();
        parsed.put("structureStatus", "RECOGNIZED_RESPONSE_SHAPE");
        @SuppressWarnings("unchecked")
        Map<String, Object> converted = Json.MAPPER.convertValue(raw, LinkedHashMap.class);
        parsed.putAll(converted);
        if ("internal.invoice.payment-drivers".equals(op)) {
            parsed.put("normalizedDrivers", PaymentPayloadBuilder.normalizePaymentDrivers(raw, false));
            parsed.put("normalizerNote", "نرمال‌سازی بر اساس جدول منبع‌محور driverها؛ واجد شرایط بودن زنده UNVERIFIED است.");
        }
        String message = unknown.isEmpty()
                ? "ساختار پاسخ با فیلدهای شناخته‌شدهٔ این قرارداد سازگار است."
                : "پاسخ دارای فیلدهای ناشناخته است: " + String.join(", ", unknown);
        return new ParsedResponse(parsed, unknown, false, message);
    }

    private ParsedResponse unknownRoot(List<String> unknown, String message) {
        Map<String, Object> parsed = new LinkedHashMap<>();
        parsed.put("structureStatus", "UNKNOWN_RESPONSE_STRUCTURE");
        return new ParsedResponse(parsed, unknown, true, message);
    }

    private static Set<String> expectedFields(String op) {
        return switch (op) {
            case "internal.basket.read", "internal.basket.summary", "official.basket.read", "internal.basket.items" ->
                    BASKET_FIELDS;
            case "internal.basket.add-item" -> Set.of(
                    "id", "productId", "variationId", "quantity", "title", "price", "totalPrice",
                    "isAvailable", "stock", "_fixtureNote");
            case "internal.basket.add-batch" -> Set.of("items", "type", "_fixtureNote");
            case "internal.basket.delete-item", "internal.address.delete", "internal.factor.delete",
                    "internal.invoice.delete" -> Set.of("id", "deleted", "_fixtureNote");
            case "internal.basket.inactive-list" -> Set.of("items", "data", "_fixtureNote");
            case "internal.basket.inactive-restore" -> Set.of("id", "restored", "_fixtureNote");
            case "internal.shipping.rates.read" -> Set.of("rates", "_fixtureNote");
            case "internal.shipping.rates.select" -> Set.of("accepted", "selection", "_fixtureNote");
            case "internal.address.read" -> Set.of("addresses", "data", "_fixtureNote");
            case "internal.address.select" -> Set.of("accepted", "addressId", "_fixtureNote");
            case "internal.delivery.select" -> Set.of("accepted", "deliveryMethod", "_fixtureNote");
            case "internal.factor.create" -> Set.of("id", "userId", "vendorId", "_fixtureNote");
            case "internal.factor.add-items", "internal.factor.get" -> FACTOR_FIELDS;
            case "internal.factor.payment", "internal.invoice.payment", "official.invoice.payment" ->
                    PAYMENT_RESULT_FIELDS;
            case "internal.invoice.payable", "internal.invoice.unpaid",
                    "official.invoice.payable", "official.invoice.unpaid" -> Set.of("data", "pagination", "_fixtureNote");
            case "internal.invoice.get" -> INVOICE_FIELDS;
            case "internal.invoice.payment-drivers" -> Set.of("drivers", "main", "more", "modal", "_fixtureNote");
            case "official.wallet.spend-credit" -> SPEND_FIELDS;
            case "official.customer-orders.list" -> ORDER_LIST_FIELDS;
            case "official.customer-orders.get" -> ORDER_DETAIL_FIELDS;
            case "official.pay-methods" -> Set.of("data", "methods", "_fixtureNote");
            default -> Set.of();
        };
    }

    static Set<String> expectedFieldNames(CheckoutEndpoint endpoint) {
        return new LinkedHashSet<>(expectedFields(endpoint.id()));
    }
}
