package com.eshopbox.ratelimiter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class RateLimiterConcurrencyTest {

    private static final long MS = 1_000_000L;

    // clock is frozen, so exactly N calls can succeed no matter how many threads try
    @RepeatedTest(50)
    @Timeout(30)
    void exactlyNSucceedWithFrozenClock() throws Exception {
        int limit = 100;
        int threads = 64;
        RateLimiter limiter = new RateLimiter(limit, () -> 42L);
        AtomicInteger allowed = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int j = 0; j < 500; j++) {
                        if (limiter.allowRequest()) {
                            allowed.incrementAndGet();
                        }
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(limit, allowed.get());
    }

    // any N+1 allowed calls must be at least 1 second apart from first to last
    @Test
    @Timeout(30)
    void neverMoreThanNPerSecondWithRealClock() throws Exception {
        int limit = 50;
        int threads = 32;
        ThreadLocal<Long> lastTime = new ThreadLocal<>();
        RateLimiter limiter = new RateLimiter(limit, () -> {
            long now = System.nanoTime();
            lastTime.set(now);
            return now;
        });

        long base = System.nanoTime();
        long end = base + 2500 * MS;
        CountDownLatch start = new CountDownLatch(1);
        List<Long> times = new ArrayList<>();

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<List<Long>>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    List<Long> mine = new ArrayList<>();
                    start.await();
                    while (System.nanoTime() < end) {
                        if (limiter.allowRequest()) {
                            mine.add(lastTime.get() - base);
                        }
                    }
                    return mine;
                }));
            }
            start.countDown();
            for (Future<List<Long>> f : futures) {
                times.addAll(f.get());
            }
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }

        Collections.sort(times);
        assertTrue(times.size() >= limit);
        for (int i = 0; i + limit < times.size(); i++) {
            long span = times.get(i + limit) - times.get(i);
            assertTrue(span >= 1000 * MS,
                    (limit + 1) + " calls allowed within " + span / MS + "ms");
        }
    }
}
