package com.basalam.internalcheckout.builder;

import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.basalam.internalcheckout.builder.BuilderSupport.errors;

public final class PaymentRequestBuilder {
    private static final Set<String> SUPPORTED_INTERNAL_TYPES = Set.of(
            "wallet", "cash", "vendor_balance", "gold", "barghmaninstallment",
            "paylines", "other", "azki", "tara", "digipay", "torobpay", "kalabarg");
    private static final Map<String, String> CANONICAL_INTERNAL_TYPES = Map.ofEntries(
            Map.entry("wallet", "wallet"), Map.entry("cash", "cash"),
            Map.entry("vendor_balance", "vendor_balance"), Map.entry("gold", "gold"),
            Map.entry("barghmaninstallment", "barghmanInstallment"), Map.entry("paylines", "payLines"),
            Map.entry("other", "other"), Map.entry("azki", "azki"), Map.entry("tara", "tara"),
            Map.entry("digipay", "digipay"), Map.entry("torobpay", "torobpay"), Map.entry("kalabarg", "kalabarg"));
    private static final Set<String> SURFACES = Set.of("web", "ios", "app");
    private static final Set<String> BALANCE_FILTERS = Set.of(
            "cash", "settleable", "vendor", "customer", "gold", "salam_tamin");
    private static final String SAFE_TOKEN = "[A-Za-z0-9_-]{1,50}";
    private static final String SAFE_HASH = "[A-Za-z0-9_-]{1,100}";

    public CheckoutRequestPreview build(CheckoutEndpoint endpoint, JsonNode input) {
        List<String> errors = errors();
        return switch (endpoint.id()) {
            case "internal.invoice.payment" -> buildInternalPayment(endpoint, input, errors, false);
            case "internal.factor.payment" -> buildInternalPayment(endpoint, input, errors, true);
            case "internal.invoice.payment-drivers" -> buildPaymentDrivers(endpoint, input, errors);
            case "official.invoice.payment" -> buildOfficialPayment(endpoint, input, errors);
            case "official.wallet.balance" -> buildOfficialBalance(endpoint, input, errors);
            case "official.wallet.spend-credit" -> buildOfficialSpendCredit(endpoint, input, errors);
            default -> throw new IllegalArgumentException("Unsupported payment operation: " + endpoint.id());
        };
    }

