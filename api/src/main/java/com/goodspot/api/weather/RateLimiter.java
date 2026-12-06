package com.goodspot.api.weather;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * Spaces outgoing requests at least {@code interval} apart, across all threads.
 *
 * If a caller would have to wait longer than {@code maxWait} for its turn, it is
 * refused immediately instead of queueing. That is the important half: when NWS
 * is slow and requests pile up, we would rather answer from the cache (or with
 * lower confidence) than make a user's request hang.
 *
 * Deliberately tiny and dependency-free. Resilience4j or Bucket4j would do this
 * and much more (bursts, metrics), but each is a new dependency to justify, and
 * for one upstream at a few requests per hour this is enough and fully
 * explainable. See ADR-005.
 */
public final class RateLimiter {

    private final long intervalNanos;
    private final long maxWaitNanos;
    private final LongSupplier nanoClock;

    // Guarded by "this". The earliest moment the next request may go out.
    private long nextFreeNanos;
    private boolean anyIssued;

    public RateLimiter(Duration interval, Duration maxWait) {
        this(interval, maxWait, System::nanoTime);
    }

    RateLimiter(Duration interval, Duration maxWait, LongSupplier nanoClock) {
        if (interval.isNegative() || maxWait.isNegative()) {
            throw new IllegalArgumentException("interval and maxWait must not be negative");
        }
        this.intervalNanos = interval.toNanos();
        this.maxWaitNanos = maxWait.toNanos();
        this.nanoClock = nanoClock;
    }

    /**
     * Blocks until this caller may send a request.
     *
     * @return true if the caller may proceed; false if the wait would exceed
     *         maxWait (or the thread was interrupted), in which case nothing
     *         was reserved and the caller must not send the request
     */
    public boolean acquire() {
        long waitNanos = reserve(nanoClock.getAsLong());
        if (waitNanos < 0) {
            return false;
        }
        if (waitNanos > 0) {
            try {
                Thread.sleep(Duration.ofNanos(waitNanos));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    /**
     * The pure part, separated from sleeping so it can be unit-tested with a
     * fake clock. Claims the next free slot and returns how long to wait for
     * it, or -1 if that wait exceeds maxWait (claiming nothing).
     *
     * nanoTime values are compared by subtraction, not with "<", because
     * System.nanoTime is allowed to overflow and wrap around.
     */
    synchronized long reserve(long nowNanos) {
        long slot = (!anyIssued || nextFreeNanos - nowNanos <= 0) ? nowNanos : nextFreeNanos;
        long wait = slot - nowNanos;
        if (wait > maxWaitNanos) {
            return -1;
        }
        nextFreeNanos = slot + intervalNanos;
        anyIssued = true;
        return wait;
    }
}
