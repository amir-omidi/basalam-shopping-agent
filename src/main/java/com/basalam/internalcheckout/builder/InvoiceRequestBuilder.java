package com.basalam.internalcheckout.builder;

import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.basalam.internalcheckout.builder.BuilderSupport.errors;

public final class InvoiceRequestBuilder {
    private static final Set<String> OFFICIAL_UNPAID_STATUSES = Set.of("saleable", "payable", "unpaid");

    public CheckoutRequestPreview build(CheckoutEndpoint endpoint, JsonNode input) {
        List<String> errors = errors();
        return switch (endpoint.id()) {
            case "internal.invoice.payable", "internal.invoice.unpaid" -> buildInternalList(endpoint, input, errors);
            case "internal.invoice.get" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of("invoiceId", "id"), errors);
                long invoiceId = BuilderSupport.requiredPositiveLong(input, errors, "invoiceId", "id");
                yield BuilderSupport.preview(endpoint, BuilderSupport.pathWithId(endpoint, invoiceId), Map.of(), null,
                        true,
                        "پاسخ زنده UNVERIFIED است؛ خواندن Invoice موجود است و ساخت یا قابل‌پرداخت‌شدن آن را ثابت نمی‌کند.",
                        "خواندن جزئیات Invoice؛ mock یا live read-only مجاز است.",
                        "payable_invoice", errors);
            }
            case "internal.invoice.delete" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of("invoiceId", "id"), errors);
                long invoiceId = BuilderSupport.requiredPositiveLong(input, errors, "invoiceId", "id");
                yield BuilderSupport.preview(endpoint, BuilderSupport.pathWithId(endpoint, invoiceId), Map.of(), null,
                        true, "پاسخ سرور زنده UNVERIFIED است.",
                        "حذف Invoice؛ اجرای واقعی تغییر وضعیت مسدود است.",
                        "payable_invoice", errors);
            }
            case "official.invoice.payable" -> buildOfficialPayable(endpoint, input, errors);
            case "official.invoice.unpaid" -> buildOfficialUnpaid(endpoint, input, errors);
            case "official.customer-orders.list" -> buildOfficialCustomerOrdersList(endpoint, input, errors);
            case "official.customer-orders.get" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of("orderId", "order_id", "id"), errors);
                long orderId = BuilderSupport.requiredPositiveLong(input, errors, "orderId", "order_id", "id");
                yield BuilderSupport.preview(endpoint, BuilderSupport.pathWith(endpoint, "{order_id}", orderId),
                        Map.of(), null,
                        true,
                        "فقط برای تأیید خوانده می‌شود؛ ایجاد سفارش مشتری یا اتصال Invoice/Factor به آن را ثابت نمی‌کند و UNVERIFIED است.",
                        "خواندن جزئیات سفارش مشتری رسمی؛ mock یا live read-only مجاز است.",
                        "verification", errors);
            }
            case "official.pay-methods" -> buildOfficialPayMethods(endpoint, input, errors);
            default -> throw new IllegalArgumentException("Unsupported invoice/order operation: " + endpoint.id());
        };
    }

    private CheckoutRequestPreview buildInternalList(CheckoutEndpoint endpoint, JsonNode input, List<String> errors) {
        BuilderSupport.rejectUnknownFields(input, Set.of("page", "perPage", "per_page"), errors);
        Long page = BuilderSupport.optionalPositiveLong(input, errors, "page");
        Long perPage = BuilderSupport.optionalPositiveLong(input, errors, "perPage", "per_page");
        Map<String, String> query = new LinkedHashMap<>();
        if (page != null) query.put("page", Long.toString(page));
        if (perPage != null) query.put("perPage", Long.toString(perPage));
        return BuilderSupport.preview(endpoint, endpoint.path(), query, null,
                true,
                "شکل دقیق پاسخ سرور UNVERIFIED است؛ این فهرست فقط خواندن است و ساخت Invoice یا گذار به وضعیت قابل پرداخت را ثابت نمی‌کند.",
                "خواندن فهرست Invoiceهای موجود؛ mock یا live read-only مجاز است.",
                "payable_invoice", errors);
    }

    private CheckoutRequestPreview buildOfficialPayable(CheckoutEndpoint endpoint, JsonNode input, List<String> errors) {
        BuilderSupport.rejectUnknownFields(input, Set.of("page", "per_page"), errors);
        long page = BuilderSupport.requiredPositiveLong(input, errors, "page");
        long perPage = BuilderSupport.requiredPositiveLong(input, errors, "per_page");
        Map<String, String> query = new LinkedHashMap<>();
        query.put("page", Long.toString(page));
        query.put("per_page", Long.toString(perPage));
        return BuilderSupport.preview(endpoint, endpoint.path(), query, null,
                true,
                "پارامترها در OpenAPI رسمی الزامی هستند؛ schema پاسخ در snapshot برابر {} است و شکل بدنهٔ زنده UNVERIFIED است.",
                "خواندن Invoiceهای قابل پرداخت رسمی؛ mock یا live read-only مجاز است.",
                "payable_invoice", errors);
    }

    private CheckoutRequestPreview buildOfficialUnpaid(CheckoutEndpoint endpoint, JsonNode input, List<String> errors) {
        BuilderSupport.rejectUnknownFields(input,
                Set.of("invoice_id", "status", "page", "per_page", "sort"), errors);
        Long invoiceId = BuilderSupport.optionalPositiveLong(input, errors, "invoice_id");
        String status = BuilderSupport.optionalString(input, errors, "status");
        status = BuilderSupport.requireEnum(status, "status", OFFICIAL_UNPAID_STATUSES, errors);
        Long page = BuilderSupport.optionalPositiveLong(input, errors, "page");
        Long perPage = BuilderSupport.optionalPositiveLong(input, errors, "per_page");
        String sort = BuilderSupport.optionalString(input, errors, "sort");
        if (sort != null) {
            sort = BuilderSupport.requirePattern(sort, "sort", "[A-Za-z0-9_]+:(?i:asc|desc)",
                    "از الگوی field:asc یا field:desc پیروی نمی‌کند", errors);
        }
        Map<String, String> query = new LinkedHashMap<>();
        if (invoiceId != null) query.put("invoice_id", Long.toString(invoiceId));
        if (status != null) query.put("status", status);
        if (page != null) query.put("page", Long.toString(page));
        if (perPage != null) query.put("per_page", Long.toString(perPage));
        if (sort != null) query.put("sort", sort);
        return BuilderSupport.preview(endpoint, endpoint.path(), query, null,
                true,
                "schema پاسخ در snapshot رسمی {} است؛ شکل بدنهٔ زنده UNVERIFIED است.",
                "خواندن Invoiceهای پرداخت‌نشده رسمی؛ mock یا live read-only مجاز است.",
                "payable_invoice", errors);
    }

    private CheckoutRequestPreview buildOfficialCustomerOrdersList(CheckoutEndpoint endpoint, JsonNode input, List<String> errors) {
        BuilderSupport.rejectUnknownFields(input, Set.of("per_page", "sort"), errors);
        Long perPage = BuilderSupport.optionalPositiveLong(input, errors, "per_page");
        String sort = BuilderSupport.optionalString(input, errors, "sort");
        if (sort != null) {
            sort = BuilderSupport.requirePattern(sort, "sort", "[A-Za-z0-9_]+:(?i:asc|desc)",
                    "از الگوی field:asc یا field:desc پیروی نمی‌کند", errors);
        }
        Map<String, String> query = new LinkedHashMap<>();
        if (perPage != null) query.put("per_page", Long.toString(perPage));
        if (sort != null) query.put("sort", sort);
        return BuilderSupport.preview(endpoint, endpoint.path(), query, null,
                true,
                "خواندن برای تأیید است؛ ایجاد سفارش مشتری یا رابطهٔ آن با Invoice/Factor UNVERIFIED است.",
                "خواندن فهرست سفارش‌های مشتری رسمی؛ mock یا live read-only مجاز است.",
                "verification", errors);
    }

    private CheckoutRequestPreview buildOfficialPayMethods(CheckoutEndpoint endpoint, JsonNode input, List<String> errors) {
        BuilderSupport.rejectUnknownFields(input, Set.of("include_disabled"), errors);
        Boolean includeDisabled = BuilderSupport.optionalNullableBoolean(input, errors, "include_disabled");
        Map<String, String> query = new LinkedHashMap<>();
        if (includeDisabled != null) query.put("include_disabled", Boolean.toString(includeDisabled));
        return BuilderSupport.preview(endpoint, endpoint.path(), query, null,
                true,
                "شکل کامل پاسخ در snapshot رسمی UNVERIFIED است؛ فهرست روش‌های زنده تأیید نشده است.",
                "خواندن روش‌های پرداخت رسمی؛ mock یا live read-only مجاز است.",
                "payment", errors);
    }
}
