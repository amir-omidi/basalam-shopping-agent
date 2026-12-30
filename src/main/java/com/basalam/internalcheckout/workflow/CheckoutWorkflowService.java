package com.basalam.internalcheckout.workflow;

import com.basalam.internalcheckout.config.CheckoutEndpointRegistry;
import com.basalam.internalcheckout.config.CheckoutOperationCatalog;
import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutExecutionMode;
import com.basalam.internalcheckout.domain.CheckoutExecutionResult;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.internalcheckout.domain.CheckoutValidationException;
import com.basalam.internalcheckout.service.CheckoutService;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Backend-owned, in-memory purchase investigation workflow. A session is only created when the
 * frontend purchase button explicitly calls the workflow start endpoint. Each advance call
 * executes exactly one investigation stage using the existing CheckoutService builders,
 * mock gateway and safety policy. No database, live credentials or state-changing execution is used.
 */
public final class CheckoutWorkflowService {
    public static final String TITLE = "روند بررسی خرید";
    public static final String SUBTITLE =
            "در حال بررسی مسیر ثبت سفارش و آماده‌سازی درخواست‌های خرید...";
    public static final String FINAL_TITLE = "بررسی مسیر خرید به پایان رسید";
    public static final String FINAL_MESSAGE =
            "زیرساخت ساخت درخواست‌ها و بررسی مسیر خرید پیاده‌سازی شده است؛ اما تکمیل خرید واقعی همچنان به تأیید چند مرحله از APIهای داخلی باسلام نیاز دارد.";
    private static final int MAX_SESSIONS = 100;
    private static final long FALLBACK_DEMO_AMOUNT = 100_000L;
    private static final Pattern SLASH_PRODUCT_ID = Pattern.compile("/product/(\\d+)");
    private static final Pattern TRAILING_DIGITS = Pattern.compile("(\\d+)$");
    private static final Set<String> PRODUCT_FIELDS = Set.of(
            "id", "productId", "name", "quantity", "variationId", "price", "priceLabel",
            "description", "sellerName", "productUrl", "imageUrl");
    private static final List<StageBlueprint> BLUEPRINTS = List.of(
            new StageBlueprint("product_analysis", "تحلیل محصول انتخاب‌شده",
                    "استخراج شناسه‌ها و مقدارهای لازم برای ساخت درخواست‌ها"),
            new StageBlueprint("basket_request", "آماده‌سازی درخواست سبد خرید",
                    "شناسایی endpoint داخلی و ساخت JSON افزودن محصول به سبد"),
            new StageBlueprint("shipping_address", "بررسی ارسال، آدرس و روش تحویل",
                    "بررسی ساختار محاسبه هزینه ارسال و انتخاب روش تحویل"),
            new StageBlueprint("factor_request", "بررسی ساختار Factor",
                    "بازسازی مسیر ایجاد Factor و افزودن آیتم‌های سفارش"),
            new StageBlueprint("payable_invoice", "بررسی Invoice قابل پرداخت",
                    "کشف endpointهای Invoice و driverهای پرداخت"),
            new StageBlueprint("wallet_payment", "آماده‌سازی درخواست پرداخت کیف پول",
                    "بازسازی payload پرداخت داخلی و آزمایش Mock آن"),
            new StageBlueprint("order_verification", "بررسی امکان تأیید سفارش",
                    "کشف endpointهای رسمی بررسی سفارش مشتری")
    );

    private final CheckoutService checkoutService;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    public CheckoutWorkflowService(CheckoutService checkoutService) {
        this.checkoutService = checkoutService;
    }

    public Map<String, Object> start(JsonNode requestBody) {
        if (requestBody == null || !requestBody.isObject()) {
            throw new CheckoutValidationException("درخواست شروع بررسی خرید معتبر نیست.",
                    List.of("بدنهٔ درخواست باید JSON object شامل فیلد product باشد."));
        }
        List<String> errors = new ArrayList<>();
        requestBody.fieldNames().forEachRemaining(name -> {
            if (!"product".equals(name)) {
                errors.add("فیلد ناشناخته در بدنهٔ شروع بررسی خرید: " + name);
            }
        });
        JsonNode productNode = requestBody.get("product");
        if (productNode == null || !productNode.isObject()) {
            errors.add("فیلد «product» باید JSON object باشد.");
        }
        ProductInfo product = errors.isEmpty() ? parseProduct(productNode, errors) : null;
        if (!errors.isEmpty() || product == null) {
            throw new CheckoutValidationException("اطلاعات محصول انتخاب‌شده معتبر نیست.", errors);
        }

        evictOldSessionsIfNeeded();
        String sessionId = "wf_" + UUID.randomUUID().toString().replace("-", "");
        Session session = new Session(sessionId, product);
        session.runNextStage();
        sessions.put(sessionId, session);
        return session.view();
    }

    public Map<String, Object> get(String sessionId) {
        Session session = requireSession(sessionId);
        synchronized (session) {
            return session.view();
        }
    }

    public Map<String, Object> advance(String sessionId) {
        Session session = requireSession(sessionId);
        synchronized (session) {
            return session.advance();
        }
    }

