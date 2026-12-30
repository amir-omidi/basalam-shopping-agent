package com.basalam.internalcheckout.service;

import com.basalam.internalcheckout.builder.CheckoutRequestBuilderRegistry;
import com.basalam.internalcheckout.config.CheckoutEndpointRegistry;
import com.basalam.internalcheckout.config.CheckoutOperationCatalog;
import com.basalam.internalcheckout.domain.CheckoutCapability;
import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutEvidence;
import com.basalam.internalcheckout.domain.CheckoutExecutionMode;
import com.basalam.internalcheckout.domain.CheckoutExecutionResult;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.internalcheckout.domain.CheckoutUnsupportedException;
import com.basalam.internalcheckout.domain.GatewayResponse;
import com.basalam.internalcheckout.gateway.CheckoutGateway;
import com.basalam.internalcheckout.gateway.InternalBasalamCheckoutGateway;
import com.basalam.internalcheckout.gateway.MockCheckoutGateway;
import com.basalam.internalcheckout.gateway.OfficialBasalamCheckoutGateway;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Backend source of truth for internal checkout metadata, capabilities, architecture, findings,
 * request previews, mock execution, and explicit live read-only execution eligibility.
 */
public final class CheckoutService {
    public static final String TITLE = "روند بررسی خرید";
    public static final String SUBTITLE = "در حال بررسی مسیر ثبت سفارش و آماده‌سازی درخواست‌های خرید...";

    private final CheckoutRequestBuilderRegistry builders = new CheckoutRequestBuilderRegistry();
    private final CheckoutResponseParser parser = new CheckoutResponseParser();
    private final CheckoutGateway mockGateway;
    private final CheckoutGateway internalGateway;
    private final CheckoutGateway officialGateway;

    public CheckoutService(CheckoutGateway mockGateway,
                           CheckoutGateway internalGateway,
                           CheckoutGateway officialGateway) {
        this.mockGateway = mockGateway;
        this.internalGateway = internalGateway;
        this.officialGateway = officialGateway;
    }

    public static CheckoutService production(com.basalam.config.AppConfig config,
                                              com.basalam.internalcheckout.config.CheckoutCredentials credentials) {
        return new CheckoutService(
                new MockCheckoutGateway(),
                new InternalBasalamCheckoutGateway(credentials),
                new OfficialBasalamCheckoutGateway(config == null ? "" : config.basalamToken));
    }

    public CheckoutRequestPreview preview(String operationId, JsonNode input) {
        return builders.preview(operationId, input);
    }

    public CheckoutExecutionResult execute(String operationId,
                                           CheckoutExecutionMode requestedMode,
                                           JsonNode input,
                                           String scenario) {
        CheckoutEndpoint endpoint = CheckoutEndpointRegistry.require(operationId);
        CheckoutExecutionMode mode = requestedMode == null ? CheckoutExecutionMode.MOCK : requestedMode;
        List<String> limitations = baseLimitations(endpoint);
        if (!endpoint.builderSupported()) {
            return new CheckoutExecutionResult(
                    operationId, mode.wireName(), "NOT_EXECUTED", CheckoutEvidence.BLOCKED.label(),
                    false, false, null, null, null, Map.of(), null, List.of(), false,
                    List.copyOf(limitations),
                    "UNSUPPORTED_OPERATION: قرارداد ورودی این عملیات بازسازی نشده و اجرا نمی‌شود.");
        }
        CheckoutRequestPreview preview = builders.preview(operationId, input);
        if (mode == CheckoutExecutionMode.LIVE_STATE_CHANGING) {
            return blocked(endpoint, preview, mode, limitations,
                    "LIVE_EXECUTION_DISABLED: اجرای تغییر وضعیت Basalam در این ماژول غیرفعال است و هیچ دور زدنی وجود ندارد.");
        }
        if (mode == CheckoutExecutionMode.LIVE_READ_ONLY && !endpoint.liveExecutionAllowed()) {
            String why = endpoint.stateChanging()
                    ? "این عملیات تغییر وضعیت است؛ LIVE_EXECUTION_DISABLED."
                    : "این عملیات اگرچه معنای خواندنی دارد، متد HTTP آن GET نیست و در live-read-only مسدود است؛ LIVE_EXECUTION_DISABLED.";
            return blocked(endpoint, preview, mode, limitations, "LIVE_EXECUTION_DISABLED: " + why);
        }
        CheckoutGateway gateway;
        if (mode == CheckoutExecutionMode.MOCK) {
            gateway = mockGateway;
        } else {
            gateway = endpoint.official() ? officialGateway : internalGateway;
        }
        GatewayResponse raw = gateway.execute(endpoint, preview, mode == CheckoutExecutionMode.MOCK ? scenario : null);
        return mapGatewayResponse(endpoint, preview, mode, raw, limitations);
    }

    private CheckoutExecutionResult blocked(CheckoutEndpoint endpoint, CheckoutRequestPreview preview,
                                            CheckoutExecutionMode mode, List<String> limitations, String message) {
        return new CheckoutExecutionResult(
                endpoint.id(), mode.wireName(), "LIVE_EXECUTION_DISABLED", CheckoutEvidence.BLOCKED.label(),
                false, false, null, null, preview, Map.of(), null, List.of(), false,
                List.copyOf(limitations), message);
    }

