package com.basalam.util;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * Cooperative cancellation/deadline context shared between the agent loop, tool executor,
 * cache loaders and the HTTP retry loop. Cancellation is best-effort: callers must still
 * interrupt blocking tasks and clamp transport timeouts.
 */
public final class CancellationToken {
    private static final CancellationToken NONE = new CancellationToken(null, true);

    private final LongSupplier remainingMsSupplier;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final boolean immutableNoop;

    public CancellationToken(LongSupplier remainingMsSupplier) {
        this(remainingMsSupplier, false);
    }

    private CancellationToken(LongSupplier remainingMsSupplier, boolean immutableNoop) {
        this.remainingMsSupplier = remainingMsSupplier;
        this.immutableNoop = immutableNoop;
    }

    /**
     * Shared unbounded, never-cancelled token. It is immutable: calling {@link #cancel()}
     * on it is a no-op and can never poison other callers using {@link #none()}.
     */
    public static CancellationToken none() {
        return NONE;
    }

    public void cancel() {
        if (!immutableNoop) {
            cancelled.set(true);
        }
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
