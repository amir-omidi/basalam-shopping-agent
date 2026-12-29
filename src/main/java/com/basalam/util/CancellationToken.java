package com.basalam.util;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * Cooperative cancellation/deadline context shared between the agent loop, tool executor,
 * cache loaders and the HTTP retry loop. Cancellation is best-effort: callers must still
 * interrupt blocking tasks and clamp transport timeouts.
 */
public final class CancellationToken {
    private static final CancellationToken NONE = new CancellationToken(null);

    private final LongSupplier remainingMsSupplier;
    private final AtomicBoolean cancelled = new AtomicBoolean();

    public CancellationToken(LongSupplier remainingMsSupplier) {
        this.remainingMsSupplier = remainingMsSupplier;
    }

    public static CancellationToken none() {
        return NONE;
    }

    public void cancel() {
        cancelled.set(true);
    }

    public boolean isExplicitlyCancelled() {
        return cancelled.get();
    }

    /**
     * Remaining hard budget in milliseconds, or {@link Long#MAX_VALUE} when unbounded.
     */
    public long remainingMs() {
        if (remainingMsSupplier == null) {
            return Long.MAX_VALUE;
        }
        long remaining = remainingMsSupplier.getAsLong();
        return Math.max(0, remaining);
    }

    public boolean isCancelled() {
        return cancelled.get() || (remainingMsSupplier != null && remainingMs() <= 0);
    }
}
