package com.basalam.agent;

import com.basalam.util.CancellationToken;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Per-session success cache with in-flight sharing for read-only API calls.
 * Failures are never cached; completed values are stored through the supplied snapshot function.
 * Cancelling the returned future promptly removes the in-flight entry and propagates cancellation
 * to the underlying executor task (interrupting a running loader).
 */
final class SessionReadCache<K, V> {
    record SearchKey(String q, int rows, int start, Integer cursor) {
        SearchKey {
            Objects.requireNonNull(q, "q");
        }
    }

    /**
     * @param reused    true when the value came from a completed cache entry or an already in-flight load
     * @param scheduled true when this call submitted new work to the executor
     */
    record Loaded<V>(CompletableFuture<V> future, boolean reused, boolean scheduled) {}

    private final Object lock = new Object();
    private final Map<K, V> completed = new HashMap<>();
    private final Map<K, CompletableFuture<V>> inFlight = new HashMap<>();

    Loaded<V> getOrLoad(K key, Supplier<V> loader, Function<V, V> snapshot,
                        AgentToolExecutor executor) {
        return getOrLoad(key, loader, snapshot, executor, CancellationToken.none());
    }

    Loaded<V> getOrLoad(K key, Supplier<V> loader, Function<V, V> snapshot,
                        AgentToolExecutor executor, CancellationToken cancellation) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(executor, "executor");
        CancellationToken token = cancellation == null ? CancellationToken.none() : cancellation;

        AtomicReference<CompletableFuture<?>> submissionFuture = new AtomicReference<>();
        CompletableFuture<V> result = new CompletableFuture<V>() {
            @Override
            public boolean cancel(boolean mayInterruptIfRunning) {
                boolean cancelled;
                synchronized (lock) {
                    if (inFlight.get(key) == this) {
                        inFlight.remove(key);
                    }
                    cancelled = super.cancel(mayInterruptIfRunning);
                }
                if (cancelled) {
                    CompletableFuture<?> submitted = submissionFuture.get();
                    if (submitted != null) {
                        submitted.cancel(true);
                    }
                }
                return cancelled;
            }
        };
        synchronized (lock) {
            if (completed.containsKey(key)) {
                return new Loaded<>(CompletableFuture.completedFuture(completed.get(key)), true, false);
            }
            CompletableFuture<V> existing = inFlight.get(key);
            if (existing != null) {
                return new Loaded<>(existing, true, false);
            }
            inFlight.put(key, result);
        }

        AgentToolExecutor.Submission<V> submission = executor.submit(() -> {
            V value = snapshot.apply(loader.get());
            if (token.isCancelled() || Thread.currentThread().isInterrupted()) {
                throw new CancellationException("tool execution cancelled");
            }
            synchronized (lock) {
                boolean current = inFlight.get(key) == result;
                if (!token.isCancelled() && !result.isCancelled() && !result.isDone()) {
                    boolean completedNow = result.complete(value);
                    // Late work after a deadline/interrupt cancellation must not mutate abandoned session state.
                    if (completedNow && current && !result.isCancelled() && !token.isCancelled()) {
                        completed.put(key, value);
                    }
                }
                if (current) {
                    inFlight.remove(key);
                }
            }
            return value;
        }, token);
        submissionFuture.set(submission.future());
        if (result.isCancelled()) {
            submission.future().cancel(true);
        }

        CompletableFuture<V> submitted = submission.future();
        submitted.whenComplete((value, error) -> {
            if (error != null) {
                synchronized (lock) {
                    if (inFlight.get(key) == result) {
                        inFlight.remove(key);
                    }
                    if (!result.isCancelled() && !result.isDone()) {
                        result.completeExceptionally(unwrap(error));
                    }
                }
            }
        });
        return new Loaded<>(result, false, submission.accepted());
    }

    void clear() {
        synchronized (lock) {
            completed.clear();
            inFlight.clear();
        }
    }

    boolean hasCachedOrInFlight(K key) {
        synchronized (lock) {
            return completed.containsKey(key) || inFlight.containsKey(key);
        }
    }

    private static Throwable unwrap(Throwable error) {
        if (error instanceof CompletionException && error.getCause() != null) {
            return error.getCause();
        }
        return error;
    }
}
