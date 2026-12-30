package com.basalam.internalcheckout.builder;

import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reimplements the source-observed internal payment payload branches and official schema envelope
 * helpers. All results are SOURCE OBSERVATION / schema evidence only; no real payment is performed.
 */
public final class PaymentPayloadBuilder {
    public static final String TYPE_WALLET = "wallet";
    public static final String TYPE_GOLD = "gold";
    public static final String TYPE_BARGHMAN = "barghmanInstallment";
    public static final String TYPE_VENDOR_BALANCE = "vendor_balance";
    public static final String TYPE_CASH = "cash";
    public static final String TYPE_PAY_LINES = "payLines";
    public static final String TYPE_OTHER = "other";

    private static final Map<Integer, String> DRIVER_ID_TO_TYPE = Map.ofEntries(
            Map.entry(20, "azki"),
            Map.entry(22, "tara"),
            Map.entry(1001, "gold"),
            Map.entry(1, "cash"),
            Map.entry(2, "wallet"),
            Map.entry(7, "payLines"),
            Map.entry(23, "digipay"),
            Map.entry(13, "kalabarg"),
            Map.entry(24, "torobpay"),
            Map.entry(1000, "cardTransfer"),
            Map.entry(8, "vendor_balance")
    );

    private static final Map<Integer, String> DRIVER_ID_TO_NAME = Map.ofEntries(
            Map.entry(12, "top"),
            Map.entry(10, "nasiba"),
            Map.entry(20, "azki"),
            Map.entry(22, "tara"),
            Map.entry(1001, "gold"),
            Map.entry(1, "cash"),
            Map.entry(2, "wallet"),
            Map.entry(7, "payLines"),
            Map.entry(23, "digipay"),
            Map.entry(13, "kalabarg"),
            Map.entry(24, "torobpay"),
            Map.entry(11, "mega_cart_parsian"),
            Map.entry(1000, "cardTransfer"),
            Map.entry(8, "vendor_balance")
    );

    private PaymentPayloadBuilder() {}

    public static String paymentTypeForDriver(long driverId) {
        String type = DRIVER_ID_TO_TYPE.get((int) driverId);
        return type == null ? TYPE_OTHER : type;
    }

    public static String driverName(long driverId) {
        String name = DRIVER_ID_TO_NAME.get((int) driverId);
        return name == null ? Long.toString(driverId) : name;
    }

    /**
     * Normalizes main/more/modal driver groups like the source-observed client normalizer.
     * If paymentMethodsError is true and main is empty, the source gateway fallback is included.
     */
    public static ObjectNode normalizePaymentDrivers(JsonNode payload, boolean paymentMethodsError) {
        ObjectNode out = Json.MAPPER.createObjectNode();
        JsonNode root = payload != null && payload.isObject() && payload.has("drivers")
                ? payload.get("drivers")
                : payload;
        boolean mainEmpty = true;
        for (String placement : new String[]{"main", "more", "modal"}) {
            ArrayNode normalized = out.putArray(placement);
            JsonNode group = root != null && root.isObject() ? root.get(placement) : null;
            if (group != null && group.isArray()) {
                int index = 0;
                for (JsonNode driver : group) {
                    if (driver == null || !driver.isObject()) continue;
                    ObjectNode copy = driver.deepCopy();
                    long id = driver.path("id").isNumber() ? driver.path("id").asLong() : 0L;
                    copy.put("id", id);
                    copy.put("order", index++);
                    copy.put("placement", placement);
                    copy.put("paymentType", paymentTypeForDriver(id));
                    copy.put("name", driverName(id));
                    normalized.add(copy);
                }
            }
            if ("main".equals(placement)) mainEmpty = normalized.isEmpty();
        }
        if (paymentMethodsError && mainEmpty) {
            ObjectNode fallback = out.withArray("main").addObject();
            fallback.put("id", 1);
            fallback.put("title", "Online payment (fallback)");
            fallback.put("description", "Fallback shown by source frontend when payment-method discovery fails");
            fallback.put("isActive", true);
            fallback.put("icon", "");
            fallback.put("order", 0);
            fallback.put("placement", "main");
            fallback.put("paymentType", "cash");
            fallback.put("name", "cash");
        }
        return out;
    }

    public static ObjectNode buildInternalBody(long invoiceId,
                                               long payableAmount,
                                               long selectedAmount,
                                               String paymentType,
                                               ObjectNode serviceFee,
                                               String providerCode,
                                               String otherMethodId,
                                               String otherMethodName,
                                               String callback) {
        ObjectNode body = Json.MAPPER.createObjectNode();
        ObjectNode payDrivers = body.putObject("payDrivers");
        body.put("invoiceId", invoiceId);
        if (serviceFee != null && serviceFee.path("applied").asBoolean(false)) {
            body.set("service_fee", serviceFee.deepCopy());
        }
        switch (paymentType) {
            case TYPE_PAY_LINES -> {
                body.put("optionCode", providerCode);
                ObjectNode driver = payDrivers.putObject("payLines");
                driver.put("amount", payableAmount);
                driver.put("optionCode", providerCode);
            }
            case TYPE_OTHER -> {
                ObjectNode driver = payDrivers.putObject("onlinePayment");
                driver.put("amount", payableAmount);
                driver.put("optionCode", otherMethodId);
                body.put("optionCode", otherMethodName);
            }
            case "azki", "tara", "digipay", "torobpay", "kalabarg" -> {
                ObjectNode driver = payDrivers.putObject(paymentType);
                driver.put("amount", payableAmount);
                driver.put("optionCode", paymentType);
                body.put("optionCode", paymentType);
            }
            case TYPE_CASH -> {
                payDrivers.putObject("onlinePayment").put("amount", payableAmount);
            }
            case TYPE_VENDOR_BALANCE -> {
                if (selectedAmount != 0) {
                    payDrivers.putObject(TYPE_VENDOR_BALANCE).put("amount", selectedAmount);
                }
                long remainder = payableAmount - selectedAmount;
                if (remainder != 0) {
                    payDrivers.putObject("onlinePayment").put("amount", remainder);
                }
            }
            default -> {
                long remainder = payableAmount - selectedAmount;
                if (remainder != 0) {
                    payDrivers.putObject("onlinePayment").put("amount", remainder);
                }
            }
        }
        if (TYPE_WALLET.equals(paymentType)
                || TYPE_GOLD.equals(paymentType)
                || TYPE_BARGHMAN.equals(paymentType)) {
            payDrivers.putObject("wallet").put("amount", selectedAmount);
        }
        if (callback != null) {
            body.put("callback", callback);
        }
        return body;
    }

    public static String paymentResultCallback(String scope, String surface, Long userId, String vendorOwnerHashId) {
        String pathname = "factor".equals(scope)
                ? "/account/chats/factor/payment/result"
                : "/cart/payment/result";
        if ("ios".equals(surface)) pathname += "/ios";
        if ("app".equals(surface)) pathname += "/app";
        Map<String, String> params = new LinkedHashMap<>();
        if (userId != null) params.put("userId", Long.toString(userId));
        if ("factor".equals(scope) && vendorOwnerHashId != null && !vendorOwnerHashId.isBlank()) {
            params.put("identifier", vendorOwnerHashId);
        }
        StringBuilder query = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (query.length() > 0) query.append('&');
            query.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
        }
        return "https://basalam.com" + pathname + (query.length() > 0 ? "?" + query : "");
    }
}
