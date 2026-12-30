package com.basalam.internalcheckout.config;

import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutEvidence;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Backend-owned endpoint allowlist and research metadata. Frontend input can only
 * reference these stable operation IDs; it can never supply an arbitrary URL or method.
 */
public final class CheckoutEndpointRegistry {
    public static final String INTERNAL_BASE = "https://services.basalam.com";
    public static final String INACTIVE_BASE = "https://order-stage-1.basalam.com";
    public static final String OFFICIAL_BASE = "https://openapi.basalam.com";

    private static final List<CheckoutEndpoint> ENDPOINTS = build();
    private static final Map<String, CheckoutEndpoint> BY_ID = index();

    private CheckoutEndpointRegistry() {}

    public static List<CheckoutEndpoint> all() {
        return ENDPOINTS;
    }

    public static Optional<CheckoutEndpoint> find(String id) {
        return Optional.ofNullable(BY_ID.get(id));
    }

    public static CheckoutEndpoint require(String id) {
        CheckoutEndpoint endpoint = BY_ID.get(id);
        if (endpoint == null) {
            throw new IllegalArgumentException("عملیات ناشناخته است یا در فهرست مجاز وجود ندارد.");
        }
        return endpoint;
    }

    private static Map<String, CheckoutEndpoint> index() {
        Map<String, CheckoutEndpoint> out = new LinkedHashMap<>();
        for (CheckoutEndpoint endpoint : ENDPOINTS) {
            if (out.put(endpoint.id(), endpoint) != null) {
                throw new IllegalStateException("Duplicate internal checkout endpoint id: " + endpoint.id());
            }
        }
        return Collections.unmodifiableMap(out);
    }

