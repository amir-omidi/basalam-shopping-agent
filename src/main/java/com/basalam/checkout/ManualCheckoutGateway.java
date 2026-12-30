package com.basalam.checkout;

import com.basalam.basalam.BasalamApi;
import com.basalam.basalam.BasalamException;
import com.basalam.basalam.ProductUrl;
import com.basalam.config.AppConfig;
import com.basalam.model.CustomerOrder;
import com.basalam.model.Invoice;
import com.basalam.model.PaymentCallResult;
import com.basalam.model.Product;
import com.basalam.model.WalletBalance;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Real-API checkout helper. Basalam exposes no cart/order creation endpoint, so the user
 * adds the product and creates an unpaid order manually; the agent then reads invoices.
 */
public class ManualCheckoutGateway implements CheckoutGateway {
    private final BasalamApi api;
    private final AppConfig config;

    public ManualCheckoutGateway(BasalamApi api, AppConfig config) {
        this.api = api;
        this.config = config;
    }

    @Override
    public boolean isMock() {
        return false;
    }

    @Override
    public CheckoutStart beginCheckout(Product product) {
        String link = ProductUrl.validateOrNull(product.productUrl());
        String linkLine = link != null
                ? "لینک محصول: " + link
                : "لینک محصول در پاسخ API موجود نبود (شناسه محصول: " + product.id() + ").";
        String instructions = "این محصول را در سایت باسلام به سبد خرید اضافه کنید و سفارش را ثبت کنید، اما پرداخت را انجام ندهید. " +
                "سپس دکمه «بررسی فاکتورها» را بزنید تا فاکتور پرداخت‌نشده شما خوانده و با این محصول تطبیق داده شود.\n" + linkLine;
        return new CheckoutStart(instructions, link);
    }

    @Override
    public Invoice loadInvoiceForProduct(Product product) {
        ExecutorService pool = Executors.newCachedThreadPool();
        try {
            CompletableFuture<List<Invoice>> unpaidFuture = CompletableFuture.supplyAsync(api::getUnpaidInvoices, pool);
            CompletableFuture<List<Invoice>> payableFuture = CompletableFuture.supplyAsync(api::getPayableInvoices, pool);
            List<Invoice> all = new ArrayList<>();
            Throwable firstError = null;
            try {
                all.addAll(unpaidFuture.join());
            } catch (CompletionException e) {
                firstError = e.getCause() == null ? e : e.getCause();
            }
            try {
                all.addAll(payableFuture.join());
            } catch (CompletionException e) {
                if (firstError == null) {
                    firstError = e.getCause() == null ? e : e.getCause();
                }
            }
            for (Invoice invoice : all) {
                if (invoice.matchesProduct(product.id())) {
                    if (invoice.amount() == null || invoice.amount() <= 0) {
                        throw new CheckoutException("فاکتور پیدا شد اما مبلغ آن خوانا نیست؛ شکل پاسخ فاکتور باید در Phase 0 تأیید شود.");
                    }
                    return invoice;
                }
            }
            if (all.isEmpty() && firstError != null) {
                throw new CheckoutException("خواندن فاکتورهای پرداخت‌نشده ممکن نشد: " + readableError(firstError) +
                        " (شکل پاسخ فاکتورها باید در Phase 0 تأیید شود.)");
            }
            String suffix = firstError == null ? "" : " (یک درخواست خواندن ناموفق بود: " + readableError(firstError) + ")";
            throw new CheckoutException("فاکتور پرداخت‌نشده‌ای برای این محصول پیدا نشد. اگر سفارش را ثبت کرده‌اید، چند لحظه بعد دوباره بررسی کنید. " +
                    "خوانا بودن فاکتورها باید در Phase 0 تأیید شود." + suffix);
        } catch (CheckoutException e) {
            throw e;
        } catch (Exception e) {
            throw new CheckoutException("خطا در خواندن فاکتورها: " + readableError(unwrap(e)), e);
        } finally {
            pool.shutdownNow();
        }
    }

    @Override
    public WalletBalance loadWalletBalance() {
        try {
            long userId = api.getMe().id();
            return api.getWalletBalance(userId);
        } catch (BasalamException e) {
            throw new CheckoutException("خواندن موجودی کیف پول ممکن نشد: " + readableError(e), e);
        }
    }

