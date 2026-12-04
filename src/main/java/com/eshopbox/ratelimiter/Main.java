package com.eshopbox.ratelimiter;

import java.util.concurrent.atomic.AtomicInteger;

public class
Main {
    public static void main(String[] args) throws InterruptedException {
        int limit = 5;
        RateLimiter limiter = new RateLimiter(limit);
        AtomicInteger allowed = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();

        Thread[] threads = new Thread[20];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(() -> {
                for (int j = 0; j < 10; j++) {
                    if (limiter.allowRequest()) {
                        allowed.incrementAndGet();
                    } else {
                        rejected.incrementAndGet();
                    }
                }
            });
            threads[i].start();
        }
        for (Thread t : threads) {
            t.join();
        }

        System.out.println("limit/sec = " + limit);
        System.out.println("allowed   = " + allowed.get());
        System.out.println("rejected  = " + rejected.get());
    }
}
