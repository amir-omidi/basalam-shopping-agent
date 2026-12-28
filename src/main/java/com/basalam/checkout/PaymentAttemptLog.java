package com.basalam.checkout;

import com.basalam.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Local append-only log of payment attempts. It is written before any payment call and
 * is used as a duplicate-payment guard. No secrets or personal data are stored here.
 */
public class PaymentAttemptLog {
    public static final String STARTED = "ATTEMPT_STARTED";
    public static final String CALL_RETURNED = "CALL_RETURNED";
    public static final String PENDING_REDIRECT = "PENDING_REDIRECT";
    public static final String SUCCESS = "SUCCESS";
    public static final String FAILED = "FAILED";
    public static final String UNKNOWN = "UNKNOWN";
    public static final String UNVERIFIED = "UNVERIFIED";

    private static final Set<String> BLOCKING = Set.of(STARTED, CALL_RETURNED, PENDING_REDIRECT, SUCCESS, UNKNOWN, UNVERIFIED);

    private final Path path;

    public PaymentAttemptLog(Path path) {
        this.path = path;
    }

    public synchronized void append(Attempt attempt) {
        try {
            Path absolute = path.toAbsolutePath();
            if (absolute.getParent() != null) {
                Files.createDirectories(absolute.getParent());
            }
            Files.writeString(absolute, Json.write(attempt) + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new CheckoutException("نوشتن گزارش محلی تلاش پرداخت ممکن نشد؛ پرداخت متوقف شد.", e);
        }
    }

    public synchronized List<Attempt> readAll() {
        if (!Files.exists(path)) {
            return List.of();
        }
        try {
            List<Attempt> out = new ArrayList<>();
            for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                try {
                    out.add(Json.MAPPER.readValue(line, Attempt.class));
                } catch (IOException ignored) {
                    // Ignore corrupt trailing line but keep the log file intact.
                }
            }
            return out;
        } catch (IOException e) {
            return List.of();
        }
    }

    public synchronized boolean hasBlockingAttempt(long invoiceId) {
        for (Attempt a : readAll()) {
            if (a.invoiceId() == invoiceId && BLOCKING.contains(a.status())) {
                return true;
            }
        }
        return false;
    }

    public synchronized boolean hasSuccessfulAttempt(long invoiceId) {
        for (Attempt a : readAll()) {
            if (a.invoiceId() == invoiceId && (SUCCESS.equals(a.status()) || PENDING_REDIRECT.equals(a.status()))) {
                return true;
            }
        }
        return false;
    }

    public Path path() {
        return path;
    }

    public record Attempt(
            long timestampMs,
            String sessionId,
            long invoiceId,
            Long amountRaw,
            String unit,
            String status,
            String message
    ) {}
}
