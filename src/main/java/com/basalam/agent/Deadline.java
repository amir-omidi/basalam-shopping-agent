package com.basalam.agent;

import java.util.function.LongSupplier;

/**
 * Tracks active search time. Time spent waiting for the user is excluded via pause()/resume().
 */
public class Deadline {
    private final long softMs;
    private final long hardMs;
    private final LongSupplier nanoTime;
    private long accumulatedNanos;
    private long resumedAtNanos;
    private boolean running;

    public Deadline(long softMs, long hardMs, LongSupplier nanoTime) {
        this.softMs = softMs;
        this.hardMs = hardMs;
        this.nanoTime = nanoTime;
    }

    public synchronized void resume() {
        if (!running) {
            resumedAtNanos = nanoTime.getAsLong();
            running = true;
        }
    }

    public synchronized void pause() {
        if (running) {
            long now = nanoTime.getAsLong();
            accumulatedNanos += Math.max(0, now - resumedAtNanos);
            running = false;
        }
    }

    public synchronized long elapsedMs() {
        return elapsedNanos() / 1_000_000L;
    }

    public synchronized long remainingSoftMs() {
        return Math.max(0, softMs - elapsedMs());
    }

    public synchronized long remainingHardMs() {
        return Math.max(0, hardMs - elapsedMs());
    }

    public synchronized long remainingMs(long limitMs) {
        return Math.max(0, limitMs - elapsedMs());
    }

    public synchronized boolean softExpired() {
        return elapsedMs() >= softMs;
    }

    public synchronized boolean hardExpired() {
        return elapsedMs() >= hardMs;
    }

    public synchronized boolean running() {
        return running;
    }

    private long elapsedNanos() {
        long total = accumulatedNanos;
        if (running) {
            total += Math.max(0, nanoTime.getAsLong() - resumedAtNanos);
        }
        return total;
    }
}
