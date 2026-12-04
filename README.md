# Rate Limiter

A thread-safe rate limiter in Java. It decides whether an outgoing call to a sales-channel API
is allowed, so we never make more than **N calls per second**, even when many threads call it
at the same time.

```java
RateLimiter limiter = new RateLimiter(10); // N = 10 calls per second

if (limiter.allowRequest()) {
    // under the limit: make the channel API call
} else {
    // over the limit: skip, retry later, or queue it
}
```

- `allowRequest()` returns `true` (and counts the call) if we are under the limit, `false` if
  allowing it would go over.
- It never blocks or sleeps. It answers immediately.
- No external libraries. Only JUnit 5 is used, and only for tests.

---

## Contents

1. [Project structure](#project-structure)
2. [Architecture](#architecture)
3. [What happens on each call](#what-happens-on-each-call)
4. [Worked example](#worked-example)
5. [Why it is safe with many threads](#why-it-is-safe-with-many-threads)
6. [Why not a counter that resets every second](#why-not-a-counter-that-resets-every-second)
7. [Tests](#tests)
8. [How to run](#how-to-run)
9. [Things I was unsure about](#things-i-was-unsure-about)

---

## Project structure

```
rate-limiter/
├── pom.xml
├── README.md
└── src
    ├── main/java/com/eshopbox/ratelimiter/
    │   ├── RateLimiter.java              the limiter (the actual solution)
    │   └── Main.java                     small demo: 20 threads, limit 5
    └── test/java/com/eshopbox/ratelimiter/
        ├── RateLimiterTest.java          single thread tests with a fake clock
        └── RateLimiterConcurrencyTest.java   many thread tests
```

The whole solution is one small class, `RateLimiter`.

## Architecture

There is **one shared `RateLimiter` object**. Every thread that wants to call the channel API
asks it first. Inside, it only stores the times of the last `N` allowed calls.

```
  Thread 1 ─┐
  Thread 2 ─┤                 ┌────────────────────────────────────┐
  Thread 3 ─┼─ allowRequest() ▶   RateLimiter  (synchronized)      │
  ...       │                 │                                    │
  Thread k ─┘                 │   ring buffer of N timestamps      │
                              │   ┌─────┬─────┬─────┬─────┐        │
                              │   │ t0  │ t1  │ ... │ tN-1│        │
                              │   └─────┴─────┴─────┴─────┘        │
                              │     ▲ head = oldest allowed call   │
                              └──────────────┬─────────────────────┘
                                             │ true / false
                                             ▼
                              true  → caller makes the API call
                              false → caller backs off
```

| Part | What it does |
|------|--------------|
| `long[] times` | Ring buffer with the timestamps of the last `N` allowed calls |
| `head` | Index of the oldest timestamp in the buffer |
| `size` | How many timestamps are stored (grows up to `N`, then stays at `N`) |
| `clock` | Time source, `System.nanoTime()` by default. Tests pass a fake one |
| `synchronized` | Makes the whole check-and-update one atomic step |

If you have several channels with different limits, create one `RateLimiter` per channel.

## What happens on each call

```mermaid
flowchart TD
    A["allowRequest() called"] --> B["take the lock"]
    B --> C["now = clock"]
    C --> D{"fewer than N calls<br/>stored so far?"}
    D -- yes --> E["store now in the buffer"]
    E --> T["return true"]
    D -- no --> F{"is the oldest stored call<br/>at least 1 second old?"}
    F -- yes --> G["overwrite the oldest with now<br/>and move head forward"]
    G --> T
    F -- no --> R["return false"]
```

In short: **the buffer always holds the last `N` allowed calls. A new call is only allowed if
the oldest of those `N` has already left the 1 second window.** If the oldest one is still
inside the last second, then there are already `N` calls in the last second, so we say no.

This is why no 1 second window can ever contain more than `N` allowed calls.

## Worked example

Limit `N = 3`. Times are in milliseconds.

| Time | Buffer before | Decision | Why | Buffer after |
|------|---------------|----------|-----|--------------|
| 0    | `[]`            | allowed  | buffer not full yet | `[0]` |
| 100  | `[0]`           | allowed  | buffer not full yet | `[0, 100]` |
| 200  | `[0, 100]`      | allowed  | buffer not full yet | `[0, 100, 200]` |
| 300  | `[0, 100, 200]` | **rejected** | oldest is 0, only 300 ms old | unchanged |
| 999  | `[0, 100, 200]` | **rejected** | oldest is 0, only 999 ms old | unchanged |
| 1000 | `[0, 100, 200]` | allowed  | oldest is 0, exactly 1000 ms old | `[100, 200, 1000]` |
| 1050 | `[100, 200, 1000]` | **rejected** | oldest is 100, only 950 ms old | unchanged |
| 1100 | `[100, 200, 1000]` | allowed  | oldest is 100, exactly 1000 ms old | `[200, 1000, 1100]` |

Look at any 1 second stretch in this table: there are never more than 3 allowed calls in it.

## Why it is safe with many threads

The danger is a **check-then-act race**. If two threads both check "is there room?" before
either one records its call, both see "yes", and we go over the limit. For example:

```java
// NOT safe: two threads can both pass the check
if (count.get() < N) {
    count.incrementAndGet();
    return true;
}
```

What I did about it:

- **One lock around everything.** `allowRequest()` is `synchronized`. Reading the time,
  checking the buffer and recording the call happen as one step. Only one thread can be inside
  at a time, so two threads can never take the same last slot.
- **The clock is read inside the lock.** If it was read before taking the lock, a thread could
  get paused after reading the time, and then write an older timestamp after a newer one. That
  would break the "oldest first" order the buffer depends on.
- **`System.nanoTime()` instead of `currentTimeMillis()`.** It never goes backwards when the
  system clock is changed. The age is calculated as `now - oldest`, which also stays correct
  if the number overflows.
- **All state is private** and only touched while holding the lock.

The critical section is tiny (a few array reads and writes), so the lock is not a problem at
the call rates of an external API.

## Why not a counter that resets every second

The simple approach is: keep a counter, reset it to 0 when a new second starts. It is easy but
it has a known gap:

```
limit = 5

   0.0s ............ 0.9s | 1.0s ............ 2.0s
                      ▲▲▲▲▲ ▲▲▲▲▲
                    5 calls  5 more calls
                  └───── 10 calls in 100 ms ─────┘
```

Each calendar second looks fine, but the channel sees 10 calls within 100 ms and can block us.
The ring buffer approach looks at the last 1 second from *now*, not at calendar seconds, so
this burst is rejected. There is a test for exactly this case.

## Tests

Run with JUnit 5.

**`RateLimiterTest`** (single thread, fake clock so time is fully controlled)

| Test | Checks |
|------|--------|
| `allowsNThenRejects` | first `N` calls pass, the next ones fail |
| `allowsAgainAfterOneSecond` | still blocked at 999 ms, allowed at exactly 1000 ms |
| `windowSlides` | old calls free up slots gradually |
| `noBurstAcrossSecondBoundary` | `N` calls at 0.9s, then 1.0s is still blocked |
| `worksWhenNanoTimeOverflows` | correct when the clock value wraps around |
| `rejectsInvalidLimit` | `0` and negative limits throw `IllegalArgumentException` |

**`RateLimiterConcurrencyTest`** (many threads)

| Test | Checks |
|------|--------|
| `exactlyNSucceedWithFrozenClock` | 64 threads x 500 attempts, time frozen, repeated 50 times. Exactly `N` must succeed every time |
| `neverMoreThanNPerSecondWithRealClock` | 32 threads for 2.5 s on the real clock. The time of every allowed call is recorded, then any `N+1` allowed calls must be at least 1 second apart from first to last |

I also checked that the tests are not just passing by luck: I removed `synchronized` and added
a `Thread.yield()` inside the method to force a bad interleaving. The concurrency test failed
with about 121 successes instead of 100. With the lock back, it passes.

## How to run

Needs JDK 17+ and Maven.

```
mvn test
```

To see the demo, run `Main` from your IDE. It starts 20 threads that try 10 calls each against
a limit of 5, and prints how many were allowed and rejected (5 allowed, 195 rejected).

## Things I was unsure about

- **What "per second" means.** It can be a calendar second or any 1 second window. I used the
  stricter one (any 1 second window). It is also safe for the other meaning, but it may reject
  a call that a calendar-second counter would have allowed.
- **Network timing.** We count when `allowRequest()` runs, the channel counts when the request
  arrives. Delays can bunch requests together, so in real use it is wise to set `N` a bit
  below the channel's real limit.
- **A `true` is not given back.** If a caller gets `true` but then does not make the call, that
  slot stays used. The spec only has `allowRequest()`, so I did not add a cancel method.
- **Only one JVM.** The state is in memory. If several service instances share one channel
  limit, we would need a shared store like Redis, or split `N` between the instances.
- **One lock.** It is simple and clearly correct, but I did not benchmark very high
  throughput. If it ever became a bottleneck, a token bucket with atomic operations could be
  the next step, with different burst behaviour.
- **Memory** is `O(N)`, one `long` per allowed call in the window. Fine for normal API limits.
