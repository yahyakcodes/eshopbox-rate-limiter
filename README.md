# Rate Limiter

Thread-safe rate limiter in Java (Maven project, JUnit 5 for tests).

```java
RateLimiter limiter = new RateLimiter(10); // 10 calls per second

if (limiter.allowRequest()) {
    // make the channel API call
}
```

`allowRequest()` returns `true` and counts the call if we are under the limit,
otherwise it returns `false` right away (it never blocks).

## Run

Needs JDK 17+ and Maven.

```
mvn test
```

To see a small demo, run `Main` from the IDE. It starts 20 threads against a limit of 5.

## How I made it thread safe

- It keeps the timestamps of the last `N` allowed calls in a small ring buffer. A new call is
  allowed if fewer than `N` calls have been made so far, or if the oldest of those `N` is at
  least 1 second old. So any 1 second window can have at most `N` allowed calls.
- `allowRequest()` is `synchronized`. Reading the time, checking and recording the call all
  happen in one step, so two threads can't both see "one slot left" and both take it.
- The clock is read inside the lock, so timestamps are always stored in order.
- I used `System.nanoTime()` because it doesn't go backwards if the system clock changes, and
  the age is computed as `now - oldest`, which stays correct even if the value overflows.

I didn't use a "reset the counter every second" approach, because it can allow `N` calls at
0.9s and `N` more at 1.0s, which is `2N` in 100 ms.

## Tests

- `RateLimiterTest`: single thread tests with a fake clock (limit, expiry after 1s, sliding
  window, second boundary burst, `nanoTime` overflow, invalid limit).
- `RateLimiterConcurrencyTest`:
  - 64 threads with a frozen clock, repeated 50 times: exactly `N` calls must succeed.
  - 32 threads for 2.5s on the real clock: I record the time of every allowed call and check
    that any `N+1` of them are at least 1 second apart in total.

I also removed `synchronized` and added a `Thread.yield()` to force a bad interleaving. The
concurrency test failed (about 121 successes instead of 100), so it does catch the race.

## Things I was unsure about

- "Per second" can mean a calendar second or any 1 second window. I used the stricter one,
  which is also safe for the other. The downside is that it can reject a call that a
  calendar-second counter would allow.
- The channel counts when the request arrives, we count when `allowRequest()` runs. Network
  delay could bunch requests up, so in real use `N` should be a bit under the channel's limit.
- If `allowRequest()` returns `true` but the caller doesn't make the call, the slot is not
  given back.
- It only works inside one JVM. With several instances sharing one limit we would need
  something like Redis, or split `N` between instances.
- One lock for everything is simple and fine for API call rates, but I didn't benchmark very
  high throughput. Memory is `O(N)`.
