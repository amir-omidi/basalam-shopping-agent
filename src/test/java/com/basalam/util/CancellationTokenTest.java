package com.basalam.util;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Milestone 4.1 regression coverage for F4: CancellationToken.none() must be an
 * immutable no-op token and must not be poisonable by cancel().
 */
class CancellationTokenTest {
    @Test
    void noneTokenIsImmutableAndCancelIsANoop() {
        CancellationToken none = CancellationToken.none();
        assertSame(none, CancellationToken.none());
        assertFalse(none.isExplicitlyCancelled());
        assertFalse(none.isCancelled());
        assertEquals(Long.MAX_VALUE, none.remainingMs());

        none.cancel();

        assertFalse(none.isExplicitlyCancelled());
        assertFalse(none.isCancelled());
        assertEquals(Long.MAX_VALUE, none.remainingMs());
        CancellationToken later = CancellationToken.none();
        assertSame(none, later);
        assertFalse(later.isExplicitlyCancelled());
        assertFalse(later.isCancelled());
    }

    @Test
    void realTokensRemainCancellableAndDeadlineBehaviorIsUnchanged() {
        AtomicLong remaining = new AtomicLong(5_000L);
        CancellationToken token = new CancellationToken(remaining::get);
        assertFalse(token.isCancelled());
        assertFalse(token.isExplicitlyCancelled());
        assertEquals(5_000L, token.remainingMs());

        token.cancel();
        assertTrue(token.isExplicitlyCancelled());
        assertTrue(token.isCancelled());
        assertEquals(5_000L, token.remainingMs());
        assertFalse(CancellationToken.none().isCancelled());

        CancellationToken independent = new CancellationToken(() -> 5_000L);
        assertFalse(independent.isCancelled());
        assertFalse(independent.isExplicitlyCancelled());

        CancellationToken expired = new CancellationToken(() -> 0L);
        assertFalse(expired.isExplicitlyCancelled());
        assertTrue(expired.isCancelled());
        assertEquals(0L, expired.remainingMs());

        CancellationToken negative = new CancellationToken(() -> -10L);
        assertEquals(0L, negative.remainingMs());
        assertTrue(negative.isCancelled());

        CancellationToken manual = new CancellationToken(null);
        assertFalse(manual.isCancelled());
        manual.cancel();
        assertTrue(manual.isCancelled());
        assertTrue(manual.isExplicitlyCancelled());
    }
}
