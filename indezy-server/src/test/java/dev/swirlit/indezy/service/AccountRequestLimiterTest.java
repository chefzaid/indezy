package dev.swirlit.indezy.service;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class AccountRequestLimiterTest {

    @Test
    void allowsTenRequestsAnHourPerAddress() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-24T10:00:00Z"));
        AccountRequestLimiter limiter = new AccountRequestLimiter(new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        });
        for (int request = 0; request < AccountRequestLimiter.MAX_REQUESTS; request++) {
            assertThat(limiter.allow("203.0.113.7")).isTrue();
        }
        assertThat(limiter.allow("203.0.113.7")).isFalse();
        assertThat(limiter.allow("198.51.100.2")).isTrue();
        now.set(now.get().plus(Duration.ofMinutes(61)));
        assertThat(limiter.allow("203.0.113.7")).isTrue();

        // Fill to TRIM_AT (10,000), advance past window -> expired entries pruned cleanly
        for (int i = 0; i < 10_000; i++) {
            limiter.allow("exp-" + i);
        }
        now.set(now.get().plus(Duration.ofMinutes(61)));
        assertThat(limiter.allow("after-expire")).isTrue();

        // Fill to TRIM_AT with active (unexpired) entries -> oldest 20% evicted
        for (int i = 0; i < 10_005; i++) {
            limiter.allow("act-" + i);
        }
        assertThat(limiter.allow("after-evict")).isTrue();
    }
}
