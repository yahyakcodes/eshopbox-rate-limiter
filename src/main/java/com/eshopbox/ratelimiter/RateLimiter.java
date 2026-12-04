package com.eshopbox.ratelimiter;

import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

public class RateLimiter {

    private static final long WINDOW_NANOS = TimeUnit.SECONDS.toNanos(1);

    private final long[] times; // timestamps of the last N allowed calls (ring buffer)
    private final LongSupplier clock;
    private int head;           // index of the oldest timestamp
    private int size;

    public RateLimiter(int limit) {
        this(limit, System::nanoTime);
    }

    // clock is injectable so tests can control time
    RateLimiter(int limit, LongSupplier clock) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        this.times = new long[limit];
        this.clock = clock;
    }

    public synchronized boolean allowRequest() {
        long now = clock.getAsLong(); // read inside the lock so timestamps stay ordered

        if (size < times.length) {
            times[(head + size) % times.length] = now;
            size++;
            return true;
        }

        // N calls already recorded: allowed only if the oldest is over 1s old
        if (now - times[head] < WINDOW_NANOS) {
            return false;
        }
        times[head] = now;
        head = (head + 1) % times.length;
        return true;
    }
}