    private CheckoutRequestPreview buildInternalPayment(CheckoutEndpoint endpoint, JsonNode input,
                                                        List<String> errors, boolean factor) {
        Set<String> allowed = factor
                ? Set.of("factorId", "factorOrderId", "payableAmount", "amount", "paymentType", "serviceFee",
                        "providerCode", "otherMethodId", "otherMethodName", "userId", "scope", "surface",
                        "vendorOwnerHashId")
                : Set.of("invoiceId", "payableAmount", "amount", "paymentType", "serviceFee",
                        "providerCode", "otherMethodId", "otherMethodName", "userId", "scope", "surface");
        BuilderSupport.rejectUnknownFields(input, allowed, errors);

        long primaryId = factor
                ? BuilderSupport.requiredPositiveLong(input, errors, "factorId")
                : BuilderSupport.requiredPositiveLong(input, errors, "invoiceId");
        long bodyInvoiceId = factor
                ? BuilderSupport.requiredPositiveLong(input, errors, "factorOrderId")
                : primaryId;
        long payableAmount = BuilderSupport.requiredPositiveLong(input, errors, "payableAmount");
        Long selectedNullable = BuilderSupport.optionalNonNegativeLong(input, errors, "amount");
        long selectedAmount = selectedNullable == null ? 0L : selectedNullable;
        if (selectedNullable != null && payableAmount > 0 && selectedAmount > payableAmount) {
            errors.add("مبلغ انتخاب‌شده («amount») نمی‌تواند از مبلغ قابل پرداخت بیشتر باشد.");
        }

        String paymentType = BuilderSupport.requiredString(input, errors, "paymentType");
        paymentType = BuilderSupport.lower(paymentType);
        if (paymentType != null && "cardtransfer".equals(paymentType)) {
            errors.add("شاخهٔ پرداخت cardTransfer در منبع به‌صورت مستقل بازسازی نشده است؛ UNVERIFIED و پشتیبانی‌نشده است.");
            paymentType = null;
        } else {
            paymentType = BuilderSupport.requireEnum(paymentType, "paymentType", SUPPORTED_INTERNAL_TYPES, errors);
            if (paymentType != null) paymentType = CANONICAL_INTERNAL_TYPES.get(paymentType);
        }

        String providerCode = BuilderSupport.optionalString(input, errors, "providerCode");
        String otherMethodId = readIdLike(input, errors, "otherMethodId");
        String otherMethodName = BuilderSupport.optionalString(input, errors, "otherMethodName");
        if ("payLines".equals(paymentType)) {
            if (providerCode == null || providerCode.isBlank()) {
                errors.add("برای پرداخت payLines فیلد «providerCode» اجباری است.");
            } else {
                providerCode = BuilderSupport.requirePattern(providerCode, "providerCode", SAFE_TOKEN,
                        "باید ترکیبی از حروف، عدد، خط تیره یا زیرخط باشد", errors);
            }
        }
        if ("other".equals(paymentType)) {
            if (otherMethodId == null) {
                errors.add("برای پرداخت other فیلد «otherMethodId» اجباری است.");
            }
            if (otherMethodName == null || otherMethodName.isBlank()) {
                errors.add("برای پرداخت other فیلد «otherMethodName» اجباری است.");
            } else if (otherMethodName.length() > 100 || containsControl(otherMethodName)) {
                errors.add("فیلد «otherMethodName» نامعتبر است.");
            }
        }

        Long userId = BuilderSupport.optionalPositiveLong(input, errors, "userId");
        String scopeInput = BuilderSupport.optionalString(input, errors, "scope");
        String expectedScope = factor ? "factor" : "cart";
        if (scopeInput != null && !expectedScope.equals(scopeInput)) {
            errors.add("مقدار «scope» برای این عملیات باید " + expectedScope + " باشد.");
        }
        String surface = BuilderSupport.optionalString(input, errors, "surface");
        if (surface == null) surface = "web";
        surface = BuilderSupport.requireEnum(surface, "surface", SURFACES, errors);
        String vendorOwnerHashId = BuilderSupport.optionalString(input, errors, "vendorOwnerHashId");
        if (vendorOwnerHashId != null) {
            vendorOwnerHashId = BuilderSupport.requirePattern(vendorOwnerHashId, "vendorOwnerHashId", SAFE_HASH,
                    "باید ترکیبی از حروف، عدد، خط تیره یا زیرخط باشد", errors);
        }
        ObjectNode serviceFee = readServiceFee(input, errors);

        ObjectNode sentBody = null;
        String callback = null;
        if (errors.isEmpty()) {
            callback = PaymentPayloadBuilder.paymentResultCallback(
                    expectedScope, surface, userId, factor ? vendorOwnerHashId : null);
            ObjectNode built = PaymentPayloadBuilder.buildInternalBody(
                    bodyInvoiceId, payableAmount, selectedAmount, paymentType, serviceFee,
                    providerCode, otherMethodId, otherMethodName, callback);
            sentBody = built.deepCopy();
            if (!factor) {
                sentBody.remove("invoiceId");
            }
        }
        String resolvedPath = factor
                ? BuilderSupport.pathWith(endpoint, "{factorId}", primaryId)
                : BuilderSupport.pathWith(endpoint, "{id}", primaryId);
        String wrapper = factor
                ? "envelope_factor_payment: wrapper منبع بدنه را بدون حذف invoiceId ارسال می‌کند؛ invoiceId همان factor.order.id است و NOT_PROVEN_INVOICE_ID محسوب می‌شود."
                : "envelope_invoice_payment: builder ابتدا invoiceId را می‌سازد و wrapper منبع (CQ) پیش از POST آن را از بدنه حذف می‌کند.";
        String destination = factor
                ? "browser_redirect_to_response_url (/account/chats/factor/payment/result)"
                : "browser_redirect_to_response_url (/cart/payment/result)";
        return BuilderSupport.preview(endpoint, resolvedPath, Map.of(), sentBody,
                false,
                "قرارداد پرداخت داخلی و شاخه‌های wallet/onlinePayment/vendor_balance از منبع مشاهده شده‌اند اما مستند رسمی نیستند؛ کسر واقعی کیف پول، تسویه و موفقیت پرداخت UNVERIFIED است.",
                wrapper, destination, errors);
    }

    private ObjectNode readServiceFee(JsonNode input, List<String> errors) {
        ObjectNode raw = BuilderSupport.optionalObject(input, errors, "serviceFee");
        if (raw == null) return null;
        BuilderSupport.rejectUnknownObjectFields(raw, Set.of("applied", "amount"), "در serviceFee: ", errors);
        boolean applied = BuilderSupport.optionalBoolean(raw, errors, false, "applied");
        Long amount = BuilderSupport.optionalNonNegativeLong(raw, errors, "amount");
        ObjectNode normalized = Json.MAPPER.createObjectNode();
        normalized.put("applied", applied);
        normalized.put("amount", amount == null ? 0L : amount);
        return normalized;
    }