    @Override
    public PaymentResult pay(Invoice invoice, Product product) {
        if (!config.realPaymentReady()) {
            return PaymentResult.failed("پرداخت واقعی غیرفعال یا ناقص است. تنظیمات لازم: " +
                    String.join("، ", config.missingRealPaymentSettings()));
        }
        if (invoice.amount() == null || invoice.amount() <= 0) {
            return PaymentResult.failed("مبلغ فاکتور مشخص نیست.");
        }
        try {
            PaymentCallResult result = api.createPayment(invoice.id(), config.payDriver, invoice.amount(), config.paymentCallback);
            if (result.redirectUrl() != null && !result.redirectUrl().isBlank()) {
                return PaymentResult.redirect(result.redirectUrl(), "برای تکمیل پرداخت به لینک هدایت‌شده بروید، سپس وضعیت را بررسی کنید.");
            }
            return PaymentResult.success("درخواست پرداخت ارسال شد؛ در انتظار تأیید خواندنی از باسلام.");
        } catch (BasalamException e) {
            if (e.kind() == BasalamException.Kind.TIMEOUT || e.kind() == BasalamException.Kind.NETWORK) {
                return PaymentResult.unknown("نتیجه پرداخت به‌دلیل قطعی ارتباط نامشخص است. پرداخت مجدد انجام نمی‌شود؛ ابتدا وضعیت را بررسی کنید.");
            }
            return PaymentResult.failed("پرداخت ناموفق بود: " + readableError(e));
        }
    }

    @Override
    public boolean verifyPaid(Invoice invoice, Product product, long notBeforeMs) {
        if (invoice == null || product == null) {
            return false;
        }
        try {
            List<Invoice> unpaid = api.getUnpaidInvoice(invoice.id());
            for (Invoice inv : unpaid) {
                if (inv.id() == invoice.id()) {
                    return false;
                }
            }
            List<Invoice> payable = api.getPayableInvoices();
            for (Invoice inv : payable) {
                if (inv.id() == invoice.id()) {
                    return false;
                }
            }
            List<CustomerOrder> orders = api.getCustomerOrders();
            for (CustomerOrder order : orders) {
                if (!order.isPaid() || !order.containsProduct(product.id())) {
                    continue;
                }
                if (invoice.amount() != null && order.amount() != null && !invoice.amount().equals(order.amount())) {
                    continue;
                }
                Long paidAtMs = parsePaidAt(order.paidAt());
                if (paidAtMs != null && paidAtMs + 5 * 60 * 1000L < notBeforeMs) {
                    continue;
                }
                return true;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private static Long parsePaidAt(String paidAt) {
        if (paidAt == null || paidAt.isBlank()) return null;
        String v = paidAt.trim();
        try {
            return java.time.Instant.parse(v).toEpochMilli();
        } catch (Exception ignored) {
            // try next format
        }
        try {
            return java.time.OffsetDateTime.parse(v).toInstant().toEpochMilli();
        } catch (Exception ignored) {
            // try next format
        }
        try {
            return java.time.LocalDateTime.parse(v).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Throwable unwrap(Throwable e) {
        if (e instanceof CompletionException && e.getCause() != null) {
            return e.getCause();
        }
        return e;
    }

    private static String readableError(Throwable e) {
        if (e instanceof BasalamException be) {
            return switch (be.kind()) {
                case AUTH -> "توکن نامعتبر یا دسترسی کافی نیست";
                case FORBIDDEN -> "دسترسی لازم (مثلاً customer.order.read یا کیف پول) وجود ندارد";
                case TIMEOUT -> "مهلت درخواست تمام شد";
                case NETWORK -> "ارتباط شبکه برقرار نشد";
                case PARSE -> "شکل پاسخ API قابل تشخیص نبود";
                case CONFIG -> "تنظیمات باسلام نامعتبر یا ناقص است";
                case NOT_ALLOWED -> "این درخواست برای API باسلام مجاز نیست";
                default -> be.statusCode() > 0
                        ? "خطای HTTP باسلام (" + be.statusCode() + ")"
                        : "خطای باسلام";
            };
        }
        return "خطای ناشناخته";
    }
}
