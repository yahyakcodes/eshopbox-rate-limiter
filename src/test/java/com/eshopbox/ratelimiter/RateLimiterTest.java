package com.eshopbox.ratelimiter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class RateLimiterTest {

    private static final long MS = 1_000_000L;

    @Test
    void allowsNThenRejects() {
        RateLimiter limiter = new RateLimiter(3, () -> 0L);

        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        assertFalse(limiter.allowRequest());
        assertFalse(limiter.allowRequest());
    }

    @Test
    void allowsAgainAfterOneSecond() {
        AtomicLong time = new AtomicLong();
        RateLimiter limiter = new RateLimiter(2, time::get);

        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        assertFalse(limiter.allowRequest());

        time.set(999 * MS);
        assertFalse(limiter.allowRequest());

        time.set(1000 * MS);
        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        assertFalse(limiter.allowRequest());
    }

    @Test
    void windowSlides() {
        AtomicLong time = new AtomicLong();
        RateLimiter limiter = new RateLimiter(4, time::get);

        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        time.set(500 * MS);
        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        assertFalse(limiter.allowRequest());

        time.set(1000 * MS); // the two calls from t=0 expire
        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        assertFalse(limiter.allowRequest());

        time.set(1500 * MS); // the two calls from t=500 expire
        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        assertFalse(limiter.allowRequest());
    }

    @Test
    void noBurstAcrossSecondBoundary() {
        AtomicLong time = new AtomicLong(900 * MS);
        RateLimiter limiter = new RateLimiter(5, time::get);

        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.allowRequest());
        }

        time.set(1000 * MS); // new calendar second, only 100ms later
        assertFalse(limiter.allowRequest());

        time.set(1900 * MS);
        assertTrue(limiter.allowRequest());
    }

    @Test
    void worksWhenNanoTimeOverflows() {
        AtomicLong time = new AtomicLong(Long.MAX_VALUE - 100 * MS);
        RateLimiter limiter = new RateLimiter(2, time::get);

        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());

        time.addAndGet(500 * MS);
        assertFalse(limiter.allowRequest());

        time.addAndGet(600 * MS);
        assertTrue(limiter.allowRequest());
    }

    @Test
    void rejectsInvalidLimit() {
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(0));
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(-1));
    }
}