    private String readIdLike(JsonNode input, List<String> errors, String field) {
        if (input == null || !input.has(field) || input.get(field).isNull()) return null;
        JsonNode node = input.get(field);
        if (node.isIntegralNumber()) return Long.toString(node.asLong());
        if (node.isTextual() && !node.asText().isBlank()) {
            String value = node.asText().trim();
            if (value.length() > 50 || !value.matches(SAFE_TOKEN)) {
                errors.add("فیلد «" + field + "» نامعتبر است.");
                return null;
            }
            return value;
        }
        errors.add("فیلد «" + field + "» باید متن کوتاه یا عدد صحیح باشد.");
        return null;
    }

    private CheckoutRequestPreview buildPaymentDrivers(CheckoutEndpoint endpoint, JsonNode input, List<String> errors) {
        BuilderSupport.rejectUnknownFields(input, Set.of("invoiceId", "id", "utm"), errors);
        long invoiceId = BuilderSupport.requiredPositiveLong(input, errors, "invoiceId", "id");
        String utm = BuilderSupport.optionalString(input, errors, "utm");
        if (utm != null) {
            utm = BuilderSupport.requirePattern(utm, "utm", "[A-Za-z0-9_.:-]{0,50}",
                    "باید فقط شامل حروف، عدد و نشانه‌های ساده باشد", errors);
        }
        Map<String, String> query = new LinkedHashMap<>();
        if (utm != null && !utm.isBlank()) query.put("utm", utm);
        return BuilderSupport.preview(endpoint, BuilderSupport.pathWithId(endpoint, invoiceId), query, null,
                true,
                "گروه‌های drivers (main/more/modal) از منبع نرمال‌سازی می‌شوند؛ واجد شرایط بودن واقعی driverها برای حساب زنده UNVERIFIED است.",
                "کشف driverهای پرداخت Invoice؛ mock یا live read-only مجاز است.",
                "payment", errors);
    }

    private CheckoutRequestPreview buildOfficialPayment(CheckoutEndpoint endpoint, JsonNode input, List<String> errors) {
        BuilderSupport.rejectUnknownFields(input,
                Set.of("invoiceId", "payDrivers", "callback", "optionCode", "nationalId", "payForProSubscription"),
                errors);
        long invoiceId = BuilderSupport.requiredPositiveLong(input, errors, "invoiceId");
        ObjectNode payDriversRaw = BuilderSupport.requiredObject(input, errors, "payDrivers");
        ObjectNode payDrivers = Json.MAPPER.createObjectNode();
        if (payDriversRaw != null) {
            if (payDriversRaw.isEmpty()) {
                errors.add("فیلد «payDrivers» باید حداقل یک driver داشته باشد.");
            }
            var names = payDriversRaw.fieldNames();
            while (names.hasNext()) {
                String key = names.next();
                if (!key.matches("[a-z][a-z0-9_]{0,40}")) {
                    errors.add("نام driver «" + key + "» نامعتبر است.");
                    continue;
                }
                JsonNode driverNode = payDriversRaw.get(key);
                if (driverNode == null || !driverNode.isObject()) {
                    errors.add("payDrivers[" + key + "] باید JSON object باشد.");
                    continue;
                }
                List<String> driverErrors = errors();
                rejectUnknownPrefixed(driverNode, Set.of("amount", "option_code"),
                        "payDrivers[" + key + "].", driverErrors);
                long amount = BuilderSupport.requiredNonNegativeLong(driverNode, driverErrors, "amount");
                String optionCode = BuilderSupport.optionalString(driverNode, driverErrors, "option_code");
                if (optionCode != null && (optionCode.length() < 2 || optionCode.length() > 50)) {
                    driverErrors.add("payDrivers[" + key + "].option_code باید بین ۲ تا ۵۰ کاراکتر باشد.");
                }
                if (!driverErrors.isEmpty()) {
                    errors.addAll(driverErrors);
                    continue;
                }
                ObjectNode outDriver = Json.MAPPER.createObjectNode();
                outDriver.put("amount", amount);
                if (optionCode != null) outDriver.put("option_code", optionCode);
                payDrivers.set(key, outDriver);
            }
        }
        String callback = BuilderSupport.requiredString(input, errors, "callback");
        validateCallback(callback, errors);
        String optionCode = BuilderSupport.optionalString(input, errors, "optionCode");
        if (optionCode != null) {
            if (optionCode.length() < 2 || optionCode.length() > 50) {
                errors.add("فیلد «optionCode» (option_code) باید بین ۲ تا ۵۰ کاراکتر باشد.");
            }
        }
        String nationalId = readIdLike(input, errors, "nationalId");
        Boolean payForPro = null;
        if (BuilderSupport.hasField(input, "payForProSubscription")) {
            JsonNode node = input.get("payForProSubscription");
            if (!node.isNull() && !node.isBoolean()) {
                errors.add("فیلد «payForProSubscription» باید boolean باشد.");
            } else if (node.isBoolean()) {
                payForPro = node.asBoolean();
            }
        }
        ObjectNode body = null;
        if (errors.isEmpty()) {
            body = Json.MAPPER.createObjectNode();
            body.set("pay_drivers", payDrivers);
            body.put("callback", callback);
            if (optionCode != null) body.put("option_code", optionCode);
            if (nationalId != null) body.put("national_id", nationalId);
            if (payForPro != null) body.put("pay_for_pro_subscription", payForPro);
        }
        return BuilderSupport.preview(endpoint, BuilderSupport.pathWith(endpoint, "{invoice_id}", invoiceId),
                Map.of(), body,
                true,
                "پاکت pay_drivers/callback در OpenAPI رسمی مستند است؛ کلید wallet در pay_drivers مستند نیست و schema پاسخ ۲۰۰ برابر {} است؛ پرداخت واقعی مسدود و UNVERIFIED است.",
                "قرارداد رسمی snake_case؛ بدنه invoiceId ندارد و هرگز به‌صورت واقعی ارسال نمی‌شود.",
                "official_payment_callback (response body undocumented)", errors);
    }

