package com.basalam.agent;

import com.basalam.util.CancellationToken;

import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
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
 *
 * Cancellation of the returned future interrupts a running worker and prevents a queued
 * (not yet started) task from invoking its supplier.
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

    private static final class TaskHandle<T> {
        final CompletableFuture<T> future;
        private Thread runner;
        private Future<?> queued;
        private boolean cancelled;

        TaskHandle(CompletableFuture<T> future) {
            this.future = future;
        }

        synchronized boolean markStarted() {
            if (cancelled || future.isDone()) {
                return false;
            }
            runner = Thread.currentThread();
            return true;
        }

        synchronized void setQueued(Future<?> queued) {
            this.queued = queued;
            if (cancelled && queued != null) {
                queued.cancel(false);
            }
        }

        void finish() {
            synchronized (this) {
                runner = null;
            }
        }

        void cancelTask() {
            Thread toInterrupt;
            Future<?> queuedToCancel;
            synchronized (this) {
                cancelled = true;
                toInterrupt = runner;
                queuedToCancel = queued;
            }
            if (queuedToCancel != null) {
                queuedToCancel.cancel(false);
            }
            if (toInterrupt != null) {
                toInterrupt.interrupt();
            }
        }

        void abort(Throwable error) {
            Thread toInterrupt;
            Future<?> queuedToCancel;
            synchronized (this) {
                cancelled = true;
                toInterrupt = runner;
                queuedToCancel = queued;
            }
            future.completeExceptionally(error);
            if (queuedToCancel != null) {
                queuedToCancel.cancel(false);
            }
            if (toInterrupt != null) {
                toInterrupt.interrupt();
            }
        }
    }

    private final ThreadPoolExecutor executor;
    private final Set<TaskHandle<?>> active = ConcurrentHashMap.newKeySet();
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
        return submit(task, CancellationToken.none());
    }

    <T> Submission<T> submit(Supplier<T> task, CancellationToken cancellation) {
        CancellationToken token = cancellation == null ? CancellationToken.none() : cancellation;
        CompletableFuture<T> future = new CompletableFuture<>();
        if (token.isCancelled()) {
            future.completeExceptionally(new CancellationException("tool execution cancelled"));
            return new Submission<>(future, false);
        }
        TaskHandle<T> handle = new TaskHandle<>(future);
        future.whenComplete((value, error) -> {
            if (future.isCancelled()) {
                handle.cancelTask();
                active.remove(handle);
            }
        });
        synchronized (lifecycleLock) {
            if (closed.get() || executor.isShutdown()) {
                rejectedCount.incrementAndGet();
                future.completeExceptionally(new RejectedException(SHUTDOWN_ERROR));
                return new Submission<>(future, false);
            }
            active.add(handle);
            try {
                Future<?> queued = executor.submit(() -> {
                    if (!handle.markStarted()) {
                        if (!future.isDone()) {
                            future.completeExceptionally(new CancellationException("tool execution cancelled"));
                        }
                        active.remove(handle);
                        return;
                    }
                    try {
                        if (token.isCancelled()) {
                            future.completeExceptionally(new CancellationException("tool execution cancelled"));
                            return;
                        }
                        future.complete(task.get());
                    } catch (Throwable error) {
                        future.completeExceptionally(error);
                    } finally {
                        handle.finish();
                        // Interrupt status was consumed by cancellation of this task; never leak it
                        // to the next task on the pooled worker thread.
                        Thread.interrupted();
                        active.remove(handle);
                    }
                });
                handle.setQueued(queued);
                if (future.isCancelled()) {
                    handle.cancelTask();
                    active.remove(handle);
                }
                return new Submission<>(future, true);
            } catch (RejectedExecutionException rejected) {
                active.remove(handle);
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
        java.util.List<TaskHandle<?>> toAbort = new java.util.ArrayList<>();
        synchronized (lifecycleLock) {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            RejectedException cancelled = new RejectedException(SHUTDOWN_ERROR);
            for (TaskHandle<?> handle : active) {
                toAbort.add(handle);
            }
            for (TaskHandle<?> handle : toAbort) {
                handle.abort(cancelled);
            }
            executor.shutdownNow();
        }
        active.clear();
    }
}
