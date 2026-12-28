package com.basalam.checkout;

import com.basalam.config.AppConfig;
import com.basalam.config.PriceUnit;
import com.basalam.model.Invoice;
import com.basalam.model.Product;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Enforces payment guards: confirmation bound to exact invoice+amount, real-payment
 * switch, max amount, budget, local attempt log and no automatic retry.
 */
public class PaymentService {
    public enum OutcomeStatus {
        PAID,
        PENDING_REDIRECT,
        UNVERIFIED,
        FAILED,
        REJECTED_NEEDS_RECONFIRMATION,
        REJECTED_DUPLICATE,
        REJECTED_DISABLED,
        REJECTED_LIMIT,
        REJECTED_EXPIRED
    }

    public record PaymentOutcome(OutcomeStatus status, String message, String redirectUrl) {}

    public record PendingConfirmation(
            String confirmationId,
            String sessionId,
            long invoiceId,
            long amountRaw,
            long productId,
            long createdAtMs,
            long expiresAtMs
    ) {}

    private static final long CONFIRMATION_TTL_MS = 15 * 60 * 1000L;

    private final AppConfig config;
    private final CheckoutGateway gateway;
    private final PaymentAttemptLog attemptLog;
    private final PriceUnit priceUnit;
    private final Map<String, PendingConfirmation> pending = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    public PaymentService(AppConfig config, CheckoutGateway gateway, PaymentAttemptLog attemptLog) {
        this.config = config;
        this.gateway = gateway;
        this.attemptLog = attemptLog;
        this.priceUnit = config.priceUnit;
    }

    public PendingConfirmation prepareConfirmation(String sessionId, Product product, Invoice invoice) {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        String id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        long now = System.currentTimeMillis();
        PendingConfirmation pc = new PendingConfirmation(
                id, sessionId, invoice.id(), invoice.amount() == null ? -1 : invoice.amount(),
                product.id(), now, now + CONFIRMATION_TTL_MS
        );
        pending.put(id, pc);
        return pc;
    }

    public PendingConfirmation getPending(String confirmationId) {
        return pending.get(confirmationId);
    }

    public PaymentOutcome confirm(String sessionId, String confirmationId, Invoice currentInvoice, Product product, Long budgetToman) {
        return confirm(sessionId, confirmationId, currentInvoice, product, budgetToman, () -> {});
    }

