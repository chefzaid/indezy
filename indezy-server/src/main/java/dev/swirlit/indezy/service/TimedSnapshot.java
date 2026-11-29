package dev.swirlit.indezy.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * A value read again at most once a window, such as figures across members that every sharing workspace is read to make:
 * kept for the window, then read afresh by the next caller. A window of zero reads it every time.
 */
final class TimedSnapshot<T> {

    private record Taken<T>(Instant at, T value) {
    }

    private final AtomicReference<Taken<T>> taken = new AtomicReference<>();

    T get(Clock clock, Duration window, Supplier<T> read) {
        Instant now = clock.instant();
        Taken<T> current = taken.get();
        if (current != null && current.at().plus(window).isAfter(now)) {
            return current.value();
        }
        T value = read.get();
        taken.set(new Taken<>(now, value));
        return value;
    }
}