    private void validateCallback(String callback, List<String> errors) {
        if (callback == null) return;
        try {
            URI uri = URI.create(callback);
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || uri.getHost() == null || uri.getHost().isBlank()
                    || uri.getUserInfo() != null || callback.length() > 500
                    || callback.chars().anyMatch(ch -> Character.isWhitespace(ch) || Character.isISOControl(ch))) {
                errors.add("فیلد «callback» باید یک URL معتبر https بدون اطلاعات کاربری باشد.");
            }
        } catch (IllegalArgumentException e) {
            errors.add("فیلد «callback» باید یک URL معتبر https باشد.");
        }
    }

    private CheckoutRequestPreview buildOfficialBalance(CheckoutEndpoint endpoint, JsonNode input, List<String> errors) {
        BuilderSupport.rejectUnknownFields(input, Set.of("userId", "filters"), errors);
        long userId = BuilderSupport.requiredPositiveLong(input, errors, "userId");
        JsonNode filtersRaw = BuilderSupport.requiredArray(input, errors, "filters");
        ArrayNode filters = Json.MAPPER.createArrayNode();
        if (filtersRaw != null) {
            if (filtersRaw.size() > 20) {
                errors.add("فهرست «filters» بیش از حد بزرگ است.");
            }
            for (int i = 0; i < filtersRaw.size(); i++) {
                JsonNode filterNode = filtersRaw.get(i);
                if (filterNode == null || !filterNode.isObject()) {
                    errors.add("filters[" + i + "] باید JSON object باشد.");
                    continue;
                }
                List<String> fErrors = errors();
                rejectUnknownPrefixed(filterNode, BALANCE_FILTERS, "filters[" + i + "].", fErrors);
                ObjectNode normalized = Json.MAPPER.createObjectNode();
                var fields = filterNode.fields();
                while (fields.hasNext()) {
                    var e = fields.next();
                    if (!BALANCE_FILTERS.contains(e.getKey())) continue;
                    if (!e.getValue().isBoolean()) {
                        fErrors.add("filters[" + i + "]." + e.getKey() + " باید boolean باشد.");
                    } else {
                        normalized.put(e.getKey(), e.getValue().asBoolean());
                    }
                }
                if (!fErrors.isEmpty()) {
                    errors.addAll(fErrors);
                    continue;
                }
                filters.add(normalized);
            }
        }
        ObjectNode body = null;
        if (errors.isEmpty()) {
            body = Json.MAPPER.createObjectNode();
            body.set("filters", filters);
        }
        return BuilderSupport.preview(endpoint, BuilderSupport.pathWith(endpoint, "{user_id}", userId),
                Map.of(), body,
                true,
                "بدنهٔ filters در OpenAPI رسمی مستند است؛ نوع پاسخ array<int> است اما واحد و ترتیب عناصر UNVERIFIED است. با وجود معنای خواندنی، متد HTTP POST است و live read-only آن را مسدود می‌کند.",
                "قرارداد رسمی balance با HTTP POST؛ فقط mock مجاز است و در live-read-only مسدود می‌شود.",
                "wallet_balance_read (semantics read-like but POST blocked live)", errors);
    }

    private CheckoutRequestPreview buildOfficialSpendCredit(CheckoutEndpoint endpoint, JsonNode input, List<String> errors) {
        BuilderSupport.rejectUnknownFields(input,
                Set.of("userId", "reference_id", "amount", "description", "reason_id", "types",
                        "settleable", "references", "first_spent_from_cash"), errors);
        long userId = BuilderSupport.requiredPositiveLong(input, errors, "userId");
        long referenceId = BuilderSupport.requiredPositiveLong(input, errors, "reference_id");
        long amount = BuilderSupport.requiredPositiveLong(input, errors, "amount");
        String description = BuilderSupport.requiredString(input, errors, "description");
        if (description != null && (description.length() > 500 || containsControl(description))) {
            errors.add("فیلد «description» نامعتبر است.");
        }
        ObjectNode body = Json.MAPPER.createObjectNode();
        if (BuilderSupport.hasField(input, "reason_id")) {
            Long reasonId = BuilderSupport.optionalLong(input, errors, "reason_id");
            if (reasonId != null) body.put("reason_id", reasonId);
            else if (input.get("reason_id").isNull()) body.putNull("reason_id");
        }
        body.put("reference_id", referenceId);
        body.put("amount", amount);
        if (description != null) body.put("description", description);
        if (BuilderSupport.hasField(input, "types")) {
            JsonNode types = input.get("types");
            if (types.isNull()) {
                body.putNull("types");
            } else if (!types.isArray()) {
                errors.add("فیلد «types» باید آرایه‌ای از اعداد صحیح یا null باشد.");
            } else {
                ArrayNode array = Json.MAPPER.createArrayNode();
                for (JsonNode node : types) {
                    if (!node.isIntegralNumber()) {
                        errors.add("فیلد «types» فقط باید عدد صحیح داشته باشد.");
                        break;
                    }
                    array.add(node.asLong());
                }
                body.set("types", array);
            }
        }
        if (BuilderSupport.hasField(input, "settleable")) {
            Boolean settleable = BuilderSupport.optionalNullableBoolean(input, errors, "settleable");
            if (settleable == null) body.putNull("settleable");
            else body.put("settleable", settleable);
        }
        if (BuilderSupport.hasField(input, "references")) {
            JsonNode references = input.get("references");
            if (references.isNull()) {
                body.putNull("references");
            } else if (!references.isObject()) {
                errors.add("فیلد «references» باید object با مقادیر عدد صحیح یا null باشد.");
            } else {
                ObjectNode refs = Json.MAPPER.createObjectNode();
                var names = references.fieldNames();
                while (names.hasNext()) {
                    String key = names.next();
                    if (!key.matches("[a-z][a-z0-9_]{0,40}")) {
                        errors.add("کلید references «" + key + "» نامعتبر است.");
                        continue;
                    }
                    JsonNode val = references.get(key);
                    if (!val.isIntegralNumber()) {
                        errors.add("references." + key + " باید عدد صحیح باشد.");
                    } else {
                        refs.put(key, val.asLong());
                    }
                }
                body.set("references", refs);
            }
        }
        if (BuilderSupport.hasField(input, "first_spent_from_cash")) {
            Boolean first = BuilderSupport.optionalNullableBoolean(input, errors, "first_spent_from_cash");
            if (first == null) body.putNull("first_spent_from_cash");
            else body.put("first_spent_from_cash", first);
        }
        return BuilderSupport.preview(endpoint, BuilderSupport.pathWith(endpoint, "{user_id}", userId),
                Map.of(), body,
                true,
                "ساختار درخواست Spend Credit در OpenAPI مستند است، اما معنای marketplace برای reason_id، types، settleable و references UNVERIFIED است. این عملیات جایگزین پرداخت Invoice نیست و هرگونه فراخوانی واقعی ممنوع است.",
                "Spend Credit فقط mock برای آزمون schema؛ عملیات تغییر وضعیت است و LIVE_EXECUTION_DISABLED.",
                "spend_credit (NOT a marketplace payment substitute)", errors);
    }

    private static void rejectUnknownPrefixed(JsonNode node, Set<String> allowed,
                                              String prefix, List<String> errors) {
        if (node == null || !node.isObject()) return;
        node.fieldNames().forEachRemaining(name -> {
            if (!allowed.contains(name)) {
                errors.add("فیلد ناشناخته " + prefix + name + " مجاز نیست.");
            }
        });
    }

    private static boolean containsControl(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isISOControl(c)) return true;
        }
        return false;
    }
}
