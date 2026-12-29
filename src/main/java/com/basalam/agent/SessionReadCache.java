package com.basalam.agent;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Per-session success cache with in-flight sharing for read-only API calls.
 * Failures are never cached; completed values are stored through the supplied snapshot function.
 */
final class SessionReadCache<K, V> {
    record SearchKey(String q, int rows, int start) {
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
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(executor, "executor");

        CompletableFuture<V> result = new CompletableFuture<>();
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
            boolean cancelled;
            synchronized (lock) {
                cancelled = result.isCancelled();
                if (inFlight.get(key) == result) {
                    inFlight.remove(key);
                    // Late work after a deadline/interrupt cancellation must not mutate abandoned session state.
                    if (!cancelled) {
                        completed.put(key, value);
                    }
                }
            }
            if (!cancelled) {
                result.complete(value);
            }
            return value;
        });

        CompletableFuture<V> submitted = submission.future();
        submitted.whenComplete((value, error) -> {
            if (error != null) {
                synchronized (lock) {
                    if (inFlight.get(key) == result) {
                        inFlight.remove(key);
                    }
                }
                result.completeExceptionally(unwrap(error));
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

    private static Throwable unwrap(Throwable error) {
        if (error instanceof CompletionException && error.getCause() != null) {
            return error.getCause();
        }
        return error;
    }
}
