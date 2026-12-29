package com.basalam.util;

import com.basalam.basalam.BasalamException;
import com.basalam.llm.LlmException;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

/**
 * Centralized, allowlisted user/tool error messages.
 * Raw exception messages, provider response bodies, stack traces, paths, and secrets
 * must never be copied into tool results, session errors, or HTTP responses.
 */
public final class ErrorSanitizer {
    private ErrorSanitizer() {}

    public static String toolError(Throwable error) {
        Throwable cause = unwrap(error);
        if (cause instanceof BasalamException be) {
            return basalamToolError(be);
        }
        if (cause instanceof LlmException le) {
            return llmToolError(le);
        }
        if (cause instanceof TimeoutException) {
            return "tool execution timed out.";
        }
        if (cause instanceof InterruptedException) {
            return "tool execution interrupted.";
        }
        if (cause instanceof CancellationException) {
            return "tool execution cancelled.";
        }
        return "tool execution failed";
    }

    public static String llmUserMessage(Throwable error) {
        Throwable cause = unwrap(error);
        String reason;
        if (cause instanceof LlmException le) {
            reason = llmReason(le);
        } else if (cause instanceof TimeoutException) {
            reason = "مهلت پاسخ مدل تمام شد.";
        } else if (cause instanceof InterruptedException) {
            reason = "درخواست به مدل زبانی لغو شد.";
        } else {
            reason = "خطای ارتباط با مدل زبانی رخ داد.";
        }
        return "ارتباط با مدل زبانی ممکن نشد: " + reason;
    }

    public static String malformedLlmFailure() {
        return "ارتباط با مدل زبانی ممکن نشد: پاسخ مدل نامعتبر بود.";
    }

    public static String truncatedLlmFailure() {
        return "ارتباط با مدل زبانی ممکن نشد: پاسخ مدل ناقص بود.";
    }

    public static String contentFilteredLlmFailure() {
        return "ارتباط با مدل زبانی ممکن نشد: پاسخ مدل توسط فیلتر محتوا مسدود شد.";
    }

    public static String unknownFinishReasonLlmFailure() {
        return "ارتباط با مدل زبانی ممکن نشد: پایان پاسخ مدل قابل تشخیص نبود.";
    }

    public static String unexpectedRequestFailure() {
        return "خطای غیرمنتظره در پردازش درخواست رخ داد.";
    }

    public static String unexpectedReplyFailure() {
        return "خطای غیرمنتظره در ادامه جست‌وجو رخ داد.";
    }

    public static String interruptedRequestFailure() {
        return "پردازش درخواست لغو شد.";
    }

    public static String unexpectedCheckoutFailure() {
        return "خطای غیرمنتظره در بررسی فاکتور رخ داد.";
    }

    public static String unexpectedPaymentFailure() {
        return "خطای غیرمنتظره در پرداخت رخ داد.";
    }

    public static String unexpectedPaymentVerificationFailure() {
        return "خطای غیرمنتظره در بررسی وضعیت پرداخت رخ داد.";
    }

    public static String publicServerError() {
        return "خطای داخلی سرور رخ داد.";
    }

    public static String publicValidationMessage(IllegalArgumentException error, String fallback) {
        String message = error == null ? null : error.getMessage();
        return safeDisplayMessage(message, fallback);
    }

    public static String safeDisplayMessage(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String sanitized = sanitizeDisplayText(raw);
        return sanitized.isBlank() ? fallback : sanitized;
    }

    private static String basalamToolError(BasalamException error) {
        return switch (error.kind()) {
            case AUTH -> "Basalam authentication failed (401). Check BASALAM_ACCESS_TOKEN (or legacy BASALAM_TOKEN).";
            case FORBIDDEN -> "Basalam access forbidden (403). Required scope may be missing.";
            case CONFIG -> "Basalam configuration error. Check Basalam settings.";
            case TIMEOUT -> "Basalam request timed out.";
            case NETWORK -> "Basalam network error.";
            case PARSE -> "Basalam response shape could not be parsed.";
            case NOT_ALLOWED -> "Endpoint is not allow-listed.";
            default -> "Basalam HTTP error: " + error.statusCode();
        };
    }

    private static String llmToolError(LlmException error) {
        return "LLM error: " + llmReason(error);
    }

    private static String llmReason(LlmException error) {
        String code = error.errorCode() == null ? "" : error.errorCode();
        int status = error.statusCode();
        if ("malformed_response".equals(code)) {
            return "پاسخ مدل نامعتبر بود.";
        }
        if ("timeout".equals(code) || "connection_timeout".equals(code)) {
            return "مهلت پاسخ مدل تمام شد.";
        }
        if ("interrupted".equals(code)) {
            return "درخواست به مدل زبانی لغو شد.";
        }
        if ("network_error".equals(code)) {
            return "ارتباط شبکه با مدل زبانی برقرار نشد.";
        }
        if (status == 401 || "authentication_error".equals(code)) {
            return "احراز هویت مدل زبانی ناموفق بود.";
        }
        if (status == 402 || "tokens_exhausted".equals(code)) {
            return "سهمیه یا اعتبار مدل زبانی تمام شده است.";
        }
        if (status == 403 || "permission_error".equals(code)) {
            return "دسترسی به مدل زبانی مجاز نیست.";
        }
        if (status == 404 || "model_not_found".equals(code)) {
            return "مدل یا منبع مدل زبانی پیدا نشد.";
        }
        if (status == 429 || "rate_limit_exceeded".equals(code)) {
            return "محدودیت نرخ درخواست مدل زبانی فعال است.";
        }
        if (status >= 500 || "provider_error".equals(code)) {
            return "سرویس‌دهنده مدل زبانی خطا برگرداند.";
        }
        if (status > 0) {
            return "درخواست مدل زبانی با خطای HTTP " + status + " ناموفق بود.";
        }
        return "درخواست مدل زبانی ناموفق بود.";
    }

    public static Throwable unwrap(Throwable error) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth < 4) {
            if (current instanceof CompletionException || current instanceof ExecutionException) {
                if (current.getCause() == null || current.getCause() == current) {
                    break;
                }
                current = current.getCause();
                depth++;
                continue;
            }
            break;
        }
        return current == null ? new RuntimeException("unknown") : current;
    }

    private static String sanitizeDisplayText(String raw) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < raw.length() && out.length() < 300; i++) {
            char c = raw.charAt(i);
            if (c == '\r' || c == '\n' || c == '\t') {
                out.append(' ');
            } else if (!Character.isISOControl(c)) {
                out.append(c);
            }
        }
        String cleaned = out.toString().strip();
        cleaned = cleaned.replaceAll("(?i)Bearer\\s+\\S+", "Bearer [REDACTED]");
        cleaned = cleaned.replaceAll("(?i)(access_token|refresh_token|token|api[_-]?key|password|secret)\\s*[=:]\\s*\\S+", "$1=[REDACTED]");
        return cleaned;
    }
}
