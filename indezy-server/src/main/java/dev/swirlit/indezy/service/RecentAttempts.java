package dev.swirlit.indezy.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Counts attempts per key (a client address) over a sliding window, in memory. Keys idle for a whole window are
 * forgotten once more than {@code kept} are held, so many addresses cannot make it grow without end.
 */
public final class RecentAttempts {

    private final int allowed;
    private final Duration window;
    private final int kept;
    private final Map<String, Deque<Instant>> byKey = new ConcurrentHashMap<>();

    public RecentAttempts(int allowed, Duration window, int kept) {
        this.allowed = allowed;
        this.window = window;
        this.kept = kept;
    }

    /** Records an attempt at {@code now}, unless {@code allowed} were already made within the window: then false. */
    public boolean tryAcquire(String key, Instant now) {
        Instant since = now.minus(window);
        if (byKey.size() > kept) {
            byKey.values().removeIf(times -> {
                synchronized (times) {
                    return times.isEmpty() || times.peekLast().isBefore(since);
                }
            });
            if (byKey.size() > kept * 2) {
                byKey.clear();
            }
        }
        boolean[] acquired = {false};
        byKey.compute(key == null ? "" : key, (unused, existing) -> {
            Deque<Instant> times = existing == null ? new ArrayDeque<>() : existing;
            synchronized (times) {
                while (!times.isEmpty() && times.peekFirst().isBefore(since)) {
                    times.pollFirst();
                }
                if (times.size() < allowed) {
                    times.addLast(now);
                    acquired[0] = true;
                }
            }
            return times;
        });
        return acquired[0];
    }

    /** Whether {@code allowed} attempts were already made within the window before {@code now}, without counting one. */
    boolean full(String key, Instant now) {
        Deque<Instant> times = byKey.get(key == null ? "" : key);
        if (times == null) {
            return false;
        }
        Instant since = now.minus(window);
        synchronized (times) {
            return times.stream().filter(time -> !time.isBefore(since)).count() >= allowed;
        }
    }

    int size() {
        return byKey.size();
    }
}