    private Session requireSession(String sessionId) {
        if (sessionId == null || !sessionId.matches("[A-Za-z0-9_-]{6,80}")) {
            throw new CheckoutWorkflowSessionNotFoundException(String.valueOf(sessionId));
        }
        Session session = sessions.get(sessionId);
        if (session == null) {
            throw new CheckoutWorkflowSessionNotFoundException(sessionId);
        }
        return session;
    }

    private void evictOldSessionsIfNeeded() {
        if (sessions.size() < MAX_SESSIONS) return;
        sessions.values().stream()
                .min(Comparator.comparingLong(s -> s.createdAt))
                .ifPresent(oldest -> sessions.remove(oldest.id));
    }

    // ---------------------------------------------------------------------
    // Selected product validation and analysis
    // ---------------------------------------------------------------------

    private ProductInfo parseProduct(JsonNode node, List<String> errors) {
        node.fieldNames().forEachRemaining(name -> {
            if (!PRODUCT_FIELDS.contains(name)) {
                errors.add("فیلد ناشناخته در اطلاعات محصول: " + name);
            }
        });

        String originalId = readOptionalString(node, "id", 120, errors);
        String name = readRequiredString(node, "name", 300, errors);
        String priceLabel = readOptionalString(node, "priceLabel", 120, errors);
        String sellerName = readOptionalString(node, "sellerName", 200, errors);
        String description = readOptionalString(node, "description", 2000, errors);
        String productUrl = readOptionalString(node, "productUrl", 1000, errors);
        String imageUrl = readOptionalString(node, "imageUrl", 1000, errors);

        long quantity = readOptionalPositiveInt(node, "quantity", 1L, 100L, errors);
        Long variationId = readOptionalPositiveNullableLong(node, "variationId", errors);
        Long explicitPrice = readOptionalNonNegativeLong(node, "price", 1_000_000_000_000L, errors);
        Long productId = resolveProductId(node, originalId, productUrl, errors);
        Long price = explicitPrice != null && explicitPrice > 0
                ? explicitPrice
                : parsePriceLabel(priceLabel);
        String priceSource;
        List<String> notes = new ArrayList<>();
        long effectivePrice;
        if (price != null && price > 0) {
            effectivePrice = price;
            priceSource = explicitPrice != null && explicitPrice > 0 ? "product.price" : "priceLabel";
            if (!"product.price".equals(priceSource)) {
                notes.add("مبلغ قابل استفاده برای ساخت درخواست از برچسب قیمت محصول استخراج شد.");
            }
        } else {
            price = null;
            effectivePrice = FALLBACK_DEMO_AMOUNT;
            priceSource = "synthetic_investigation_fallback";
            notes.add("قیمت محصول در دسترس نبود؛ مبلغ نمونهٔ ۱۰۰٬۰۰۰ تومان فقط برای ساخت ساختار درخواست استفاده شد.");
        }
        if (variationId == null) {
            notes.add("تنوعی برای این محصول تعیین نشده است؛ مقدار variationId برابر null در درخواست سبد قرار می‌گیرد.");
        }
        if (productId == null || name == null || !errors.isEmpty()) {
            return null;
        }
        return new ProductInfo(productId, originalId, name, quantity, variationId, price, priceLabel,
                priceSource, effectivePrice, sellerName, description, productUrl, imageUrl, List.copyOf(notes));
    }

    private Long resolveProductId(JsonNode node, String originalId, String productUrl, List<String> errors) {
        Long explicit = readOptionalPositiveNullableLong(node, "productId", errors);
        Long fromUrl = extractProductIdFromUrl(productUrl);
        Long fromOriginalId = extractTrailingDigits(originalId);
        Long resolved = explicit != null ? explicit : fromUrl != null ? fromUrl : fromOriginalId;
        if (resolved == null || resolved <= 0) {
            errors.add("شناسهٔ عددی محصول از فیلد productId، id یا لینک محصول قابل تشخیص نیست.");
            return null;
        }
        if (fromUrl != null && fromUrl > 0 && !fromUrl.equals(resolved)) {
            errors.add("شناسهٔ محصول با شناسهٔ موجود در لینک محصول همخوانی ندارد.");
            return null;
        }
        if (fromOriginalId != null && fromOriginalId > 0 && !fromOriginalId.equals(resolved)) {
            errors.add("شناسهٔ محصول با شناسهٔ عددی فیلد id همخوانی ندارد.");
            return null;
        }
        return resolved;
    }

    private static Long extractProductIdFromUrl(String url) {
        if (url == null) return null;
        Matcher matcher = SLASH_PRODUCT_ID.matcher(url);
        Long last = null;
        while (matcher.find()) {
            last = parseLongSafely(matcher.group(1));
        }
        return last;
    }

    private static Long extractTrailingDigits(String value) {
        if (value == null) return null;
        Matcher matcher = TRAILING_DIGITS.matcher(value.trim());
        return matcher.find() ? parseLongSafely(matcher.group(1)) : null;
    }

