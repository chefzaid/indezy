package dev.swirlit.indezy.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class RecentAttemptsTest {

    private final Instant now = Instant.parse("2026-10-27T10:00:00Z");

    @Test
    void allowsSoManyAttemptsPerKeyInTheWindow() {
        RecentAttempts attempts = new RecentAttempts(2, Duration.ofHours(1), 100);
        assertThat(attempts.tryAcquire("1.2.3.4", now)).isTrue();
        assertThat(attempts.tryAcquire("1.2.3.4", now.plusSeconds(60))).isTrue();
        assertThat(attempts.tryAcquire("1.2.3.4", now.plusSeconds(120))).isFalse();
        assertThat(attempts.tryAcquire("5.6.7.8", now.plusSeconds(120))).isTrue();
        assertThat(attempts.tryAcquire(null, now)).isTrue();
        // An hour after the first attempt, it no longer counts.
        assertThat(attempts.tryAcquire("1.2.3.4", now.plus(Duration.ofMinutes(61)))).isTrue();
        assertThat(attempts.tryAcquire("1.2.3.4", now.plus(Duration.ofMinutes(61)))).isFalse();
    }

    @Test
    void forgetsIdleKeysPastTheLimit() {
        RecentAttempts attempts = new RecentAttempts(5, Duration.ofHours(1), 3);
        for (int i = 0; i < 4; i++) {
            attempts.tryAcquire("old-" + i, now);
        }
        attempts.tryAcquire("recent", now.plus(Duration.ofMinutes(30)));
        assertThat(attempts.size()).isEqualTo(5);
        attempts.tryAcquire("new", now.plus(Duration.ofMinutes(90)));
        // The four idle for an hour are gone; the recent one and the new one stay.
        assertThat(attempts.size()).isEqualTo(2);
    }

    @Test
    void saysWhenAKeyIsFullWithoutCountingAnAttempt() {
        RecentAttempts attempts = new RecentAttempts(2, java.time.Duration.ofHours(1), 10);
        java.time.Instant at = java.time.Instant.parse("2026-11-29T10:00:00Z");
        assertThat(attempts.full("a", at)).isFalse();
        attempts.tryAcquire("a", at);
        assertThat(attempts.full("a", at)).isFalse();
        attempts.tryAcquire("a", at.plusSeconds(60));
        assertThat(attempts.full("a", at.plusSeconds(120))).isTrue();
        assertThat(attempts.full("a", at.plusSeconds(120))).isTrue();
        // Once the first leaves the hour, one more may go.
        assertThat(attempts.full("a", at.plus(java.time.Duration.ofHours(1)).plusSeconds(1))).isFalse();
        assertThat(attempts.full("b", at)).isFalse();
        assertThat(attempts.full(null, at)).isFalse();
    }

    @Test
    void evictsActiveKeysPastDoubleCapAndPrunesEmptiedBuckets() {
        RecentAttempts attempts = new RecentAttempts(5, Duration.ofHours(1), 2);
        // Empty bucket via full() after expiry, then trigger cleanup (> kept * 2 = 4)
        attempts.tryAcquire("emptied", now);
        assertThat(attempts.full("emptied", now.plus(Duration.ofHours(2)))).isFalse();
        for (int i = 0; i < 6; i++) {
            attempts.tryAcquire("active-" + i, now.plus(Duration.ofHours(2)));
        }
        assertThat(attempts.size()).isLessThanOrEqualTo(3);
    }
}
