package com.basalam.agent;

import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Shared, bounded executor for asynchronous read-only tool work.
 * Owned by one ShoppingAgent; close it only when that agent is shutting down.
 */
final class AgentToolExecutor implements AutoCloseable {
    static final String CAPACITY_ERROR = "tool execution capacity reached; try fewer parallel tool calls";
    static final String SHUTDOWN_ERROR = "tool execution cancelled; agent is shutting down";

    static final class RejectedException extends RuntimeException {
        RejectedException(String message) {
            super(message);
        }
    }

    record Submission<T>(CompletableFuture<T> future, boolean accepted) {}

    private final ThreadPoolExecutor executor;
    private final Set<CompletableFuture<?>> active = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicLong rejectedCount = new AtomicLong();
    private final Object lifecycleLock = new Object();
    private final int maxConcurrent;
    private final int queueCapacity;

    AgentToolExecutor(int maxConcurrent, int queueCapacity) {
        if (maxConcurrent < 1) {
            throw new IllegalArgumentException("maxConcurrentToolExecutions must be positive");
        }
        if (queueCapacity < 1) {
            throw new IllegalArgumentException("toolExecutionQueueCapacity must be positive");
        }
        this.maxConcurrent = maxConcurrent;
        this.queueCapacity = queueCapacity;
        AtomicInteger threadNumber = new AtomicInteger(1);
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "shopping-agent-tool-" + threadNumber.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
        this.executor = new ThreadPoolExecutor(
                maxConcurrent, maxConcurrent,
                30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                factory,
                new ThreadPoolExecutor.AbortPolicy());
        this.executor.allowCoreThreadTimeOut(true);
    }

    <T> Submission<T> submit(Supplier<T> task) {
        CompletableFuture<T> future = new CompletableFuture<>();
        synchronized (lifecycleLock) {
            if (closed.get() || executor.isShutdown()) {
                rejectedCount.incrementAndGet();
                future.completeExceptionally(new RejectedException(SHUTDOWN_ERROR));
                return new Submission<>(future, false);
            }
            active.add(future);
            try {
                executor.execute(() -> {
                    if (future.isDone()) {
                        active.remove(future);
                        return;
                    }
                    try {
                        future.complete(task.get());
                    } catch (Throwable error) {
                        future.completeExceptionally(error);
                    } finally {
                        active.remove(future);
                    }
                });
                return new Submission<>(future, true);
            } catch (RejectedExecutionException rejected) {
                active.remove(future);
                rejectedCount.incrementAndGet();
                String message = closed.get() || executor.isShutdown() ? SHUTDOWN_ERROR : CAPACITY_ERROR;
                future.completeExceptionally(new RejectedException(message));
                return new Submission<>(future, false);
            }
        }
    }

    int maxConcurrent() {
        return maxConcurrent;
    }

    int queueCapacity() {
        return queueCapacity;
    }

    boolean isShutdown() {
        return executor.isShutdown();
    }

    long rejectedCount() {
        return rejectedCount.get();
    }

    @Override
    public void close() {
        synchronized (lifecycleLock) {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            RejectedException cancelled = new RejectedException(SHUTDOWN_ERROR);
            for (CompletableFuture<?> future : active) {
                future.completeExceptionally(cancelled);
            }
            executor.shutdownNow();
        }
        active.clear();
    }
}