    private static Long parseLongSafely(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long parsePriceLabel(String priceLabel) {
        if (priceLabel == null || priceLabel.isBlank()) return null;
        StringBuilder normalized = new StringBuilder();
        for (int i = 0; i < priceLabel.length(); i++) {
            char c = priceLabel.charAt(i);
            if (c >= '۰' && c <= '۹') normalized.append((char) ('0' + (c - '۰')));
            else if (c >= '٠' && c <= '٩') normalized.append((char) ('0' + (c - '٠')));
            else normalized.append(c);
        }
        String cleaned = normalized.toString().replace("٬", "").replace(",", "").replace("،", "");
        Matcher matcher = Pattern.compile("\\d+").matcher(cleaned);
        if (!matcher.find()) return null;
        Long value = parseLongSafely(matcher.group());
        return value != null && value > 0 ? value : null;
    }

    private static String readRequiredString(JsonNode node, String field, int maxLength, List<String> errors) {
        String value = readOptionalString(node, field, maxLength, errors);
        if (value == null || value.isBlank()) {
            errors.add("فیلد اجباری «" + field + "» باید متن غیرخالی باشد.");
            return null;
        }
        return value;
    }

    private static String readOptionalString(JsonNode node, String field, int maxLength, List<String> errors) {
        if (node == null || !node.has(field) || node.get(field).isNull()) return null;
        JsonNode valueNode = node.get(field);
        if (!valueNode.isTextual()) {
            errors.add("فیلد «" + field + "» باید متن باشد.");
            return null;
        }
        String value = valueNode.asText().trim();
        if (value.isEmpty()) return null;
        if (value.length() > maxLength) {
            errors.add("طول فیلد «" + field + "» بیش از حد مجاز است.");
            return null;
        }
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) {
                errors.add("فیلد «" + field + "» شامل کاراکتر غیرمجاز است.");
                return null;
            }
        }
        return value;
    }

    private static long readOptionalPositiveInt(JsonNode node, String field, long fallback,
                                                long maxValue, List<String> errors) {
        if (node == null || !node.has(field) || node.get(field).isNull()) return fallback;
        JsonNode value = node.get(field);
        if (!value.isIntegralNumber() || value.asLong() <= 0 || value.asLong() > maxValue) {
            errors.add("فیلد «" + field + "» باید عدد صحیح مثبت تا " + maxValue + " باشد.");
            return fallback;
        }
        return value.asLong();
    }

    private static Long readOptionalPositiveNullableLong(JsonNode node, String field, List<String> errors) {
        if (node == null || !node.has(field) || node.get(field).isNull()) return null;
        JsonNode value = node.get(field);
        if (!value.isIntegralNumber() || value.asLong() <= 0) {
            errors.add("فیلد «" + field + "» باید عدد صحیح مثبت یا null باشد.");
            return null;
        }
        return value.asLong();
    }

    private static Long readOptionalNonNegativeLong(JsonNode node, String field, long maxValue,
                                                    List<String> errors) {
        if (node == null || !node.has(field) || node.get(field).isNull()) return null;
        JsonNode value = node.get(field);
        if (!value.isIntegralNumber() || value.asLong() < 0 || value.asLong() > maxValue) {
            errors.add("فیلد «" + field + "» باید عدد صحیح نامنفی باشد.");
            return null;
        }
        return value.asLong();
    }

    // ---------------------------------------------------------------------
    // Stage construction
    // ---------------------------------------------------------------------

    private final class Session {
        private final String id;
        private final ProductInfo product;
        private final long createdAt = System.currentTimeMillis();
        private final List<Map<String, Object>> stages = new ArrayList<>();
        private int nextStage = 0;
        private Map<String, Object> summary;

        private Session(String id, ProductInfo product) {
            this.id = id;
            this.product = product;
            for (int i = 0; i < BLUEPRINTS.size(); i++) {
                StageBlueprint blueprint = BLUEPRINTS.get(i);
                Map<String, Object> pending = new LinkedHashMap<>();
                pending.put("id", blueprint.id);
                pending.put("order", i + 1);
                pending.put("title", blueprint.title);
                pending.put("subtitle", blueprint.subtitle);
                pending.put("status", "pending");
                pending.put("eventMessage", "");
                pending.put("explanation", "");
                pending.put("operations", List.of());
                pending.put("limitations", List.of());
                pending.put("unresolvedNotice", null);
                pending.put("technicalDetails", Map.of());
                stages.add(pending);
            }
        }

        private Map<String, Object> advance() {
            if (nextStage < BLUEPRINTS.size()) {
                runNextStage();
            }
            return view();
        }

        private void runNextStage() {
            if (nextStage >= BLUEPRINTS.size()) return;
            StageBlueprint blueprint = BLUEPRINTS.get(nextStage);
            Map<String, Object> built = switch (blueprint.id) {
                case "product_analysis" -> productAnalysisStage(nextStage + 1, product);
                case "basket_request" -> basketStage(nextStage + 1, product);
                case "shipping_address" -> shippingStage(nextStage + 1, product);
                case "factor_request" -> factorStage(nextStage + 1, product);
                case "payable_invoice" -> invoiceStage(nextStage + 1, product);
                case "wallet_payment" -> paymentStage(nextStage + 1, product);
                case "order_verification" -> verificationStage(nextStage + 1, product);
                default -> throw new IllegalStateException("Unknown workflow stage: " + blueprint.id);
            };
            stages.set(nextStage, built);
            nextStage++;
            if (nextStage == BLUEPRINTS.size()) {
                summary = buildSummary(stages);
            }
        }

        private Map<String, Object> view() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("sessionId", id);
            out.put("workflow", "purchase-investigation");
            out.put("title", TITLE);
            out.put("subtitle", SUBTITLE);
            out.put("status", summary != null ? "completed" : "in_progress");
            out.put("completed", summary != null);
            out.put("totalStages", BLUEPRINTS.size());
            out.put("completedStages", nextStage);
            out.put("nextStageId", nextStage < stages.size() ? BLUEPRINTS.get(nextStage).id : null);
            out.put("product", productView(product));
            out.put("stages", List.copyOf(stages));
            out.put("summary", summary);
            return out;
        }
    }

    private Map<String, Object> productAnalysisStage(int order, ProductInfo product) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("productId", product.productId());
        details.put("quantity", product.quantity());
        details.put("variationId", product.variationId());
        details.put("priceUsedForRequests", product.effectivePrice());
        details.put("priceSource", product.priceSource());
        details.put("analysisNotes", product.analysisNotes());
        return stage("product_analysis", order,
                "تحلیل محصول انتخاب‌شده",
                "استخراج شناسه‌ها و مقدارهای لازم برای ساخت درخواست‌ها",
                "completed",
                "اطلاعات محصول انتخاب‌شده دریافت شد.",
                "محصول انتخاب‌شده برای ساخت درخواست‌های خرید تحلیل شد و مقدارهای عددی لازم برای مراحل بعد آماده شد.",
                List.of(), List.of(), null, details);
    }

    private Map<String, Object> basketStage(int order, ProductInfo product) {
        ObjectNode input = Json.MAPPER.createObjectNode();
        input.put("productId", product.productId());
        input.put("quantity", product.quantity());
        if (product.variationId() == null) input.putNull("variationId");
        else input.put("variationId", product.variationId());
        input.put("light", false);

        Map<String, Object> basket = operationCard(
                "basket_add_item", "ساخت درخواست افزودن محصول به سبد", "internal.basket.add-item",
                input, true, false,
                "درخواست افزودن محصول به سبد خرید ساخته شد و در محیط شبیه‌سازی (Mock) آزمایش شد؛ سبد واقعی باسلام تغییر نکرد.");
        return stage("basket_request", order,
                "آماده‌سازی درخواست سبد خرید",
                "شناسایی endpoint داخلی و ساخت JSON افزودن محصول به سبد",
                "completed",
                "درخواست افزودن محصول به سبد خرید ساخته شد.",
                "Endpoint داخلی سبد خرید شناسایی شد. ساختار پارامترهای productId، quantity و variationId توسط builder بک‌اند آماده شد؛ اجرای واقعی تغییر وضعیت سبد خرید غیرفعال است و فقط Mock اجرا شد.",
                List.of(basket),
                List.of("هیچ درخواست شبکه‌ای به باسلام ارسال نشد؛ نتیجهٔ Mock به معنی تغییر واقعی سبد خرید نیست."),
                null, Map.of());
    }

    private Map<String, Object> shippingStage(int order, ProductInfo product) {
        List<Map<String, Object>> operations = new ArrayList<>();
        operations.add(operationCard(
                "shipping_rates_read", "خواندن نرخ‌های ارسال", "internal.shipping.rates.read",
                Json.MAPPER.createObjectNode(), true, false,
                "ساختار درخواست محاسبه هزینه ارسال آماده شد و در محیط Mock آزمایش شد؛ اجرای واقعی تغییر وضعیت غیرفعال است."));
        operations.add(operationCard(
                "shipping_rates_select", "انتخاب نرخ ارسال", "internal.shipping.rates.select",
                CheckoutOperationCatalog.sampleInput("internal.shipping.rates.select").deepCopy(), false, false,
                "درخواست آماده است، اما شناسهٔ نرخ ارسال واقعی در اختیار نیست و این بدنهٔ نمونه فقط ساختار را نشان می‌دهد؛ اجرای واقعی به دلیل محدودیت ایمنی غیرفعال است."));
        operations.add(operationCard(
                "address_select", "انتخاب آدرس سبد", "internal.address.select",
                CheckoutOperationCatalog.sampleInput("internal.address.select").deepCopy(), false, false,
                "درخواست انتخاب آدرس با شناسهٔ نمونه ساخته شد؛ آدرس واقعی خریدار در اختیار نیست و اجرای واقعی غیرفعال است."));
        operations.add(operationCard(
                "delivery_select", "انتخاب روش تحویل", "internal.delivery.select",
                CheckoutOperationCatalog.sampleInput("internal.delivery.select").deepCopy(), false, false,
                "درخواست انتخاب روش تحویل ساخته شد؛ مقدار نمونهٔ روش تحویل فقط برای نمایش ساختار است و اجرای واقعی غیرفعال است."));
        return stage("shipping_address", order,
                "بررسی ارسال، آدرس و روش تحویل",
                "بررسی ساختار محاسبه هزینه ارسال و انتخاب روش تحویل",
                "completed",
                "ساختار محاسبه هزینه ارسال و انتخاب روش تحویل بررسی شد.",
                "Endpointهای نرخ ارسال، آدرس و روش تحویل شناسایی شدند. خواندن نرخ‌های ارسال در Mock آزمایش شد؛ درخواست‌های وابسته به شناسه‌های حساب فقط پیش‌نمایش ساختار هستند.",
                operations,
                List.of("شناسه‌های واقعی آدرس و نرخ ارسال در اختیار نیست؛ مقادیر نمونهٔ بک‌اند فقط ساختار درخواست را نمایش می‌دهند.",
                        "شکل دقیق بدنهٔ انتخاب نرخ ارسال در منبع قطعی نیست و UNVERIFIED است."),
                null, Map.of());
    }

    private Map<String, Object> factorStage(int order, ProductInfo product) {
        List<Map<String, Object>> operations = new ArrayList<>();
        operations.add(operationCard(
                "factor_create", "ساخت Factor", "internal.factor.create",
                CheckoutOperationCatalog.sampleInput("internal.factor.create").deepCopy(), false, false,
                "ساختار درخواست ساخت Factor با شناسه‌های نمونه آماده شد؛ Factor واقعی ایجاد نشد و اجرای واقعی غیرفعال است."));

        ObjectNode addItems = Json.MAPPER.createObjectNode();
        long syntheticFactorId = CheckoutOperationCatalog.sampleInput("internal.factor.add-items")
                .path("factorId").asLong(9001L);
        addItems.put("factorId", syntheticFactorId);
        addItems.put("type", "default");
        ArrayNode items = addItems.putArray("items");
        ObjectNode item = items.addObject();
        item.put("quantity", product.quantity());
        item.put("product_id", product.productId());
        if (product.variationId() == null) item.putNull("variation_id");
        else item.put("variation_id", product.variationId());
        operations.add(operationCard(
                "factor_add_items", "افزودن آیتم‌های Factor", "internal.factor.add-items",
                addItems, false, false,
                "درخواست افزودن آیتم‌های Factor با فیلدهای snake_case و محصول انتخاب‌شده ساخته شد؛ شناسهٔ Factor نمونه است و اجرای واقعی غیرفعال است."));

        return stage("factor_request", order,
                "بررسی ساختار Factor",
                "بازسازی مسیر ایجاد Factor و افزودن آیتم‌های سفارش",
                "completed",
                "مسیر ایجاد Factor و افزودن آیتم‌های سفارش شناسایی شده است.",
                "Endpointهای ساخت Factor و افزودن اقلام با ساختار snake_case بازسازی شدند. Factor یک موجودیت جداست و ساخت آن به‌طور خودکار به Invoice قابل پرداخت تبدیل نمی‌شود.",
                operations,
                List.of("شناسهٔ واقعی کاربر، فروشنده و Factor در اختیار نیست؛ مقادیر نمونه فقط برای ساخت ساختار درخواست استفاده شده‌اند.",
                        "Factor واقعی ایجاد نشد و اجرای واقعی تغییر وضعیت غیرفعال است."),
                "Factor یک موجودیت جداست و به‌طور خودکار معادل Invoice قابل پرداخت نیست؛ تبدیل قطعی آن هنوز تأیید نشده است.",
                Map.of());
    }

    private Map<String, Object> invoiceStage(int order, ProductInfo product) {
        List<Map<String, Object>> operations = new ArrayList<>();
        operations.add(operationCard(
                "invoice_payable", "خواندن Invoiceهای قابل پرداخت", "internal.invoice.payable",
                CheckoutOperationCatalog.sampleInput("internal.invoice.payable").deepCopy(), true, false,
                "Endpoint خواندن Invoiceهای قابل پرداخت شناسایی شد و درخواست آن در محیط Mock آزمایش شد؛ این عملیات فقط خواندن است."));
        operations.add(operationCard(
                "invoice_unpaid", "خواندن Invoiceهای پرداخت‌نشده", "internal.invoice.unpaid",
                CheckoutOperationCatalog.sampleInput("internal.invoice.unpaid").deepCopy(), false, false,
                "درخواست آماده است، اما اجرای واقعی این عملیات در این سناریو انجام نشد؛ ساختار query فقط به‌صورت پیش‌نمایش نمایش داده می‌شود."));
        operations.add(operationCard(
                "invoice_get", "خواندن جزئیات Invoice", "internal.invoice.get",
                CheckoutOperationCatalog.sampleInput("internal.invoice.get").deepCopy(), false, false,
                "درخواست جزئیات Invoice با شناسهٔ نمونه ساخته شد؛ شناسهٔ Invoice واقعی در اختیار نیست و اجرای واقعی انجام نشد."));
        operations.add(operationCard(
                "invoice_payment_drivers", "کشف driverهای پرداخت", "internal.invoice.payment-drivers",
                CheckoutOperationCatalog.sampleInput("internal.invoice.payment-drivers").deepCopy(), false, false,
                "ساختار درخواست کشف driverهای پرداخت ساخته شد؛ واجد شرایط بودن driverها برای حساب واقعی UNVERIFIED است و اجرای واقعی انجام نشد."));

        return stage("payable_invoice", order,
                "بررسی Invoice قابل پرداخت",
                "کشف endpointهای Invoice و driverهای پرداخت",
                "completed",
                "مسیرهای Invoice و کشف driverهای پرداخت شناسایی شده‌اند.",
                "Endpointهای خواندن فهرست و جزئیات Invoice، فهرست پرداخت‌نشده‌ها و کشف driverهای پرداخت شناسایی شدند. هیچ endpoint ساخت Invoice از سبد یا Factor در تحقیقات مشاهده نشد.",
                operations,
                List.of("هیچ endpoint ساخت Invoice یا گذار قطعی از سبد/Factor به Invoice قابل پرداخت مشاهده نشده است.",
                        "شکل دقیق پاسخ سرور برای این endpointها UNVERIFIED است."),
                "مسیرهای Factor و Invoice شناسایی شده‌اند، اما تبدیل قطعی Factor یا سبد خرید به فاکتور قابل پرداخت هنوز تأیید نشده است.",
                Map.of());
    }

    private Map<String, Object> paymentStage(int order, ProductInfo product) {
        long syntheticInvoiceId = CheckoutOperationCatalog.sampleInput("internal.invoice.payment")
                .path("invoiceId").asLong(7002L);

        ObjectNode walletInput = Json.MAPPER.createObjectNode();
        walletInput.put("invoiceId", syntheticInvoiceId);
        walletInput.put("payableAmount", product.effectivePrice());
        walletInput.put("amount", product.effectivePrice());
        walletInput.put("paymentType", "wallet");
        ObjectNode fee = walletInput.putObject("serviceFee");
        fee.put("applied", false);
        fee.put("amount", 0);
        walletInput.put("surface", "web");

        Map<String, Object> wallet = operationCard(
                "invoice_payment_wallet", "ساخت درخواست پرداخت با کیف پول", "internal.invoice.payment",
                walletInput, true, true,
                "ساختار درخواست پرداخت با کیف پول از کدهای سمت کاربر باسلام استخراج و بازسازی شده است. درخواست در محیط شبیه‌سازی (Mock) آزمایش شد؛ پرداخت واقعی انجام نشد و کیف پول واقعی کسر نشد.");

        long walletPart = product.effectivePrice() > 1 ? product.effectivePrice() / 2 : 0L;
        ObjectNode mixedInput = walletInput.deepCopy();
        mixedInput.put("amount", walletPart);
        Map<String, Object> mixed = operationCard(
                "invoice_payment_mixed", "نمونهٔ ترکیبی کیف پول + پرداخت آنلاین", "internal.invoice.payment",
                mixedInput, false, true,
                "شاخهٔ کیف پول جزئی همراه با onlinePayment با همان builder بک‌اند ساخته شد؛ این کارت فقط پیش‌نمایش است و هیچ پرداختی را اجرا نکرده است.");

        return stage("wallet_payment", order,
                "آماده‌سازی درخواست پرداخت کیف پول",
                "بازسازی payload پرداخت داخلی و آزمایش Mock آن",
                "completed",
                "ساختار درخواست پرداخت کیف پول ساخته و در محیط Mock آزمایش شد.",
                "بدنهٔ پرداخت کیف پول توسط Builder بک‌اند تولید شد. در wrapper پرداخت Invoice داخلی، invoiceId از بدنه حذف و در مسیر endpoint قرار می‌گیرد؛ اجرای واقعی پرداخت با LIVE_EXECUTION_DISABLED مسدود است.",
                List.of(wallet, mixed),
                List.of("ساختار درخواست پرداخت با کیف پول از کدهای سمت کاربر باسلام استخراج و بازسازی شده است.",
                        "پرداخت واقعی انجام نشده و کیف پول واقعی کسر نشده است؛ نتیجهٔ Mock به معنی پرداخت موفق نیست.",
                        "شناسهٔ Invoice نمونه و مبلغ محصول برای ساخت درخواست استفاده شده‌اند و تأیید واقعی ندارند."),
                null,
                Map.of("syntheticInvoiceId", syntheticInvoiceId,
                        "effectivePayableAmount", product.effectivePrice(),
                        "realPaymentVerified", false));
    }

    private Map<String, Object> verificationStage(int order, ProductInfo product) {
        List<Map<String, Object>> operations = new ArrayList<>();
        operations.add(operationCard(
                "customer_orders_list", "خواندن فهرست سفارش‌های مشتری", "official.customer-orders.list",
                CheckoutOperationCatalog.sampleInput("official.customer-orders.list").deepCopy(), false, false,
                "Endpoint رسمی بررسی سفارش‌ها شناسایی شد؛ چون خرید واقعی کامل نشده، سفارش واقعی برای تأیید وجود ندارد و فقط پیش‌نمایش ساختار نمایش داده می‌شود."));
        operations.add(operationCard(
                "customer_orders_get", "خواندن جزئیات سفارش مشتری", "official.customer-orders.get",
                CheckoutOperationCatalog.sampleInput("official.customer-orders.get").deepCopy(), false, false,
                "ساختار مسیر جزئیات سفارش با شناسهٔ نمونه ساخته شد؛ سفارش واقعی ایجاد نشده و تأیید واقعی ممکن نیست."));
        return stage("order_verification", order,
                "بررسی امکان تأیید سفارش",
                "کشف endpointهای رسمی بررسی سفارش مشتری",
                "unverified",
                "Endpointهای بررسی سفارش مشتری شناسایی شدند، اما سفارش واقعی برای تأیید وجود ندارد.",
                "این Endpointهای رسمی می‌توانند برای بررسی سفارش‌های نهایی استفاده شوند؛ چون هیچ خرید واقعی کامل نشده است، سفارش واقعی ایجاد یا تأیید نشد.",
                operations,
                List.of("سفارش واقعی ایجاد نشده و اتصال Invoice/Factor به سفارش مشتری UNVERIFIED است."),
                "ایجاد سفارش مشتری و اتصال شناسه‌ها به پرداخت هنوز تأیید نشده است.",
                Map.of());
    }

    private Map<String, Object> operationCard(String key, String operationName, String operationId,
                                              JsonNode input, boolean mockExecute, boolean financialOperation,
                                              String executionNote) {
        CheckoutEndpoint endpoint = CheckoutEndpointRegistry.require(operationId);
        CheckoutRequestPreview preview;
        CheckoutExecutionResult result = null;
        if (mockExecute) {
            result = checkoutService.execute(operationId, CheckoutExecutionMode.MOCK, input, "success");
            preview = result.request();
        } else {
            preview = checkoutService.preview(operationId, input);
        }
        if (preview == null) {
            throw new IllegalStateException("Workflow operation did not produce a request preview: " + operationId);
        }

        Map<String, Object> card = new LinkedHashMap<>();
        card.put("key", key);
        card.put("operationName", operationName);
        card.put("operationId", operationId);
        card.put("method", preview.method());
        card.put("baseUrl", preview.baseUrl());
        card.put("path", preview.resolvedPath());
        card.put("registeredPath", endpoint.path());
        card.put("url", preview.url());
        card.put("preview", preview);
        card.put("result", result);
        card.put("executionMode", mockExecute ? "mock" : "preview_only");
        card.put("executionStatus", result != null ? result.status() : "PREVIEW_ONLY");
        card.put("executionNote", executionNote);
        card.put("evidence", preview.evidence().label());
        card.put("builderStatus", endpoint.implementationStatus());
        card.put("testStatus", endpoint.testStatus());
        card.put("sideEffect", preview.sideEffect());
        card.put("liveExecutionAllowed", preview.liveReadOnlyAllowed());
        card.put("liveExecutionStatus", preview.liveReadOnlyAllowed()
                ? "LIVE_READ_ONLY_OPTIONAL"
                : "LIVE_EXECUTION_DISABLED");
        card.put("realBasalamExecution", false);
        card.put("financialOperation", financialOperation);
        if (financialOperation) {
            card.put("realPayment", "NOT_VERIFIED");
        }
        Set<String> limitations = new LinkedHashSet<>();
        if (result != null) {
            limitations.addAll(result.limitations());
        } else if (endpoint.limitation() != null && !endpoint.limitation().isBlank()) {
            limitations.add(endpoint.limitation());
        }
        if (preview.payloadUncertainty() != null && !preview.payloadUncertainty().isBlank()) {
            limitations.add(preview.payloadUncertainty());
        }
        card.put("limitations", List.copyOf(limitations));
        card.put("sourceReference", endpoint.sourceReference());
        return card;
    }

    private Map<String, Object> stage(String id, int order, String title, String subtitle,
                                      String status, String eventMessage, String explanation,
                                      List<Map<String, Object>> operations, List<String> limitations,
                                      String unresolvedNotice, Map<String, Object> technicalDetails) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("order", order);
        out.put("title", title);
        out.put("subtitle", subtitle);
        out.put("status", status);
        out.put("eventMessage", eventMessage);
        out.put("explanation", explanation);
        out.put("operations", List.copyOf(operations));
        out.put("limitations", List.copyOf(limitations));
        out.put("unresolvedNotice", unresolvedNotice);
        out.put("technicalDetails", technicalDetails == null ? Map.of() : technicalDetails);
        return out;
    }

    private Map<String, Object> productView(ProductInfo product) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", Long.toString(product.productId));
        out.put("productId", product.productId);
        out.put("sourceId", product.originalId);
        out.put("name", product.name);
        out.put("quantity", product.quantity());
        out.put("variationId", product.variationId());
        out.put("price", product.price());
        out.put("priceLabel", product.priceLabel);
        out.put("effectivePrice", product.effectivePrice());
        out.put("priceSource", product.priceSource());
        out.put("sellerName", product.sellerName);
        out.put("description", product.description);
        out.put("productUrl", product.productUrl);
        out.put("imageUrl", product.imageUrl);
        out.put("analysisNotes", product.analysisNotes());
        return out;
    }

    // ---------------------------------------------------------------------
    // Backend-computed final investigation summary
    // ---------------------------------------------------------------------

    private Map<String, Object> buildSummary(List<Map<String, Object>> stages) {
        List<Map<String, Object>> allOperations = new ArrayList<>();
        int completedStages = 0;
        int unverifiedStages = 0;
        for (Map<String, Object> stage : stages) {
            Object status = stage.get("status");
            if ("completed".equals(status)) completedStages++;
            if ("unverified".equals(status)) unverifiedStages++;
            Object operations = stage.get("operations");
            if (operations instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> cast = (Map<String, Object>) map;
                        allOperations.add(cast);
                    }
                }
            }
        }
        int mockExecutions = 0;
        int previewOnly = 0;
        int liveExecutions = 0;
        Set<String> endpoints = new LinkedHashSet<>();
        boolean basketPrepared = false;
        boolean shippingPrepared = false;
        boolean factorPrepared = false;
        boolean walletPayloadPrepared = false;
        boolean walletMockTested = false;
        boolean invoicePrepared = false;
        boolean verificationPrepared = false;
        for (Map<String, Object> op : allOperations) {
            String operationId = String.valueOf(op.get("operationId"));
            String key = String.valueOf(op.get("key"));
            endpoints.add(operationId);
            Object resultObj = op.get("result");
            String executionStatus = String.valueOf(op.get("executionStatus"));
            if (resultObj instanceof CheckoutExecutionResult result) {
                if ("MOCK_RESULT".equals(result.status())) mockExecutions++;
                if (result.status() != null && result.status().startsWith("LIVE_")) liveExecutions++;
            } else {
                previewOnly++;
            }
            if ("internal.basket.add-item".equals(operationId)) basketPrepared = true;
            if (operationId.startsWith("internal.shipping.") || operationId.startsWith("internal.address.")
                    || operationId.equals("internal.delivery.select")) shippingPrepared = true;
            if (operationId.startsWith("internal.factor.")) factorPrepared = true;
            if (operationId.startsWith("internal.invoice.") || operationId.startsWith("official.invoice.")) {
                invoicePrepared = true;
            }
            if ("invoice_payment_wallet".equals(key)) {
                walletPayloadPrepared = true;
                if ("MOCK_RESULT".equals(executionStatus)) walletMockTested = true;
            }
            if (operationId.startsWith("official.customer-orders.")) verificationPrepared = true;
        }

        List<String> achievements = new ArrayList<>();
        if (basketPrepared) {
            achievements.add("مسیر API داخلی سبد خرید شناسایی شد.");
            achievements.add("ساخت درخواست افزودن محصول به سبد پیاده‌سازی شد.");
        }
        if (shippingPrepared) achievements.add("مسیرهای ارسال و محاسبه هزینه شناسایی شدند.");
        if (factorPrepared) achievements.add("مسیر ایجاد Factor و آیتم‌های آن بازسازی شد.");
        if (walletPayloadPrepared) {
            achievements.add("ساختار درخواست پرداخت کیف پول استخراج و پیاده‌سازی شد.");
        }
        if (walletMockTested) {
            achievements.add("درخواست پرداخت با کیف پول در محیط Mock آزمایش شد.");
        }
        if (invoicePrepared || verificationPrepared) {
            achievements.add("مسیرهای بررسی فاکتور و سفارش نهایی شناسایی شدند.");
        }

        List<String> limitations = new ArrayList<>();
        if (basketPrepared) limitations.add("تغییر واقعی سبد خرید اجرا نشده است.");
        if (factorPrepared || invoicePrepared) {
            limitations.add("تبدیل Factor به Invoice قابل پرداخت هنوز تأیید نشده است.");
        }
        if (walletPayloadPrepared) limitations.add("پرداخت واقعی با کیف پول انجام نشده است.");
        if (verificationPrepared) limitations.add("ثبت سفارش واقعی و تسویه آن تأیید نشده است.");

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("stagesTotal", BLUEPRINTS.size());
        counts.put("stagesCompleted", completedStages);
        counts.put("stagesUnverified", unverifiedStages);
        counts.put("operationsPrepared", allOperations.size());
        counts.put("mockExecutions", mockExecutions);
        counts.put("previewOnlyOperations", previewOnly);
        counts.put("liveExecutions", liveExecutions);
        counts.put("realBasalamRequests", 0);
        counts.put("realBasketMutations", 0);
        counts.put("realPayments", 0);
        counts.put("endpointsReferenced", endpoints.size());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("title", FINAL_TITLE);
        out.put("achievements", List.copyOf(achievements));
        out.put("limitations", List.copyOf(limitations));
        out.put("finalMessage", FINAL_MESSAGE);
        out.put("counts", counts);
        out.put("evidence", "MOCK TESTED");
        out.put("realPurchaseCompleted", false);
        out.put("realPaymentConfirmed", false);
        out.put("unresolvedTransitions", List.of("factor_to_payable_invoice", "invoice_to_customer_order"));
        return out;
    }

    private record ProductInfo(long productId, String originalId, String name, long quantity,
                               Long variationId, Long price, String priceLabel, String priceSource,
                               long effectivePrice, String sellerName, String description,
                               String productUrl, String imageUrl, List<String> analysisNotes) {}

    private record StageBlueprint(String id, String title, String subtitle) {}
}