    private CheckoutExecutionResult mapGatewayResponse(CheckoutEndpoint endpoint,
                                                       CheckoutRequestPreview preview,
                                                       CheckoutExecutionMode mode,
                                                       GatewayResponse raw,
                                                       List<String> baseLimitations) {
        List<String> limitations = new ArrayList<>(baseLimitations);
        if (raw.skipped() || raw.missingCredentials()) {
            limitations.add("هیچ درخواست شبکه‌ای ارسال نشد؛ اعتبارنامهٔ زنده در محیط تنظیم نشده است.");
            return new CheckoutExecutionResult(
                    endpoint.id(), mode.wireName(), "SKIPPED_MISSING_CREDENTIALS", CheckoutEvidence.UNVERIFIED.label(),
                    false, false, null, null, preview, Map.of(), null, List.of(), false,
                    List.copyOf(limitations),
                    CheckoutRedactor.redactText(raw.errorMessage()));
        }
        if (raw.errorCode() != null) {
            String message = CheckoutRedactor.redactText(raw.errorMessage());
            if (mode == CheckoutExecutionMode.LIVE_READ_ONLY) {
                if ("LIVE_EXECUTION_DISABLED".equals(raw.errorCode())
                        || "URL_NOT_ALLOWED".equals(raw.errorCode())
                        || "WRONG_GATEWAY".equals(raw.errorCode())) {
                    return new CheckoutExecutionResult(
                            endpoint.id(), mode.wireName(), "LIVE_EXECUTION_DISABLED", CheckoutEvidence.BLOCKED.label(),
                            false, false, null, null, preview, Map.of(), null, List.of(), false,
                            List.copyOf(limitations), message);
                }
                Map<String, Object> parsedFailure = new LinkedHashMap<>();
                parsedFailure.put("structureStatus", "LIVE_ERROR");
                parsedFailure.put("errorCode", raw.errorCode());
                parsedFailure.put("message", message);
                return new CheckoutExecutionResult(
                        endpoint.id(), mode.wireName(), "LIVE_READ_ONLY_FAILED", CheckoutEvidence.UNVERIFIED.label(),
                        false, false, raw.httpStatus(), raw.contentType(), preview, parsedFailure, null,
                        List.of(), false, List.copyOf(limitations), message);
            }
            Map<String, Object> parsedFailure = new LinkedHashMap<>();
            parsedFailure.put("structureStatus", "MOCK_FAILURE");
            parsedFailure.put("errorCode", raw.errorCode());
            parsedFailure.put("message", message);
            return new CheckoutExecutionResult(
                    endpoint.id(), mode.wireName(), "MOCK_FAILURE", CheckoutEvidence.MOCK_TESTED.label(),
                    true, true, raw.httpStatus() == null ? 502 : raw.httpStatus(), "application/json",
                    preview, parsedFailure, null, List.of(), false, List.copyOf(limitations), message);
        }
        JsonNode safeBody = CheckoutRedactor.redact(raw.body());
        CheckoutResponseParser.ParsedResponse parsed = parser.parse(endpoint, safeBody);
        boolean live = mode == CheckoutExecutionMode.LIVE_READ_ONLY;
        boolean httpOk = raw.httpStatus() != null && raw.httpStatus() >= 200 && raw.httpStatus() < 300;
        if (!httpOk) {
            String message = "پاسخ " + (live ? "زنده" : "mock") + " با وضعیت HTTP " + raw.httpStatus() + " دریافت شد.";
            if (parsed.unknownStructure()) limitations.add("ساختار بدنهٔ خطا نیز ناشناخته است.");
            return new CheckoutExecutionResult(
                    endpoint.id(), mode.wireName(), live ? "LIVE_READ_ONLY_FAILED" : "MOCK_FAILURE",
                    live ? CheckoutEvidence.UNVERIFIED.label() : CheckoutEvidence.MOCK_TESTED.label(),
                    true, !live, raw.httpStatus(), raw.contentType(), preview, parsed.parsed(), safeBody,
                    parsed.unknownFields(), parsed.unknownStructure(), List.copyOf(limitations), message);
        }
        String status = live ? "LIVE_READ_ONLY_RESULT" : "MOCK_RESULT";
        String evidence = live ? CheckoutEvidence.LIVE_READ_ONLY_VERIFIED.label() : CheckoutEvidence.MOCK_TESTED.label();
        if (parsed.unknownStructure()) {
            limitations.add("ساختار پاسخ ناشناخته است و به فیلدهای دامنه نگاشت نشد.");
        } else if (!parsed.unknownFields().isEmpty()) {
            limitations.add("فیلدهای ناشناخته در پاسخ حفظ و گزارش شدند.");
        }
        String message = live
                ? (parsed.unknownStructure() ? parsed.message() : "LIVE READ-ONLY RESULT — فقط خواندن زنده اجرا شد؛ هیچ تغییر وضعیتی انجام نشد.")
                : (parsed.unknownStructure() ? parsed.message() : "MOCK RESULT — پاسخ شبیه‌سازی‌شدهٔ محلی؛ هیچ درخواست شبکه‌ای ارسال نشد.");
        return new CheckoutExecutionResult(
                endpoint.id(), mode.wireName(), status, evidence,
                true, !live, raw.httpStatus(), raw.contentType(), preview,
                parsed.parsed(), safeBody, parsed.unknownFields(), parsed.unknownStructure(),
                List.copyOf(limitations), message);
    }

    private List<String> baseLimitations(CheckoutEndpoint endpoint) {
        List<String> out = new ArrayList<>();
        if (endpoint.limitation() != null && !endpoint.limitation().isBlank()) out.add(endpoint.limitation());
        if (endpoint.stateChanging()) {
            out.add("اجرای واقعی تغییر وضعیت غیرفعال است؛ فقط mock برای آزمون قرارداد در دسترس است.");
        }
        if ("READ_SEMANTICS_POST_BLOCKED".equals(endpoint.sideEffect())) {
            out.add("معنای خواندنی دارد اما HTTP POST است؛ در live-read-only مسدود می‌شود.");
        }
        return out;
    }

