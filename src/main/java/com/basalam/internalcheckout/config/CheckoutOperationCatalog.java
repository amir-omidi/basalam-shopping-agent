package com.basalam.internalcheckout.config;

import com.basalam.internalcheckout.domain.CheckoutInputField;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Backend-owned UI metadata: input field hints and a synthetic sample input per operation.
 * Sample values are synthetic and never contain real credentials or real account data.
 */
public final class CheckoutOperationCatalog {
    private static final Map<String, List<CheckoutInputField>> FIELDS;
    private static final Map<String, JsonNode> SAMPLES;

    static {
        Map<String, List<CheckoutInputField>> fields = new LinkedHashMap<>();
        Map<String, JsonNode> samples = new LinkedHashMap<>();

        add(fields, samples, "internal.basket.read",
                List.of(f("refresh", "boolean", false, "به‌روزرسانی سبد", true),
                        f("source_page", "string", false, "صفحهٔ مبدأ query", "basket")),
                "{\"refresh\":true,\"source_page\":\"basket\"}");
        add(fields, samples, "internal.basket.summary", List.of(), "{}");
        add(fields, samples, "internal.basket.items", List.of(), "{}");
        add(fields, samples, "internal.basket.add-item",
                List.of(f("productId", "positiveInteger", true, "شناسه محصول", 10001),
                        f("quantity", "positiveInteger", false, "تعداد (پیش‌فرض ۱)", 2),
                        f("variationId", "positiveInteger|null", false, "شناسه تنوع", 20001),
                        f("light", "boolean", false, "پاسخ سبک", false)),
                "{\"productId\":10001,\"quantity\":2,\"variationId\":20001,\"light\":false}");
        add(fields, samples, "internal.basket.add-batch",
                List.of(f("items", "array", true, "فهرست اقلام {productId,quantity,variationId}", List.of(Map.of("productId", 10001, "quantity", 1, "variationId", 20001))),
                        f("type", "enum", false, "فقط default", "default"),
                        f("light", "boolean", false, "پاسخ سبک", false)),
                "{\"items\":[{\"productId\":10001,\"quantity\":1,\"variationId\":20001}],\"type\":\"default\",\"light\":false}");
        add(fields, samples, "internal.basket.delete-item",
                List.of(f("itemId", "positiveInteger", true, "شناسه قلم سبد", 501)),
                "{\"itemId\":501}");
        add(fields, samples, "internal.basket.inactive-list", List.of(), "{}");
        add(fields, samples, "internal.basket.inactive-restore",
                List.of(f("itemId", "positiveInteger", true, "شناسه قلم غیرفعال", 501)),
                "{\"itemId\":501}");

        add(fields, samples, "internal.shipping.rates.read", List.of(), "{}");
        add(fields, samples, "internal.shipping.rates.select",
                List.of(f("rateId", "positiveInteger", true, "شناسه نرخ ارسال", 801),
                        f("deliveryMethod", "string", true, "روش تحویل", "post")),
                "{\"rateId\":801,\"deliveryMethod\":\"post\"}");
        add(fields, samples, "internal.address.read", List.of(), "{}");
        add(fields, samples, "internal.address.delete",
                List.of(f("addressId", "positiveInteger", true, "شناسه آدرس", 401)),
                "{\"addressId\":401}");
        add(fields, samples, "internal.address.select",
                List.of(f("addressId", "positiveInteger", true, "شناسه آدرس", 401)),
                "{\"addressId\":401}");
        add(fields, samples, "internal.delivery.select",
                List.of(f("deliveryMethod", "string", true, "روش تحویل", "post")),
                "{\"deliveryMethod\":\"post\"}");

        add(fields, samples, "internal.factor.create",
                List.of(f("userId", "positiveInteger", true, "شناسه کاربر", 123),
                        f("vendorId", "positiveInteger", true, "شناسه فروشنده", 3001)),
                "{\"userId\":123,\"vendorId\":3001}");
        add(fields, samples, "internal.factor.add-items",
                List.of(f("factorId", "positiveInteger", true, "شناسه Factor", 9001),
                        f("type", "enum", false, "فقط default", "default"),
                        f("items", "array", true, "اقلام با فیلدهای snake_case: product_id, variation_id, quantity",
                                List.of(Map.of("quantity", 1, "product_id", 10001, "variation_id", 20001)))),
                "{\"factorId\":9001,\"type\":\"default\",\"items\":[{\"quantity\":1,\"product_id\":10001,\"variation_id\":20001}]}");
        add(fields, samples, "internal.factor.get",
                List.of(f("factorId", "positiveInteger", true, "شناسه Factor", 9001)),
                "{\"factorId\":9001}");
        add(fields, samples, "internal.factor.delete",
                List.of(f("factorId", "positiveInteger", true, "شناسه Factor", 9001)),
                "{\"factorId\":9001}");

        add(fields, samples, "internal.invoice.payable",
                List.of(f("page", "positiveInteger", false, "شماره صفحه", 1),
                        f("perPage", "positiveInteger", false, "تعداد در صفحه", 20)),
                "{\"page\":1,\"perPage\":20}");
        add(fields, samples, "internal.invoice.unpaid",
                List.of(f("page", "positiveInteger", false, "شماره صفحه", 1),
                        f("perPage", "positiveInteger", false, "تعداد در صفحه", 20)),
                "{\"page\":1,\"perPage\":20}");
        add(fields, samples, "internal.invoice.get",
                List.of(f("invoiceId", "positiveInteger", true, "شناسه Invoice", 7002)),
                "{\"invoiceId\":7002}");
        add(fields, samples, "internal.invoice.payment-drivers",
                List.of(f("invoiceId", "positiveInteger", true, "شناسه Invoice", 7002),
                        f("utm", "string", false, "پارامتر utm", "checkout-module")),
                "{\"invoiceId\":7002,\"utm\":\"checkout-module\"}");
        add(fields, samples, "internal.invoice.payment",
                List.of(f("invoiceId", "positiveInteger", true, "شناسه Invoice در مسیر", 7002),
                        f("payableAmount", "positiveInteger", true, "مبلغ قابل پرداخت", 250000),
                        f("amount", "nonNegativeInteger", false, "مبلغ انتخاب‌شده (t) برای کیف پول/ترکیبی", 250000),
                        f("paymentType", "enum", true, "wallet|cash|vendor_balance|gold|barghmanInstallment|payLines|other|azki|tara|digipay|torobpay|kalabarg", "wallet"),
                        f("serviceFee", "object", false, "{applied, amount}", Map.of("applied", false, "amount", 0)),
                        f("providerCode", "string", false, "کد provider برای payLines", "SP1"),
                        f("otherMethodId", "string|integer", false, "شناسه روش other", "99"),
                        f("otherMethodName", "string", false, "نام روش other", "Mock other"),
                        f("userId", "positiveInteger", false, "شناسه کاربر برای callback", 123),
                        f("surface", "enum", false, "web|ios|app", "web")),
                "{\"invoiceId\":7002,\"payableAmount\":250000,\"amount\":250000,\"paymentType\":\"wallet\",\"serviceFee\":{\"applied\":false,\"amount\":0},\"userId\":123,\"surface\":\"web\"}");
        add(fields, samples, "internal.factor.payment",
                List.of(f("factorId", "positiveInteger", true, "شناسه Factor در مسیر", 9001),
                        f("factorOrderId", "positiveInteger", true, "factor.order.id که در بدنه invoiceId می‌شود؛ NOT_PROVEN_INVOICE_ID", 9002),
                        f("payableAmount", "positiveInteger", true, "مبلغ قابل پرداخت", 250000),
                        f("amount", "nonNegativeInteger", false, "مبلغ انتخاب‌شده (t)", 250000),
                        f("paymentType", "enum", true, "شاخهٔ پرداخت داخلی", "wallet"),
                        f("serviceFee", "object", false, "{applied, amount}", Map.of("applied", false, "amount", 0)),
                        f("userId", "positiveInteger", false, "شناسه کاربر برای callback", 123),
                        f("surface", "enum", false, "web|ios|app", "web"),
                        f("vendorOwnerHashId", "string", false, "شناسه hash مالک فروشنده برای callback", "mock-vendor-owner-hash")),
                "{\"factorId\":9001,\"factorOrderId\":9002,\"payableAmount\":250000,\"amount\":250000,\"paymentType\":\"wallet\",\"serviceFee\":{\"applied\":false,\"amount\":0},\"userId\":123,\"surface\":\"web\",\"vendorOwnerHashId\":\"mock-vendor-owner-hash\"}");
        add(fields, samples, "internal.invoice.delete",
                List.of(f("invoiceId", "positiveInteger", true, "شناسه Invoice", 7002)),
                "{\"invoiceId\":7002}");

        add(fields, samples, "official.basket.read",
                List.of(f("refresh", "boolean", false, "پیش‌فرض false", false),
                        f("source_page", "string", false, "صفحهٔ مبدأ", "basket")),
                "{\"refresh\":false,\"source_page\":\"basket\"}");
        add(fields, samples, "official.invoice.payable",
                List.of(f("page", "positiveInteger", true, "صفحه (الزامی)", 1),
                        f("per_page", "positiveInteger", true, "تعداد در صفحه (الزامی)", 20)),
                "{\"page\":1,\"per_page\":20}");
        add(fields, samples, "official.invoice.unpaid",
                List.of(f("invoice_id", "positiveInteger", false, "شناسه Invoice", 7002),
                        f("status", "enum", false, "saleable|payable|unpaid", "unpaid"),
                        f("page", "positiveInteger", false, "صفحه", 1),
                        f("per_page", "positiveInteger", false, "تعداد در صفحه", 20),
                        f("sort", "string", false, "field:asc|field:desc", "paid_at:desc")),
                "{\"invoice_id\":7002,\"status\":\"unpaid\",\"page\":1,\"per_page\":20,\"sort\":\"paid_at:desc\"}");
        add(fields, samples, "official.invoice.payment",
                List.of(f("invoiceId", "positiveInteger", true, "شناسه Invoice در مسیر", 7002),
                        f("payDrivers", "object", true, "نقشهٔ driverها؛ کلید wallet در مستندات رسمی UNVERIFIED است", Map.of("mock_driver", Map.of("amount", 250000, "option_code", "mock"))),
                        f("callback", "httpsUrl", true, "URL بازگشت https", "https://mock.invalid/payment/callback"),
                        f("optionCode", "string", false, "کد گزینه ۲ تا ۵۰ کاراکتر", "mock"),
                        f("nationalId", "string|integer", false, "شناسه ملی", "0012345678"),
                        f("payForProSubscription", "boolean", false, "پرداخت اشتراک Pro", false)),
                "{\"invoiceId\":7002,\"payDrivers\":{\"mock_driver\":{\"amount\":250000,\"option_code\":\"mock\"}},\"callback\":\"https://mock.invalid/payment/callback\",\"optionCode\":\"mock\"}");
        add(fields, samples, "official.wallet.balance",
                List.of(f("userId", "positiveInteger", true, "شناسه کاربر", 123),
                        f("filters", "array", true, "فیلترها با کلیدهای cash, settleable, vendor, customer, gold, salam_tamin (boolean)",
                                List.of(Map.of("cash", true, "settleable", true, "vendor", false, "customer", true, "gold", false, "salam_tamin", false)))),
                "{\"userId\":123,\"filters\":[{\"cash\":true,\"settleable\":true,\"vendor\":false,\"customer\":true,\"gold\":false,\"salam_tamin\":false}]}");
        add(fields, samples, "official.wallet.spend-credit",
                List.of(f("userId", "positiveInteger", true, "شناسه کاربر", 123),
                        f("reference_id", "positiveInteger", true, "شناسه مرجع (فقط شکل مستند)", 456),
                        f("amount", "positiveInteger", true, "مبلغ (واحد و معنای marketplace نامشخص)", 10000),
                        f("description", "string", true, "توضیح", "Mock only - contract test"),
                        f("reason_id", "integer|null", false, "شناسه دلیل؛ هیچ reason_id بازارگاهی مستند نیست", 1),
                        f("types", "integer[]|null", false, "نوع‌ها؛ enum نامشخص", List.of(1, 2)),
                        f("settleable", "boolean|null", false, "معنای marketplace نامشخص", true),
                        f("references", "object|null", false, "ارجاعات؛ کلیدها معنای بازارگاهی ندارند", Map.of("order_id", 456, "payment_method", 1)),
                        f("first_spent_from_cash", "boolean|null", false, "پرچم OpenAPI", false)),
                "{\"userId\":123,\"reference_id\":456,\"amount\":10000,\"description\":\"Mock only - contract test\",\"reason_id\":1,\"types\":[1,2],\"settleable\":true,\"references\":{\"order_id\":456,\"payment_method\":1},\"first_spent_from_cash\":false}");
        add(fields, samples, "official.customer-orders.list",
                List.of(f("per_page", "positiveInteger", false, "تعداد در صفحه", 20),
                        f("sort", "string", false, "field:asc|field:desc", "paid_at:desc")),
                "{\"per_page\":20,\"sort\":\"paid_at:desc\"}");
        add(fields, samples, "official.customer-orders.get",
                List.of(f("orderId", "positiveInteger", true, "شناسه سفارش مشتری", 8001)),
                "{\"orderId\":8001}");
        add(fields, samples, "official.pay-methods",
                List.of(f("include_disabled", "boolean", false, "شامل روش‌های غیرفعال", false)),
                "{\"include_disabled\":false}");

        // Explicitly unsupported source-observed operations: no builder, no sample input.
        for (String unsupported : List.of(
                "internal.basket.echo-update",
                "internal.address.create",
                "internal.address.update",
                "internal.factor.address.update",
                "internal.factor.method")) {
            add(fields, samples, unsupported, List.of(), "{}");
        }

        FIELDS = Collections.unmodifiableMap(fields);
        SAMPLES = Collections.unmodifiableMap(samples);
    }

    private CheckoutOperationCatalog() {}

    public static List<CheckoutInputField> fields(String operationId) {
        return FIELDS.getOrDefault(operationId, List.of());
    }

    public static JsonNode sampleInput(String operationId) {
        JsonNode node = SAMPLES.get(operationId);
        return node == null ? Json.MAPPER.createObjectNode() : node.deepCopy();
    }

    private static CheckoutInputField f(String name, String type, boolean required, String description, Object example) {
        return new CheckoutInputField(name, type, required, description, example);
    }

    private static void add(Map<String, List<CheckoutInputField>> fields,
                            Map<String, JsonNode> samples,
                            String id,
                            List<CheckoutInputField> inputFields,
                            String sampleJson) {
        fields.put(id, List.copyOf(inputFields));
        samples.put(id, Json.parse(sampleJson));
    }
}
