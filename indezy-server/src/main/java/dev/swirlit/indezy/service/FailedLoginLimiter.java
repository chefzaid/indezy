package dev.swirlit.indezy.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;

/**
 * Keeps one client address from trying sign-ins without end (see docs/security.md): beside the five failures that lock
 * an email for 15 minutes, an address that failed {@value #MAX_FAILURES} sign-ins in the last hour, whatever the emails
 * tried, is refused until the oldest leaves the hour; in memory, per replica, as {@link AccountRequestLimiter}.
 */
@Service
public class FailedLoginLimiter {

    static final int MAX_FAILURES = 30;
    static final Duration WINDOW = Duration.ofHours(1);
    /** Past this many addresses tracked, the idle ones are dropped. */
    private static final int KEPT = 10_000;

    private final Clock clock;
    private final RecentAttempts failures;

    /** {@code indezy.auth.failed-logins-per-hour}: {@value #MAX_FAILURES} by default; the tests, all from one address, raise it. */
    @Autowired
    public FailedLoginLimiter(@Value("${indezy.auth.failed-logins-per-hour:" + MAX_FAILURES + "}") int maxFailures) {
        this(Clock.systemUTC(), maxFailures);
    }

    FailedLoginLimiter(Clock clock, int maxFailures) {
        this.clock = clock;
        this.failures = new RecentAttempts(maxFailures, WINDOW, KEPT);
    }

    /** Whether the address failed too many sign-ins in the last hour to try another. */
    public boolean blocked(String address) {
        return failures.full(address, clock.instant());
    }

    /** Counts a failed sign-in from the address. */
    public void failed(String address) {
        failures.tryAcquire(address, clock.instant());
    }
}