    // ---------------------------------------------------------------------
    // Backend-owned metadata views
    // ---------------------------------------------------------------------

    public Map<String, Object> overview() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("module", "com.basalam.internalcheckout");
        out.put("title", TITLE);
        out.put("subtitle", SUBTITLE);
        out.put("version", "1.0.0");
        out.put("defaultExecutionMode", CheckoutExecutionMode.MOCK.wireName());
        out.put("modes", List.of(
                modeInfo("mock", "MOCK", "شبیه‌سازی محلی بدون هیچ درخواست شبکه‌ای؛ پیش‌فرض", true,
                        "برای همهٔ عملیات دارای builder و fixture پشتیبانی می‌شود."),
                modeInfo("live-read-only", "LIVE READ-ONLY", "فقط GETهای طبقه‌بندی‌شده مثبت؛ بدون اعتبارنامه skip می‌شود", true,
                        "در صورت نبود اعتبارنامه هیچ درخواست شبکه‌ای ارسال نمی‌شود."),
                modeInfo("live-state-changing", "LIVE STATE-CHANGING", "غیرفعال و مسدود", false,
                        "LIVE_EXECUTION_DISABLED: هیچ تغییر سبد، Factor، Invoice، پرداخت، کیف پول یا Spend Credit واقعی مجاز نیست.")
        ));
        out.put("counters", counters());
        out.put("categories", categoryCounts());
        out.put("evidenceLabels", evidenceLabels());
        out.put("safety", safetySummary());
        out.put("integration", integrationSummary());
        out.put("unresolvedCount", unresolvedTransitions().size());
        return out;
    }

    public Map<String, Object> endpointsView() {
        List<Map<String, Object>> endpoints = new ArrayList<>();
        for (CheckoutEndpoint endpoint : CheckoutEndpointRegistry.all()) {
            endpoints.add(endpointView(endpoint));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", endpoints.size());
        out.put("groups", categoryCounts());
        out.put("endpoints", endpoints);
        return out;
    }

    public Map<String, Object> capabilitiesView() {
        List<Map<String, Object>> capabilities = new ArrayList<>();
        for (CheckoutEndpoint endpoint : CheckoutEndpointRegistry.all()) {
            CheckoutCapability cap = new CheckoutCapability(
                    endpoint.id(), endpoint.category(), endpoint.stage(),
                    endpoint.builderSupported(), endpoint.mockSupported(),
                    endpoint.liveExecutionAllowed(), false,
                    endpoint.evidence().label(), endpoint.implementationStatus(), endpoint.testStatus(),
                    List.of(endpoint.limitation()));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("operation", cap.operation());
            row.put("category", cap.category());
            row.put("stage", cap.stage());
            row.put("method", endpoint.method());
            row.put("path", endpoint.path());
            row.put("baseUrl", endpoint.baseUrl());
            row.put("sideEffect", endpoint.sideEffect());
            row.put("builderSupported", cap.builderSupported());
            row.put("mockSupported", cap.mockSupported());
            row.put("liveReadOnlySupported", cap.liveReadOnlySupported());
            row.put("liveStateChangingSupported", false);
            row.put("evidence", cap.evidence());
            row.put("implementationStatus", cap.implementationStatus());
            row.put("testStatus", cap.testStatus());
            row.put("limitations", cap.limitations());
            row.put("executionEligibility", eligibility(endpoint));
            capabilities.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("defaultMode", "mock");
        out.put("liveStateChangingSupported", false);
        out.put("stateChangingPolicy", "LIVE_EXECUTION_DISABLED");
        out.put("readOnlyPolicy", "Only positively classified READ_ONLY GET endpoints are eligible for optional live-read-only execution.");
        out.put("unsupportedResultCode", "UNSUPPORTED_OPERATION");
        out.put("blockedResultCode", "LIVE_EXECUTION_DISABLED");
        out.put("counters", counters());
        out.put("capabilities", capabilities);
        out.put("supportedModes", List.of("mock", "live-read-only"));
        out.put("disabledModes", List.of("live-state-changing"));
        out.put("walletBranches", walletBranches());
        out.put("unsupportedOperations", CheckoutEndpointRegistry.all().stream()
                .filter(e -> !e.builderSupported()).map(CheckoutEndpoint::id).toList());
        return out;
    }

    public Map<String, Object> architectureView() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("title", "معماری تفکیک‌شدهٔ جریان خرید");
        out.put("disclaimer", "مراحل از روی شواهد منبع/مستندات جدا شده‌اند؛ هیچ گذار تأییدنشده‌ای به‌صورت خودکار اختراع نمی‌شود.");
        out.put("stages", List.of(
                stage("basket", "سبد خرید", "BASKET",
                        "خواندن سبد و اقلام، افزودن تکی/دسته‌ای و حذف قلم. رفتار سرور برای تکراری، موجودی و تنوع UNVERIFIED است.",
                        "SOURCE OBSERVATION", "MOCK TESTED",
                        List.of("internal.basket.read", "internal.basket.summary", "internal.basket.items",
                                "internal.basket.add-item", "internal.basket.add-batch", "internal.basket.delete-item",
                                "internal.basket.inactive-list", "internal.basket.inactive-restore",
                                "internal.basket.echo-update", "official.basket.read"),
                        List.of("official.basket.read"),
                        List.of("هیچ endpoint رسمی افزودن به سبد در snapshot محلی یافت نشد.",
                                "ادغام تکراری/موجودی/تنوع سمت سرور UNVERIFIED است.")),
                stage("shipping_address", "آدرس، ارسال و تحویل", "SHIPPING_ADDRESS",
                        "خواندن/انتخاب آدرس و روش تحویل و نرخ ارسال. بدنهٔ انتخاب نرخ ارسال منبع‌محور اما شکل دقیق آن UNVERIFIED است.",
                        "SOURCE OBSERVATION", "MOCK TESTED",
                        List.of("internal.address.read", "internal.address.select", "internal.address.delete",
                                "internal.address.create", "internal.address.update", "internal.delivery.select",
                                "internal.shipping.rates.read", "internal.shipping.rates.select"),
                        List.of("internal.address.read", "internal.shipping.rates.read"),
                        List.of("address.create/update builder ندارند تا قرارداد اختراع نشود.",
                                "شکل دقیق body انتخاب نرخ ارسال UNVERIFIED است.")),
                stage("factor", "Factor (جریان چت/فروشنده)", "FACTOR",
                        "ساخت Factor، افزودن اقلام با فیلدهای snake_case، خواندن جزئیات و پرداخت Factor. Factor یک موجودیت جداست و اثبات‌کنندهٔ ساخت Invoice قابل پرداخت نیست.",
                        "SOURCE OBSERVATION", "MOCK TESTED",
                        List.of("internal.factor.create", "internal.factor.add-items", "internal.factor.get",
                                "internal.factor.delete", "internal.factor.payment", "internal.factor.address.update",
                                "internal.factor.method"),
                        List.of("internal.factor.get"),
                        List.of("تبدیل Factor به Invoice قابل پرداخت UNVERIFIED است.",
                                "factor.order.id برابر Invoice id نیست؛ این برابری اثبات نشده است.")),
                stage("payable_invoice", "Invoice قابل پرداخت (موجودیت جدا)", "PAYABLE_INVOICE",
                        "خواندن فهرست/جزئیات Invoice موجود، کشف driverهای پرداخت و حذف Invoice. هیچ فراخوانی برای ساخت Invoice از سبد یا Factor در منبع دانلودشده یافت نشد.",
                        "SOURCE OBSERVATION + VERIFIED FACT (official schema only)", "MOCK TESTED",
                        List.of("internal.invoice.payable", "internal.invoice.unpaid", "internal.invoice.get",
                                "internal.invoice.payment-drivers", "internal.invoice.delete",
                                "official.invoice.payable", "official.invoice.unpaid"),
                        List.of("internal.invoice.payable", "internal.invoice.unpaid", "internal.invoice.get",
                                "internal.invoice.payment-drivers", "official.invoice.payable", "official.invoice.unpaid"),
                        List.of("ساخت Invoice و گذار به وضعیت payable UNVERIFIED / NOT_VERIFIED است.",
                                "schema پاسخ payable/unpaid رسمی در snapshot برابر {} است.")),
                stage("payment", "پرداخت (سه مسیر جدا)", "PAYMENT",
                        "پرداخت Invoice داخلی، پرداخت Factor داخلی، و پرداخت رسمی سه قرارداد متفاوت دارند. بدنهٔ wallet داخلی منبع‌محور و مستندنشده است؛ کلید wallet در pay_drivers رسمی UNVERIFIED است.",
                        "SOURCE OBSERVATION + VERIFIED FACT (official schema only)", "MOCK TESTED",
                        List.of("internal.invoice.payment", "internal.factor.payment",
                                "official.invoice.payment", "official.pay-methods",
                                "official.wallet.balance", "official.wallet.spend-credit"),
                        List.of("official.pay-methods"),
                        List.of("پرداخت واقعی، کسر کیف پول، تسویه و موفقیت UNVERIFIED است.",
                                "official.wallet.balance با HTTP POST در live-read-only مسدود است.",
                                "Spend Credit جایگزین پرداخت Invoice نیست و معنای marketplace فیلدهایش UNVERIFIED است.")),
                stage("verification", "تأیید سفارش مشتری", "VERIFICATION",
                        "خواندن سفارش‌های مشتری رسمی برای تأیید؛ ایجاد سفارش مشتری و اتصال Invoice/Factor به آن اثبات نشده است.",
                        "VERIFIED FACT (schema) + SOURCE OBSERVATION", "MOCK TESTED",
                        List.of("official.customer-orders.list", "official.customer-orders.get"),
                        List.of("official.customer-orders.list", "official.customer-orders.get"),
                        List.of("ایجاد سفارش مشتری پس از پرداخت و اتصال شناسه‌ها UNVERIFIED است."))
        ));
        out.put("unresolvedTransitions", unresolvedTransitions());
        out.put("distinctions", distinctions());
        out.put("paymentComparisons", paymentComparisons());
        out.put("walletBranches", walletBranches());
        out.put("safety", safetySummary());
        return out;
    }

    public Map<String, Object> researchView() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("title", "یافته‌های پژوهشی ماژول");
        out.put("note", "یافته‌ها از گزارش‌ها و پیکربندی پژوهشی موجود استخراج شده‌اند؛ برچسب شواهد هر یافته حفظ می‌شود.");
        out.put("findings", List.of(
                finding("basket", "سبد خرید", List.of(
                        evidenceItem("internal wrapper افزودن تکی", "POST /web/v1/order/basket/item?light=<bool> با بدنهٔ {productId, quantity, variationId}؛ نام فیلدها camelCase.", "SOURCE OBSERVATION"),
                        evidenceItem("wrapper خواندن/حذف سبد", "GET /web/v1/order/basket و مسیرهای summary/items/delete در ماژول 42530 مشاهده شده‌اند.", "SOURCE OBSERVATION"),
                        evidenceItem("official basket read", "GET /v1/baskets با پاسخ BasketResponse و فیلدهای snake_case در OpenAPI محلی مستند است.", "VERIFIED FACT"),
                        evidenceItem("نبود افزودن سبد رسمی", "در snapshot محلی OpenAPI هیچ endpoint رسمی برای افزودن به سبد یافت نشد.", "VERIFIED FACT"),
                        evidenceItem("رفتار سرور برای موارد تکراری/موجودی/تنوع", "قراردادهای mock آزمون شده‌اند اما رفتار واقعی سرور تأیید نشده است.", "UNVERIFIED")
                )),
                finding("factor_invoice", "Factor و Invoice", List.of(
                        evidenceItem("ساخت Factor", "POST /web/v1/order/factors با {userId, vendorId} و POST /web/v1/order/factors/items با {factorId, type:\"default\", items:[{quantity, product_id, variation_id}]} مشاهده شده است.", "SOURCE OBSERVATION"),
                        evidenceItem("جزئیات Factor", "GET /web/v1/order/factors/{id} شامل فیلدهای order و status.code است.", "SOURCE OBSERVATION"),
                        evidenceItem("نبود گذار Factor→Payable Invoice", "هیچ فراخوانی در bundleهای دانلودشده که سبد یا Factor را به Invoice قابل پرداخت تبدیل کند یافت نشد؛ این گذار UNVERIFIED است.", "UNVERIFIED"),
                        evidenceItem("تفکیک Invoice و سفارش مشتری", "خواندن Invoice و خواندن سفارش مشتری دو موجودیت جدا هستند؛ ایجاد سفارش مشتری و اتصال شناسه‌ها UNVERIFIED است.", "UNVERIFIED"),
                        evidenceItem("schema رسمی payable/unpaid", "پارامترهای page/per_page و status در OpenAPI محلی مستند است اما schema پاسخ {} است.", "VERIFIED FACT")
                )),
                finding("wallet_payment", "کیف پول، پرداخت و Spend Credit", List.of(
                        evidenceItem("بدنهٔ پرداخت داخلی", "internal payment از payDrivers با camelCase و شاخه‌های wallet/onlinePayment/vendor_balance/payLines/other استفاده می‌کند؛ invoiceId در wrapper پرداخت Invoice حذف و در Factor حفظ می‌شود.", "SOURCE OBSERVATION"),
                        evidenceItem("تفاوت قرارداد رسمی", "POST /v1/invoices/{invoice_id}/payments از pay_drivers، callback و option_code با snake_case استفاده می‌کند.", "VERIFIED FACT"),
                        evidenceItem("کلید wallet رسمی", "OpenAPI کلیدهای pay_drivers را شمارش نمی‌کند و وجود کلید wallet مستند نیست.", "UNVERIFIED"),
                        evidenceItem("نتیجهٔ پرداخت و کسر کیف پول", "هیچ پرداخت واقعی انجام نشده؛ موفقیت، کسر کیف پول و تسویه UNVERIFIED است.", "UNVERIFIED"),
                        evidenceItem("Spend Credit", "POST /v1/users/{user_id}/expenses برای ثبت مصرف اعتبار است؛ معنای marketplace فیلدها UNVERIFIED و جایگزین پرداخت Invoice نیست.", "VERIFIED FACT + UNVERIFIED"),
                        evidenceItem("موجودی کیف پول رسمی", "POST /v1/users/{user_id}/balance با body فیلترها مستند است اما پاسخ array<int> و واحد/ترتیب UNVERIFIED است؛ به‌دلیل HTTP POST در live-read-only مسدود می‌شود.", "VERIFIED FACT")
                )),
                finding("auth_session", "احراز هویت و نشست", List.of(
                        evidenceItem("نشست داخلی", "client داخلی در منبع Bearer و withCredentials/cookies را ارسال می‌کند؛ X-Client-Info نیز مشاهده شده است.", "SOURCE OBSERVATION"),
                        evidenceItem("الزام دقیق سرور", "اینکه سرور زنده فقط Bearer، فقط cookie یا هر دو را بپذیرد و CSRF چگونه اعمال شود UNVERIFIED است.", "UNVERIFIED"),
                        evidenceItem("اعتبارنامه‌ها", "اعتبارنامه‌ها فقط از محیط خوانده می‌شوند و در preview/نتیجه/خطا هرگز نمایش داده نمی‌شوند؛ در نبود اعتبارنامه live-read-only با صفر درخواست شبکه skip می‌شود.", "VERIFIED FACT")
                )),
                finding("execution_status", "وضعیت اجرا و شواهد زنده", List.of(
                        evidenceItem("پیش‌فرض MOCK", "همهٔ اجراها به‌صورت پیش‌فرض mock هستند و پاسخ‌های mock شبیه‌سازی‌شده و برچسب‌دار هستند.", "MOCK TESTED"),
                        evidenceItem("اجرای تغییر وضعیت", "در این ماژول هیچ مسیر واقعی برای تغییر سبد، Factor، Invoice، پرداخت، کیف پول یا Spend Credit وجود ندارد؛ LIVE_STATE_CHANGING با LIVE_EXECUTION_DISABLED رد می‌شود.", "BLOCKED"),
                        evidenceItem("اجرای زندهٔ فقط‌خواندنی", "مسیر live-read-only فقط برای endpointهای GET با طبقه‌بندی مثبت فعال است؛ در این محیط اعتبارنامهٔ واقعی موجود نیست و نتیجهٔ LIVE READ-ONLY VERIFIED برای Basalam ثبت نشده است.", "UNVERIFIED")
                ))
        ));
        return out;
    }

    private Map<String, Object> endpointView(CheckoutEndpoint endpoint) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", endpoint.id());
        row.put("category", endpoint.category());
        row.put("method", endpoint.method());
        row.put("baseUrl", endpoint.baseUrl());
        row.put("path", endpoint.path());
        row.put("stage", endpoint.stage());
        row.put("purpose", endpoint.purpose());
        row.put("payloadDescription", endpoint.payloadDescription());
        row.put("responseDescription", endpoint.responseDescription());
        row.put("authentication", endpoint.authentication());
        row.put("sideEffect", endpoint.sideEffect());
        row.put("evidence", endpoint.evidence().label());
        row.put("implementationStatus", endpoint.implementationStatus());
        row.put("testStatus", endpoint.testStatus());
        row.put("liveExecutionAllowed", endpoint.liveExecutionAllowed());
        row.put("builderSupported", endpoint.builderSupported());
        row.put("mockSupported", endpoint.mockSupported());
        row.put("limit", endpoint.limitation());
        row.put("limitation", endpoint.limitation());
        row.put("sourceReference", endpoint.sourceReference());
        row.put("inputFields", CheckoutOperationCatalog.fields(endpoint.id()));
        row.put("sampleInput", CheckoutOperationCatalog.sampleInput(endpoint.id()));
        row.put("executionEligibility", eligibility(endpoint));
        return row;
    }

    private Map<String, Object> eligibility(CheckoutEndpoint endpoint) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mock", endpoint.builderSupported() && endpoint.mockSupported());
        out.put("liveReadOnly", endpoint.liveExecutionAllowed());
        out.put("liveStateChanging", false);
        if (!endpoint.builderSupported()) {
            out.put("status", "NOT_EXECUTED");
            out.put("reason", "UNSUPPORTED_OPERATION");
        } else if (endpoint.stateChanging()) {
            out.put("status", "LIVE_EXECUTION_DISABLED");
            out.put("reason", "STATE_CHANGING_DISABLED");
        } else if (!endpoint.liveExecutionAllowed()) {
            out.put("status", "LIVE_EXECUTION_DISABLED");
            out.put("reason", "LIVE_READ_ONLY_BLOCKED_BY_METHOD_OR_READ_SEMANTICS");
        } else {
            out.put("status", "MOCK_OR_LIVE_READ_ONLY_ALLOWED");
            out.put("reason", "POSITIVELY_CLASSIFIED_READ_ONLY_GET");
        }
        return out;
    }

    public Map<String, Object> counters() {
        List<CheckoutEndpoint> all = CheckoutEndpointRegistry.all();
        long builders = all.stream().filter(CheckoutEndpoint::builderSupported).count();
        long mock = all.stream().filter(CheckoutEndpoint::mockSupported).count();
        long live = all.stream().filter(CheckoutEndpoint::liveExecutionAllowed).count();
        long stateChanging = all.stream().filter(CheckoutEndpoint::stateChanging).count();
        long readOnly = all.stream().filter(e -> "READ_ONLY".equals(e.sideEffect())).count();
        long postBlocked = all.stream().filter(e -> "READ_SEMANTICS_POST_BLOCKED".equals(e.sideEffect())).count();
        long internal = all.stream().filter(e -> !e.official()).count();
        long official = all.stream().filter(CheckoutEndpoint::official).count();
        long categories = all.stream().map(CheckoutEndpoint::category).distinct().count();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalEndpoints", all.size());
        out.put("builderSupported", builders);
        out.put("mockSupported", mock);
        out.put("liveReadOnlyAllowed", live);
        out.put("liveExecutionBlocked", all.size() - live);
        out.put("stateChangingOperations", stateChanging);
        out.put("stateChangingBlocked", stateChanging);
        out.put("unsupportedOperations", all.size() - builders);
        out.put("readOnlyOperations", readOnly);
        out.put("readSemanticsPostBlocked", postBlocked);
        out.put("internalEndpoints", internal);
        out.put("officialEndpoints", official);
        out.put("categories", categories);
        out.put("unresolvedTransitions", unresolvedTransitions().size());
        out.put("walletPayloadBranches", walletBranches().size());
        out.put("evidenceCounts", evidenceCounts(all));
        return out;
    }

    private Map<String, Object> evidenceCounts(List<CheckoutEndpoint> all) {
        Map<String, Object> counts = new LinkedHashMap<>();
        for (CheckoutEvidence evidence : CheckoutEvidence.values()) {
            counts.put(evidence.label(), all.stream().filter(e -> e.evidence() == evidence).count());
        }
        return counts;
    }

    private Map<String, Object> categoryCounts() {
        Map<String, Object> out = new LinkedHashMap<>();
        for (CheckoutEndpoint endpoint : CheckoutEndpointRegistry.all()) {
            out.put(endpoint.category(), ((Number) out.getOrDefault(endpoint.category(), 0)).intValue() + 1);
        }
        return out;
    }

    private List<Map<String, Object>> evidenceLabels() {
        List<Map<String, Object>> labels = new ArrayList<>();
        labels.add(labelInfo(CheckoutEvidence.VERIFIED_FACT, "مستقیماً از مستندات رسمی محلی OpenAPI/SDK یا آزمون قطعی محلی پشتیبانی می‌شود."));
        labels.add(labelInfo(CheckoutEvidence.SOURCE_OBSERVED, "از JavaScript عمومی frontend خوانده شده؛ شاهد کد کلاینت است نه اثبات رفتار فعلی سرور."));
        labels.add(labelInfo(CheckoutEvidence.MOCK_TESTED, "در آزمون mock محلی این ماژول مشاهده شده است."));
        labels.add(labelInfo(CheckoutEvidence.LIVE_READ_ONLY_VERIFIED, "نتیجهٔ خواندن زندهٔ احراز هویت‌شده؛ در این محیط هیچ موردی ثبت نشده است."));
        labels.add(labelInfo(CheckoutEvidence.INFERENCE, "نتیجه‌گیری استدلالی بدون اثبات مستقیم."));
        labels.add(labelInfo(CheckoutEvidence.UNVERIFIED, "آزمون نشده، مستند نشده یا بدون شاهد کافی."));
        labels.add(labelInfo(CheckoutEvidence.BLOCKED, "به‌دلیل سیاست امنیتی این ماژول اجرا نمی‌شود."));
        return labels;
    }

    private Map<String, Object> safetySummary() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("defaultMode", "mock");
        out.put("liveStateChangingEnabled", false);
        out.put("liveStateChangingResult", "LIVE_EXECUTION_DISABLED");
        out.put("hostAllowlist", List.of(
                CheckoutEndpointRegistry.INTERNAL_BASE,
                CheckoutEndpointRegistry.INACTIVE_BASE,
                CheckoutEndpointRegistry.OFFICIAL_BASE));
        out.put("operationAllowlistOnly", true);
        out.put("arbitraryUrlOrMethodAccepted", false);
        out.put("credentialsInPreview", false);
        out.put("credentialsInLogs", false);
        out.put("liveReadOnlyMethod", "GET only; 15s timeout; redirects rejected; no retry loop");
        out.put("stateChangingMockOnly", true);
        return out;
    }

    private Map<String, Object> integrationSummary() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("routePrefix", "/api/internal-checkout");
        out.put("routes", List.of(
                "GET /api/internal-checkout/overview",
                "GET /api/internal-checkout/endpoints",
                "GET /api/internal-checkout/capabilities",
                "GET /api/internal-checkout/architecture",
                "GET /api/internal-checkout/research",
                "POST /api/internal-checkout/preview",
                "POST /api/internal-checkout/mock-execute",
                "POST /api/internal-checkout/execute",
                "POST /api/internal-checkout/live-read-only-execute",
                "POST /api/internal-checkout/workflow/start",
                "GET /api/internal-checkout/workflow/{sessionId}",
                "POST /api/internal-checkout/workflow/{sessionId}/advance"));
        out.put("backendRegistrationPoint", "WebServer.handle (prefix delegation only)");
        out.put("frontendRegistrationPoint", "frontend/src/App.tsx (single collapsible section)");
        out.put("removableModulePackage", "com.basalam.internalcheckout + frontend/src/components/InternalCheckoutSection.tsx + frontend/src/services/internalCheckoutApi.ts");
        return out;
    }

    private List<Map<String, Object>> unresolvedTransitions() {
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(transition("factor_to_payable_invoice", "Factor", "Invoice قابل پرداخت",
                "UNVERIFIED", "در bundleهای دانلودشده هیچ فراخوانی برای تبدیل Factor به Invoice قابل پرداخت یافت نشد."));
        out.add(transition("basket_to_payable_invoice", "سبد خرید", "Invoice قابل پرداخت",
                "UNVERIFIED", "cart hook فقط invoiceId موجود یا basket را می‌خواند؛ گذار ساخت Invoice مشاهده نشده است."));
        out.add(transition("invoice_to_customer_order", "پرداخت Invoice", "سفارش مشتری",
                "UNVERIFIED", "اتصال شناسه Invoice/Factor به سفارش مشتری و ایجاد سفارش مشتری پس از پرداخت اثبات نشده است."));
        out.add(transition("factor_order_id_to_invoice_id", "factor.order.id", "invoice id",
                "UNVERIFIED", "برابری factor.order.id با شناسهٔ Invoice قابل پرداخت اثبات نشده و در این ماژول فرض نمی‌شود."));
        return out;
    }

    private List<Map<String, Object>> distinctions() {
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(distinction("factor_create", "ساخت Factor", "POST /web/v1/order/factors", "SOURCE OBSERVATION",
                "فقط ساخت موجودیت Factor؛ نه Invoice قابل پرداخت و نه سفارش مشتری."));
        out.add(distinction("factor_items", "افزودن اقلام Factor", "POST /web/v1/order/factors/items", "SOURCE OBSERVATION",
                "اقلام با فیلدهای snake_case؛ خروجی costs/status/order منبع‌محور است."));
        out.add(distinction("factor_detail", "جزئیات Factor", "GET /web/v1/order/factors/{id}", "SOURCE OBSERVATION",
                "خواندن Factor موجود؛ order و status.code."));
        out.add(distinction("invoice_creation", "ساخت Invoice", "NOT OBSERVED", "UNVERIFIED",
                "هیچ endpoint ساخت Invoice در منبع مشاهده نشد؛ اختراع نمی‌شود."));
        out.add(distinction("invoice_payable_state", "وضعیت قابل پرداخت Invoice", "GET /web/v1/order/invoice/payable", "SOURCE OBSERVATION",
                "فهرست خواندنی Invoiceهای موجود؛ اثبات ساخت یا گذار به payable نیست."));
        out.add(distinction("payment", "پرداخت", "internal invoice/factor payment + official payments", "SOURCE OBSERVATION / VERIFIED FACT (schema)",
                "سه قرارداد جدا؛ پرداخت واقعی مسدود و تسویه UNVERIFIED."));
        out.add(distinction("customer_order_verification", "تأیید سفارش مشتری", "GET /v1/customer-orders[/{order_id}]", "VERIFIED FACT (schema)",
                "خواندن برای تأیید؛ ایجاد سفارش یا اتصال شناسه UNVERIFIED."));
        return out;
    }

    private List<Map<String, Object>> paymentComparisons() {
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(paymentCompare("internal_invoice_payment", "Internal Invoice payment",
                "POST /web/v1/order/invoice/{id}/payment", "payDrivers (camelCase), callback; top-level invoiceId stripped by wrapper",
                "/cart/payment/result", "SOURCE OBSERVATION", "mock only; wallet debit and settlement UNVERIFIED"));
        out.add(paymentCompare("internal_factor_payment", "Internal Factor payment",
                "POST /web/v1/order/factors/{factorId}/payment", "payDrivers (camelCase), invoiceId=factor.order.id kept, callback",
                "/account/chats/factor/payment/result", "SOURCE OBSERVATION", "mock only; factor.order.id is NOT_PROVEN_INVOICE_ID"));
        out.add(paymentCompare("official_invoice_payment", "Official Invoice payment",
                "POST /v1/invoices/{invoice_id}/payments", "pay_drivers + callback (+ option_code, national_id, pay_for_pro_subscription), option_code in driver",
                "callback provided by caller", "VERIFIED FACT (schema only)", "wallet driver key UNVERIFIED; response 200 schema {}; mock only"));
        return out;
    }

    private List<Map<String, Object>> walletBranches() {
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(walletBranch("wallet_only", "پرداخت کامل با کیف پول", "wallet",
                "payDrivers.wallet={amount:payable}; بدون onlinePayment", "SOURCE OBSERVATION"));
        out.add(walletBranch("partial_wallet_plus_online", "کیف پول جزئی + پرداخت آنلاین", "wallet",
                "onlinePayment={amount:payable-amount} و wallet={amount}؛ service_fee در صورت applied بودن", "SOURCE OBSERVATION"));
        out.add(walletBranch("vendor_balance", "ترکیب موجودی فروشنده + آنلاین", "vendor_balance",
                "vendor_balance={amount} در صورت nonzero و onlinePayment={amount:payable-amount} در صورت باقیمانده", "SOURCE OBSERVATION"));
        out.add(walletBranch("gold", "طلا", "gold",
                "onlinePayment باقیمانده (در صورت وجود) + wallet={amount}", "SOURCE OBSERVATION"));
        out.add(walletBranch("barghman_installment", "اقساط برق‌مان", "barghmanInstallment",
                "onlinePayment باقیمانده (در صورت وجود) + wallet={amount}", "SOURCE OBSERVATION"));
        out.add(walletBranch("pay_lines", "SalamPay / payLines", "payLines",
                "payDrivers.payLines={amount:payable, optionCode:providerCode} و top-level optionCode", "SOURCE OBSERVATION"));
        out.add(walletBranch("other_method", "روش دیگر", "other",
                "onlinePayment={amount:payable, optionCode:String(otherMethodId)} و top-level optionCode=otherMethodName", "SOURCE OBSERVATION"));
        out.add(walletBranch("cash_gateway", "درگاه/نقدی", "cash",
                "onlinePayment={amount:payable}", "SOURCE OBSERVATION"));
        out.add(walletBranch("named_gateways", "AZKI/TARA/DIGIPAY/TOROBPAY/KALABARG", "azki|tara|digipay|torobpay|kalabarg",
                "payDrivers[paymentType]={amount:payable, optionCode:paymentType} و top-level optionCode", "SOURCE OBSERVATION"));
        return out;
    }

    private Map<String, Object> modeInfo(String id, String label, String description, boolean enabled, String note) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("label", label);
        m.put("description", description);
        m.put("enabled", enabled);
        m.put("note", note);
        return m;
    }

    private Map<String, Object> labelInfo(CheckoutEvidence evidence, String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", evidence.name());
        m.put("label", evidence.label());
        m.put("description", description);
        return m;
    }

    private Map<String, Object> stage(String id, String title, String group, String description,
                                      String evidence, String testStatus, List<String> operations,
                                      List<String> liveReadOnlyOperations, List<String> unresolved) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("id", id);
        s.put("title", title);
        s.put("group", group);
        s.put("description", description);
        s.put("evidence", evidence);
        s.put("testStatus", testStatus);
        s.put("operations", operations);
        s.put("liveReadOnlyOperations", liveReadOnlyOperations);
        s.put("unresolved", unresolved);
        return s;
    }

    private Map<String, Object> transition(String id, String from, String to, String status, String description) {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("id", id);
        t.put("from", from);
        t.put("to", to);
        t.put("status", status);
        t.put("description", description);
        return t;
    }

    private Map<String, Object> distinction(String id, String title, String endpoint, String evidence, String description) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("id", id);
        d.put("title", title);
        d.put("endpoint", endpoint);
        d.put("evidence", evidence);
        d.put("description", description);
        return d;
    }

    private Map<String, Object> paymentCompare(String id, String title, String endpoint, String payload,
                                               String resultPath, String evidence, String limitation) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", id);
        p.put("title", title);
        p.put("endpoint", endpoint);
        p.put("payload", payload);
        p.put("resultPath", resultPath);
        p.put("evidence", evidence);
        p.put("limitation", limitation);
        return p;
    }

    private Map<String, Object> walletBranch(String id, String title, String paymentType, String payload, String evidence) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("id", id);
        b.put("title", title);
        b.put("paymentType", paymentType);
        b.put("payload", payload);
        b.put("evidence", evidence);
        b.put("liveAllowed", false);
        return b;
    }

    private Map<String, Object> finding(String id, String title, List<Map<String, Object>> items) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("id", id);
        f.put("title", title);
        f.put("items", items);
        return f;
    }

    private Map<String, Object> evidenceItem(String statement, String detail, String evidence) {
        Map<String, Object> i = new LinkedHashMap<>();
        i.put("statement", statement);
        i.put("detail", detail);
        i.put("evidence", evidence);
        return i;
    }
}