    private static List<CheckoutEndpoint> build() {
        List<CheckoutEndpoint> list = new ArrayList<>();
        String internalAuth = "Internal first-party session (source-observed Bearer + browser cookies; credential values supplied only via environment at execution time)";
        String inactiveAuth = "Internal first-party session on order-stage-1.basalam.com";
        String officialAuth = "SalamAPI gateway bearer/OAuth token with operation-specific scope";

        // Basket
        list.add(ep("internal.basket.read", "BASKET", "GET", INTERNAL_BASE, "/web/v1/order/basket", "BASKET",
                "خواندن سبد خرید فعال",
                "query اختیاری refresh و source_page",
                "شیء سبد با id، items، payableAmount، costs، serviceFee و errors؛ شکل دقیق سرور UNVERIFIED",
                internalAuth, "READ_ONLY", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, true,
                "پاسخ زنده تأیید نشده است.", "module 42530; bundle 86432"));
        list.add(ep("internal.basket.summary", "BASKET", "GET", INTERNAL_BASE, "/web/v1/order/basket/summary", "BASKET",
                "خواندن خلاصه سبد", "بدون بدنه", "خلاصه سبد؛ شکل دقیق UNVERIFIED",
                internalAuth, "READ_ONLY", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, true,
                "پاسخ زنده تأیید نشده است.", "module 42530"));
        list.add(ep("internal.basket.items", "BASKET", "GET", INTERNAL_BASE, "/web/v1/order/basket/items", "BASKET",
                "خواندن اقلام سبد", "بدون بدنه", "فهرست اقلام سبد؛ شکل دقیق UNVERIFIED",
                internalAuth, "READ_ONLY", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, true,
                "پاسخ زنده تأیید نشده است.", "module 42530"));
        list.add(ep("internal.basket.add-item", "BASKET", "POST", INTERNAL_BASE, "/web/v1/order/basket/item", "BASKET",
                "افزودن یک محصول به سبد",
                "query light (boolean)؛ بدنه {productId, quantity, variationId} با نام‌های camelCase",
                "قلم اضافه‌شده؛ شکل پاسخ سرور UNVERIFIED",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, false,
                "اجرای واقعی تغییر وضعیت سبد مسدود است؛ ادغام تکراری/موجودی/تنوع سمت سرور UNVERIFIED.",
                "module 42530 bB"));
        list.add(ep("internal.basket.add-batch", "BASKET", "POST", INTERNAL_BASE, "/web/v1/order/basket/items", "BASKET",
                "افزودن دسته‌ای اقلام به سبد",
                "query light؛ بدنه {items, type:\"default\"}",
                "فهرست اقلام و type؛ شکل پاسخ UNVERIFIED",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, false,
                "اجرای واقعی مسدود است.", "module 42530 R8"));
        list.add(ep("internal.basket.echo-update", "BASKET", "PATCH", INTERNAL_BASE, "/web/v1/order/basket/items/echo", "BASKET",
                "به‌روزرسانی echo اقلام سبد", "بدنه توسط فراخوان تعیین می‌شود؛ قرارداد نامشخص",
                "نامشخص", internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, false, false, false, false,
                "قرارداد بدنه در منبع استخراج نشده است؛ عمداً builder ندارد.", "module 42530"));
        list.add(ep("internal.basket.delete-item", "BASKET", "DELETE", INTERNAL_BASE, "/web/v1/order/basket/item/{id}", "BASKET",
                "حذف یک قلم از سبد", "شناسه قلم در مسیر", "وضعیت حذف؛ شکل پاسخ UNVERIFIED",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, false,
                "اجرای واقعی مسدود است.", "module 42530 x6"));
        list.add(ep("internal.basket.inactive-list", "BASKET", "GET", INACTIVE_BASE, "/basket/inactive-items", "BASKET",
                "خواندن اقلام غیرفعال سبد", "بدون بدنه", "فهرست اقلام غیرفعال؛ شکل پاسخ UNVERIFIED",
                inactiveAuth, "READ_ONLY", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, true,
                "میزبانی روی order-stage-1 و پاسخ زنده تأیید نشده است.", "module 42530"));
        list.add(ep("internal.basket.inactive-restore", "BASKET", "POST", INACTIVE_BASE, "/basket/inactive-items/{id}/add-to-cart", "BASKET",
                "بازگرداندن قلم غیرفعال به سبد", "شناسه قلم در مسیر", "نتیجه بازگردانی؛ شکل پاسخ UNVERIFIED",
                inactiveAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, false,
                "اجرای واقعی مسدود است.", "module 42530"));

        // Shipping and address
        list.add(ep("internal.shipping.rates.read", "SHIPPING", "GET", INTERNAL_BASE, "/web/v1/order/basket/shipping-rates", "SHIPPING_ADDRESS",
                "خواندن نرخ‌های ارسال سبد", "بدون بدنه", "نرخ‌های ارسال؛ شکل پاسخ UNVERIFIED",
                internalAuth, "READ_ONLY", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, true,
                "پاسخ زنده تأیید نشده است.", "module 42530 Mi"));
        list.add(ep("internal.shipping.rates.select", "SHIPPING", "PUT", INTERNAL_BASE, "/web/v1/order/basket/shipping-rates", "SHIPPING_ADDRESS",
                "انتخاب نرخ ارسال", "بدنه توسط فراخوان تعیین می‌شود؛ نمونه پژوهشی {rateId, deliveryMethod}",
                "نتیجه انتخاب؛ شکل پاسخ UNVERIFIED",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, false,
                "شکل دقیق بدنه انتخاب در منبع قطعی نیست و به‌عنوان UNVERIFIED علامت‌گذاری شده است؛ اجرای واقعی مسدود است.",
                "module 42530 dx"));
        list.add(ep("internal.address.read", "ADDRESS", "GET", INTERNAL_BASE, "/web/v1/order/address", "SHIPPING_ADDRESS",
                "خواندن آدرس‌های خریدار", "بدون بدنه", "فهرست آدرس‌ها؛ شکل پاسخ UNVERIFIED",
                internalAuth, "READ_ONLY", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, true,
                "پاسخ زنده تأیید نشده است.", "module 42530 ww"));
        list.add(ep("internal.address.create", "ADDRESS", "POST", INTERNAL_BASE, "/web/v1/order/address", "SHIPPING_ADDRESS",
                "ساخت آدرس جدید (پوشش منبع)", "قرارداد بدنه در این پژوهش بازسازی نشده است", "نامشخص",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, false, false, false, false,
                "برای جلوگیری از اختراع قرارداد، builder ندارد.", "module 42530 wrapper group"));
        list.add(ep("internal.address.update", "ADDRESS", "PUT", INTERNAL_BASE, "/web/v1/order/address/{id}", "SHIPPING_ADDRESS",
                "به‌روزرسانی آدرس (پوشش منبع)", "قرارداد بدنه در این پژوهش بازسازی نشده است", "نامشخص",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, false, false, false, false,
                "برای جلوگیری از اختراع قرارداد، builder ندارد.", "module 42530 wrapper group"));
        list.add(ep("internal.address.delete", "ADDRESS", "DELETE", INTERNAL_BASE, "/web/v1/order/address/{id}", "SHIPPING_ADDRESS",
                "حذف آدرس", "شناسه آدرس در مسیر", "وضعیت حذف؛ شکل پاسخ UNVERIFIED",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, false,
                "اجرای واقعی مسدود است.", "module 42530 wrapper group"));
        list.add(ep("internal.address.select", "ADDRESS", "PUT", INTERNAL_BASE, "/web/v1/order/basket/address", "SHIPPING_ADDRESS",
                "انتخاب آدرس سبد", "بدنه {addressId}", "نتیجه انتخاب؛ شکل پاسخ UNVERIFIED",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, false,
                "اجرای واقعی مسدود است.", "module 42530 LI"));
        list.add(ep("internal.delivery.select", "SHIPPING", "PUT", INTERNAL_BASE, "/web/v1/order/basket/delivery-method", "SHIPPING_ADDRESS",
                "انتخاب روش تحویل", "بدنه {deliveryMethod}", "نتیجه انتخاب؛ شکل پاسخ UNVERIFIED",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, false,
                "اجرای واقعی مسدود است.", "module 42530 Xn"));

        // Factor
        list.add(ep("internal.factor.create", "FACTOR", "POST", INTERNAL_BASE, "/web/v1/order/factors", "FACTOR",
                "ساخت موجودیت Factor (جریان چت/فروشنده)",
                "بدنه {userId, vendorId}", "Factor با id؛ ساخت Factor ثابت نمی‌کند که Invoice قابل پرداخت ساخته شده است",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, false,
                "اجرای واقعی مسدود است؛ رابطه Factor با Invoice قابل پرداخت UNVERIFIED است.", "module 42530 ay; bundle 18346"));
        list.add(ep("internal.factor.add-items", "FACTOR", "POST", INTERNAL_BASE, "/web/v1/order/factors/items", "FACTOR",
                "افزودن اقلام به Factor",
                "بدنه {factorId, type:\"default\", items:[{quantity, product_id, variation_id}]}؛ فیلدهای قلم snake_case هستند",
                "Factor با status.code، order و costs.total.grand؛ شکل کامل UNVERIFIED",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, false,
                "اجرای واقعی مسدود است؛ تبدیل Factor به Invoice قابل پرداخت UNVERIFIED است.", "module 42530 on; bundle 18346"));
        list.add(ep("internal.factor.get", "FACTOR", "GET", INTERNAL_BASE, "/web/v1/order/factors/{id}", "FACTOR",
                "خواندن جزئیات Factor", "شناسه Factor در مسیر", "Factor شامل order و status.code؛ شکل کامل UNVERIFIED",
                internalAuth, "READ_ONLY", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, true,
                "پاسخ زنده تأیید نشده است.", "module 42530 KU; factor hook 42512"));
        list.add(ep("internal.factor.delete", "FACTOR", "DELETE", INTERNAL_BASE, "/web/v1/order/factors/{id}", "FACTOR",
                "حذف Factor", "شناسه Factor در مسیر", "نتیجه حذف؛ UNVERIFIED",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, false,
                "اجرای واقعی مسدود است.", "module 42530 JN"));
        list.add(ep("internal.factor.address.update", "FACTOR", "PUT", INTERNAL_BASE, "/web/v1/order/factors/address", "FACTOR",
                "به‌روزرسانی آدرس Factor", "قرارداد بدنه در این پژوهش بازسازی نشده است", "نامشخص",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, false, false, false, false,
                "builder ندارد تا قرارداد اختراع نشود.", "module 42530 wrapper group"));
        list.add(ep("internal.factor.method", "FACTOR", "POST", INTERNAL_BASE, "/web/v1/order/factors/method", "FACTOR",
                "انتخاب/تغییر روش Factor", "قرارداد بدنه در این پژوهش بازسازی نشده است", "نامشخص",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, false, false, false, false,
                "builder ندارد تا قرارداد اختراع نشود.", "module 42530 Fp"));
        list.add(ep("internal.factor.payment", "PAYMENT", "POST", INTERNAL_BASE, "/web/v1/order/factors/{factorId}/payment", "PAYMENT",
                "پرداخت Factor از جریان چت",
                "قرارداد مشاهده‌شده: payDrivers (camelCase)، invoiceId برابر factor.order.id، callback مسیر نتیجه Factor؛ wrapper این envelope را بدون حذف invoiceId ارسال می‌کند",
                "پاسخ شامل url؛ معنای واقعی پرداخت/تسویه UNVERIFIED",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, false,
                "پرداخت واقعی هرگز اجرا نمی‌شود؛ driver و تسویه واقعی UNVERIFIED هستند.", "module 42530 vn; factor hook 42512"));

        // Invoice
        list.add(ep("internal.invoice.payable", "INVOICE", "GET", INTERNAL_BASE, "/web/v1/order/invoice/payable", "PAYABLE_INVOICE",
                "خواندن فهرست Invoiceهای قابل پرداخت", "query اختیاری page و perPage",
                "فهرست Invoice؛ شکل دقیق پاسخ UNVERIFIED",
                internalAuth, "READ_ONLY", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, true,
                "این عملیات فقط خواندن است و ثابت نمی‌کند Invoice قابل پرداخت ساخته می‌شود.", "module 42530 u_"));
        list.add(ep("internal.invoice.unpaid", "INVOICE", "GET", INTERNAL_BASE, "/web/v1/order/invoice/unpaid", "PAYABLE_INVOICE",
                "خواندن فهرست Invoiceهای پرداخت‌نشده", "query اختیاری page و perPage",
                "فهرست Invoice؛ شکل دقیق پاسخ UNVERIFIED",
                internalAuth, "READ_ONLY", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, true,
                "پاسخ زنده تأیید نشده است.", "module 42530 r_"));
        list.add(ep("internal.invoice.get", "INVOICE", "GET", INTERNAL_BASE, "/web/v1/order/invoice/{id}", "PAYABLE_INVOICE",
                "خواندن جزئیات Invoice", "شناسه Invoice در مسیر", "جزئیات Invoice؛ شکل کامل UNVERIFIED",
                internalAuth, "READ_ONLY", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, true,
                "پاسخ زنده تأیید نشده است.", "module 42530 iI"));
        list.add(ep("internal.invoice.payment-drivers", "INVOICE", "GET", INTERNAL_BASE, "/web/v1/order/invoice/{id}/payment-drivers", "PAYMENT",
                "کشف driverهای پرداخت Invoice", "شناسه Invoice در مسیر؛ query اختیاری utm",
                "گروه‌های drivers (main/more/modal)؛ نرمال‌سازی سمت کلاینت منبع‌محور است",
                internalAuth, "READ_ONLY", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, true,
                "واجد شرایط بودن واقعی driverها برای حساب زنده UNVERIFIED است.", "module 42530 sN"));
        list.add(ep("internal.invoice.payment", "PAYMENT", "POST", INTERNAL_BASE, "/web/v1/order/invoice/{id}/payment", "PAYMENT",
                "پرداخت Invoice از جریان سبد",
                "قرارداد مشاهده‌شده: {payDrivers, callback} با camelCase؛ builder ابتدا invoiceId را می‌سازد و wrapper پیش از ارسال آن را حذف می‌کند",
                "پاسخ شامل url؛ تسویه واقعی و موفقیت UNVERIFIED",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, false,
                "پرداخت واقعی هرگز اجرا نمی‌شود؛ debited شدن کیف پول و تسویه واقعی UNVERIFIED هستند.", "module 42530 CQ; cart hook 68802"));
        list.add(ep("internal.invoice.delete", "INVOICE", "DELETE", INTERNAL_BASE, "/web/v1/order/invoice/{id}", "PAYABLE_INVOICE",
                "حذف Invoice", "شناسه Invoice در مسیر", "نتیجه حذف؛ UNVERIFIED",
                internalAuth, "STATE_CHANGING", CheckoutEvidence.SOURCE_OBSERVED, true, true, true, false,
                "اجرای واقعی مسدود است.", "module 42530 FT"));

        // Official API comparison / documented gateway
        list.add(ep("official.basket.read", "BASKET", "GET", OFFICIAL_BASE, "/v1/baskets", "BASKET",
                "خواندن سبد رسمی", "query اختیاری refresh (default false) و source_page",
                "BasketResponse با فیلدهای snake_case؛ برخی پاسخ‌ها در snapshot مستند نیستند",
                officialAuth, "READ_ONLY", CheckoutEvidence.VERIFIED_FACT, true, true, true, true,
                "هیچ endpoint رسمی برای افزودن به سبد در snapshot محلی یافت نشد.", "reports/openai_document.json + SDK"));
        list.add(ep("official.invoice.payable", "INVOICE", "GET", OFFICIAL_BASE, "/v1/invoices/payable", "PAYABLE_INVOICE",
                "خواندن Invoiceهای قابل پرداخت رسمی", "query الزامی page و per_page",
                "schema پاسخ در snapshot محلی {} است؛ شکل بدنه UNVERIFIED",
                officialAuth, "READ_ONLY", CheckoutEvidence.VERIFIED_FACT, true, true, true, true,
                "شکل بدنه پاسخ و رابطه با Invoiceهای داخلی UNVERIFIED است.", "OpenAPI get_payable_invoices_v2_invoice_payable_get"));
        list.add(ep("official.invoice.unpaid", "INVOICE", "GET", OFFICIAL_BASE, "/v1/invoices/unpaid", "PAYABLE_INVOICE",
                "خواندن Invoiceهای پرداخت‌نشده رسمی",
                "query اختیاری invoice_id، status (saleable|payable|unpaid)، page، per_page، sort",
                "schema پاسخ در snapshot محلی {} است؛ شکل بدنه UNVERIFIED",
                officialAuth, "READ_ONLY", CheckoutEvidence.VERIFIED_FACT, true, true, true, true,
                "شکل بدنه پاسخ UNVERIFIED است.", "OpenAPI get_payable_invoices_v2_invoice_unpaid_get"));
        list.add(ep("official.invoice.payment", "PAYMENT", "POST", OFFICIAL_BASE, "/v1/invoices/{invoice_id}/payments", "PAYMENT",
                "پرداخت Invoice رسمی",
                "CreatePaymentRequestModel: pay_drivers (map<string,{amount>=0, option_code?}>), callback الزامی؛ option_code، national_id، pay_for_pro_subscription اختیاری",
                "schema پاسخ 200 برابر {} است؛ بدنه پاسخ UNVERIFIED",
                officialAuth, "STATE_CHANGING", CheckoutEvidence.VERIFIED_FACT, true, true, true, false,
                "کلید wallet در pay_drivers مستند نیست و پرداخت واقعی مسدود است.", "OpenAPI create_payment_v2_invoice__invoice_id__payment_post"));
        list.add(ep("official.wallet.balance", "WALLET", "POST", OFFICIAL_BASE, "/v1/users/{user_id}/balance", "WALLET",
                "خواندن موجودی کیف پول رسمی (HTTP POST)",
                "بدنه {filters: BalanceFilter[]}؛ فیلدهای filter شامل cash، settleable، vendor، customer، gold، salam_tamin",
                "array<int>؛ واحد و ترتیب عناصر UNVERIFIED است",
                officialAuth + "؛ scope customer.wallet.read", "READ_SEMANTICS_POST_BLOCKED", CheckoutEvidence.VERIFIED_FACT, true, true, true, false,
                "با وجود معنای خواندنی، متد HTTP POST است و در حالت live-read-only مسدود می‌شود.", "OpenAPI balance_v2_user__user_id__balance_post"));
        list.add(ep("official.wallet.spend-credit", "WALLET", "POST", OFFICIAL_BASE, "/v1/users/{user_id}/expenses", "WALLET",
                "ثبت مصرف اعتبار (Spend Credit)",
                "فیلدهای الزامی: reference_id>0، amount>0، description؛ اختیاری: reason_id، types، settleable، references، first_spent_from_cash",
                "SpendResponse؛ معنای marketplace فیلدها UNVERIFIED است",
                officialAuth + "؛ scope customer.wallet.write", "STATE_CHANGING", CheckoutEvidence.VERIFIED_FACT, true, true, true, false,
                "جایگزین پرداخت Invoice نیست؛ reason_id/type/references meanings نامشخص و هرگونه فراخوانی واقعی ممنوع است.",
                "OpenAPI wallet_402c5a_Body_spend_credit_v2_user__user_id__spend_post"));
        list.add(ep("official.customer-orders.list", "CUSTOMER_ORDERS", "GET", OFFICIAL_BASE, "/v1/customer-orders", "VERIFICATION",
                "خواندن فهرست سفارش‌های مشتری برای تأیید",
                "query اختیاری per_page و sort (در کد موجود per_page=20&sort=paid_at:desc استفاده شده است)",
                "OrdersResponse {data[], next_cursor?, previous_cursor?}؛ فیلدهای خلاصه شامل id، amount، paid_at و ...",
                officialAuth + "؛ scope customer.order.read", "READ_ONLY", CheckoutEvidence.VERIFIED_FACT, true, true, true, true,
                "اتصال Invoice داخلی/Factor به سفارش مشتری UNVERIFIED است.", "OpenAPI customer_list_orders_v3_customer_orders_get"));
        list.add(ep("official.customer-orders.get", "CUSTOMER_ORDERS", "GET", OFFICIAL_BASE, "/v1/customer-orders/{order_id}", "VERIFICATION",
                "خواندن جزئیات سفارش مشتری برای تأیید", "شناسه سفارش در مسیر",
                "OrderResponse شامل amount، paid_at، created_at، customer، parcels و ...",
                officialAuth + "؛ scope customer.order.read", "READ_ONLY", CheckoutEvidence.VERIFIED_FACT, true, true, true, true,
                "این خواندن فقط برای تأیید است و ایجاد سفارش را ثابت نمی‌کند.", "OpenAPI customer_order_details_v3_customer_orders__order_id__get"));
        list.add(ep("official.pay-methods", "PAYMENT", "GET", OFFICIAL_BASE, "/v1/pay/methods", "PAYMENT",
                "خواندن روش‌های پرداخت رسمی", "query اختیاری include_disabled",
                "فهرست روش‌های پرداخت؛ شکل کامل پاسخ در snapshot UNVERIFIED است",
                officialAuth, "READ_ONLY", CheckoutEvidence.VERIFIED_FACT, true, true, true, true,
                "پاسخ زنده تأیید نشده است.", "OpenAPI get_methods_v1_pay_methods_get"));

        return List.copyOf(list);
    }

    private static CheckoutEndpoint ep(String id, String category, String method, String baseUrl, String path,
                                       String stage, String purpose, String payloadDescription, String responseDescription,
                                       String authentication, String sideEffect, CheckoutEvidence evidence,
                                       boolean builderSupported, boolean mockSupported,
                                       boolean liveAllowed, boolean stateChangingFalseGuard,
                                       String limitation, String sourceReference) {
        // stateChangingFalseGuard is intentionally unused; liveAllowed is computed by callers from method/sideEffect
        // to keep the table reviewable and avoid accidental enabling of a mutation.
        boolean live = liveAllowed && "READ_ONLY".equals(sideEffect) && "GET".equals(method);
        String implementation = builderSupported ? "REQUEST_BUILDER_IMPLEMENTED" : "SOURCE_OBSERVED_UNSUPPORTED";
        String testStatus = builderSupported && mockSupported ? "MOCK_TESTED" : "NOT_TESTED";
        return new CheckoutEndpoint(id, category, method, baseUrl, path, stage, purpose,
                payloadDescription, responseDescription, authentication, sideEffect, evidence,
                implementation, testStatus, live, builderSupported, mockSupported, limitation, sourceReference);
    }
}
