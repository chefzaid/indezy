package dev.swirlit.indezy.service;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class TimedSnapshotTest {

    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");

    @Test
    void keepsTheValueForTheWindowThenReadsItAgain() {
        TimedSnapshot<Integer> snapshot = new TimedSnapshot<>();
        AtomicInteger reads = new AtomicInteger();
        Duration window = Duration.ofMinutes(10);

        assertThat(snapshot.get(Clock.fixed(NOW, ZoneOffset.UTC), window, reads::incrementAndGet)).isEqualTo(1);
        assertThat(snapshot.get(Clock.fixed(NOW.plusSeconds(599), ZoneOffset.UTC), window, reads::incrementAndGet)).isEqualTo(1);
        assertThat(snapshot.get(Clock.fixed(NOW.plusSeconds(600), ZoneOffset.UTC), window, reads::incrementAndGet)).isEqualTo(2);
        assertThat(reads).hasValue(2);
    }

    @Test
    void readsEveryTimeWithAWindowOfZero() {
        TimedSnapshot<Integer> snapshot = new TimedSnapshot<>();
        AtomicInteger reads = new AtomicInteger();
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

        snapshot.get(clock, Duration.ZERO, reads::incrementAndGet);
        snapshot.get(clock, Duration.ZERO, reads::incrementAndGet);

        assertThat(reads).hasValue(2);
    }
}