    public PaymentOutcome confirm(String sessionId, String confirmationId, Invoice currentInvoice, Product product,
                                  Long budgetToman, Runnable beforePayCall) {
        PendingConfirmation pc = pending.get(confirmationId);
        if (pc == null) {
            return new PaymentOutcome(OutcomeStatus.REJECTED_NEEDS_RECONFIRMATION, "تأییدیه معتبر نیست؛ لطفاً دوباره تأیید کنید.", null);
        }
        if (System.currentTimeMillis() > pc.expiresAtMs()) {
            pending.remove(confirmationId);
            return new PaymentOutcome(OutcomeStatus.REJECTED_EXPIRED, "زمان تأییدیه تمام شده است؛ لطفاً دوباره تأیید کنید.", null);
        }
        if (currentInvoice == null || currentInvoice.id() != pc.invoiceId()
                || currentInvoice.amount() == null || currentInvoice.amount() != pc.amountRaw()
                || product == null || product.id() != pc.productId()) {
            pending.remove(confirmationId);
            return new PaymentOutcome(OutcomeStatus.REJECTED_NEEDS_RECONFIRMATION,
                    "شناسه یا مبلغ فاکتور تغییر کرده است؛ برای امنیت باید دوباره تأیید کنید.", null);
        }
        if (attemptLog.hasBlockingAttempt(pc.invoiceId())) {
            return new PaymentOutcome(OutcomeStatus.REJECTED_DUPLICATE,
                    "برای این فاکتور قبلاً تلاش پرداخت ثبت شده است؛ پرداخت مجدد انجام نمی‌شود.", null);
        }
        if (!gateway.isMock() && !config.realPaymentReady()) {
            return new PaymentOutcome(OutcomeStatus.REJECTED_DISABLED,
                    "پرداخت واقعی غیرفعال یا ناقص است. تنظیمات لازم: " + String.join("، ", config.missingRealPaymentSettings()), null);
        }
        if (currentInvoice.amount() == null || currentInvoice.amount() <= 0) {
            return new PaymentOutcome(OutcomeStatus.REJECTED_LIMIT, "مبلغ فاکتور معتبر نیست.", null);
        }
        if (config.maxPaymentAmountToman > 0
                && !priceUnit.fitsBudget(currentInvoice.amount(), config.maxPaymentAmountToman)) {
            return new PaymentOutcome(OutcomeStatus.REJECTED_LIMIT,
                    "مبلغ نهایی از سقف مجاز پرداخت (MAX_PAYMENT_AMOUNT) بیشتر است.", null);
        }
        if (budgetToman != null && !priceUnit.fitsBudget(currentInvoice.amount(), budgetToman)) {
            return new PaymentOutcome(OutcomeStatus.REJECTED_LIMIT,
                    "مبلغ نهایی از بودجه تعیین‌شده شما بیشتر است.", null);
        }
        // Remove confirmation so it cannot be reused concurrently.
        if (!pending.remove(confirmationId, pc)) {
            return new PaymentOutcome(OutcomeStatus.REJECTED_DUPLICATE, "این تأییدیه قبلاً استفاده شده است.", null);
        }

        // All guards passed; let the caller move its state machine to PAY before any write/log.
        if (beforePayCall != null) {
            beforePayCall.run();
        }

        // Local attempt log is written BEFORE any payment call.
        long startedMs = System.currentTimeMillis();
        attemptLog.append(new PaymentAttemptLog.Attempt(
                startedMs, sessionId, pc.invoiceId(), pc.amountRaw(),
                priceUnit.name(), PaymentAttemptLog.STARTED, "payment call about to start"
        ));

        PaymentResult result;
        try {
            result = gateway.pay(currentInvoice, product);
        } catch (RuntimeException e) {
            // Never retry automatically after an exception/timeout.
            attemptLog.append(new PaymentAttemptLog.Attempt(
                    System.currentTimeMillis(), sessionId, pc.invoiceId(), pc.amountRaw(),
                    priceUnit.name(), PaymentAttemptLog.UNKNOWN, "exception during payment call"
            ));
            return new PaymentOutcome(OutcomeStatus.UNVERIFIED,
                    "نتیجه پرداخت نامشخص است. پرداخت مجدد انجام نمی‌شود؛ ابتدا وضعیت را بررسی کنید.", null);
        }

        if (result == null) {
            attemptLog.append(new PaymentAttemptLog.Attempt(
                    System.currentTimeMillis(), sessionId, pc.invoiceId(), pc.amountRaw(),
                    priceUnit.name(), PaymentAttemptLog.UNKNOWN, "null payment result"
            ));
            return new PaymentOutcome(OutcomeStatus.UNVERIFIED,
                    "نتیجه پرداخت نامشخص است. پرداخت مجدد انجام نمی‌شود؛ ابتدا وضعیت را بررسی کنید.", null);
        }

        switch (result.status()) {
            case FAILED -> {
                attemptLog.append(new PaymentAttemptLog.Attempt(
                        System.currentTimeMillis(), sessionId, pc.invoiceId(), pc.amountRaw(),
                        priceUnit.name(), PaymentAttemptLog.FAILED, "payment call failed"
                ));
                return new PaymentOutcome(OutcomeStatus.FAILED,
                        result.message() == null ? "پرداخت ناموفق بود." : result.message(), null);
            }
            case UNKNOWN -> {
                attemptLog.append(new PaymentAttemptLog.Attempt(
                        System.currentTimeMillis(), sessionId, pc.invoiceId(), pc.amountRaw(),
                        priceUnit.name(), PaymentAttemptLog.UNKNOWN, "payment call outcome unknown"
                ));
                return new PaymentOutcome(OutcomeStatus.UNVERIFIED,
                        result.message() == null ? "نتیجه پرداخت نامشخص است؛ ابتدا وضعیت را بررسی کنید." : result.message(), null);
            }
            case PENDING_REDIRECT -> {
                attemptLog.append(new PaymentAttemptLog.Attempt(
                        System.currentTimeMillis(), sessionId, pc.invoiceId(), pc.amountRaw(),
                        priceUnit.name(), PaymentAttemptLog.PENDING_REDIRECT, "redirect required"
                ));
                return new PaymentOutcome(OutcomeStatus.PENDING_REDIRECT,
                        result.message() == null ? "برای تکمیل پرداخت به لینک هدایت‌شده بروید." : result.message(),
                        result.redirectUrl());
            }
            case SUCCESS -> {
                attemptLog.append(new PaymentAttemptLog.Attempt(
                        System.currentTimeMillis(), sessionId, pc.invoiceId(), pc.amountRaw(),
                        priceUnit.name(), PaymentAttemptLog.CALL_RETURNED, "payment call returned success; verifying"
                ));
                boolean verified = false;
                try {
                    verified = gateway.verifyPaid(currentInvoice, product, startedMs);
                } catch (RuntimeException ignored) {
                    verified = false;
                }
                if (verified) {
                    attemptLog.append(new PaymentAttemptLog.Attempt(
                            System.currentTimeMillis(), sessionId, pc.invoiceId(), pc.amountRaw(),
                            priceUnit.name(), PaymentAttemptLog.SUCCESS, "paid verified by read"
                    ));
                    return new PaymentOutcome(OutcomeStatus.PAID, "پرداخت با موفقیت تأیید شد.", result.redirectUrl());
                }
                attemptLog.append(new PaymentAttemptLog.Attempt(
                        System.currentTimeMillis(), sessionId, pc.invoiceId(), pc.amountRaw(),
                        priceUnit.name(), PaymentAttemptLog.UNVERIFIED, "payment returned but read did not confirm"
                ));
                return new PaymentOutcome(OutcomeStatus.UNVERIFIED,
                        "پاسخ پرداخت دریافت شد اما تأیید خواندنی هنوز کامل نیست؛ وضعیت را بررسی کنید.", result.redirectUrl());
            }
        }
        return new PaymentOutcome(OutcomeStatus.FAILED, "وضعیت پرداخت ناشناخته است.", null);
    }

