package com.goodspot.api.weather;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Tests the slot arithmetic through reserve(now), with times passed in, so
 * nothing sleeps and nothing depends on how fast the machine is.
 */
class RateLimiterTest {

    static final long MS = 1_000_000L;

    @Test
    void firstRequestGoesImmediately() {
        RateLimiter limiter = new RateLimiter(Duration.ofMillis(500), Duration.ofSeconds(2));

        assertThat(limiter.reserve(1_000 * MS)).isZero();
    }

    @Test
    void backToBackRequestsAreSpacedByTheInterval() {
        RateLimiter limiter = new RateLimiter(Duration.ofMillis(500), Duration.ofSeconds(2));

        assertThat(limiter.reserve(0)).isZero();
        assertThat(limiter.reserve(0)).isEqualTo(500 * MS);
        assertThat(limiter.reserve(0)).isEqualTo(1_000 * MS);
    }

    @Test
    void aRequestAfterAQuietPeriodDoesNotWait() {
        RateLimiter limiter = new RateLimiter(Duration.ofMillis(500), Duration.ofSeconds(2));

        limiter.reserve(0);
        assertThat(limiter.reserve(10_000 * MS)).isZero();
    }

    @Test
    void refusesWhenTheWaitWouldExceedMaxWaitAndReservesNothing() {
        RateLimiter limiter = new RateLimiter(Duration.ofSeconds(1), Duration.ofSeconds(2));

        assertThat(limiter.reserve(0)).isZero();               // slot at 0s
        assertThat(limiter.reserve(0)).isEqualTo(1_000 * MS);  // slot at 1s
        assertThat(limiter.reserve(0)).isEqualTo(2_000 * MS);  // slot at 2s, exactly maxWait
        assertThat(limiter.reserve(0)).isEqualTo(-1);          // would be 3s: refused
        // The refusal didn't push the queue back: at 1s the next slot is still 3s.
        assertThat(limiter.reserve(1_000 * MS)).isEqualTo(2_000 * MS);
    }

    @Test
    void survivesNanoTimeWrapAround() {
        RateLimiter limiter = new RateLimiter(Duration.ofMillis(500), Duration.ofSeconds(2));
        long nearMax = Long.MAX_VALUE - 100 * MS;

        assertThat(limiter.reserve(nearMax)).isZero();
        // nanoTime has wrapped to a large negative number, 200 ms later.
        long wrapped = nearMax + 200 * MS;
        assertThat(limiter.reserve(wrapped)).isEqualTo(300 * MS);
    }

    @Test
    void acquireWithZeroIntervalNeverBlocks() {
        RateLimiter limiter = new RateLimiter(Duration.ZERO, Duration.ZERO);

        assertThat(limiter.acquire()).isTrue();
        assertThat(limiter.acquire()).isTrue();
    }
}