    /**
     * Read-only verification path, used after a redirect or timeout. Never calls pay again.
     */
    public PaymentOutcome verify(Invoice invoice, Product product, String sessionId) {
        if (invoice == null || product == null) {
            return new PaymentOutcome(OutcomeStatus.UNVERIFIED, "فاکتور یا محصول برای بررسی وضعیت موجود نیست.", null);
        }
        boolean verified;
        long notBeforeMs = lastAttemptStartMs(invoice.id());
        try {
            verified = gateway.verifyPaid(invoice, product, notBeforeMs);
        } catch (RuntimeException e) {
            verified = false;
        }
        if (verified) {
            attemptLog.append(new PaymentAttemptLog.Attempt(
                    System.currentTimeMillis(), sessionId, invoice.id(), invoice.amount(),
                    priceUnit.name(), PaymentAttemptLog.SUCCESS, "paid verified by read"
            ));
            return new PaymentOutcome(OutcomeStatus.PAID, "پرداخت با موفقیت تأیید شد.", null);
        }
        return new PaymentOutcome(OutcomeStatus.UNVERIFIED,
                "هنوز تأیید خواندنی برای پرداخت دریافت نشده است. اگر پرداخت را در مرورگر کامل کرده‌اید، دوباره بررسی کنید.", null);
    }

    private long lastAttemptStartMs(long invoiceId) {
        long latest = 0;
        for (PaymentAttemptLog.Attempt a : attemptLog.readAll()) {
            if (a.invoiceId() == invoiceId && PaymentAttemptLog.STARTED.equals(a.status())) {
                latest = Math.max(latest, a.timestampMs());
            }
        }
        return latest;
    }
}
