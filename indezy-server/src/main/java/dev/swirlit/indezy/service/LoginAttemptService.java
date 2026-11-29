package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.LoginFailure;
import dev.swirlit.indezy.repository.LoginFailureRepository;
import dev.swirlit.indezy.util.Tokens;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

/**
 * Brute-force protection for sign-in (see docs/security.md): counts the failed logins of each account (email) and
 * blocks further attempts once {@link #MAX_ATTEMPTS} failures occur within {@link #LOCKOUT}. A successful login clears
 * the account's failures, and the window resets once it expires. Counted in the database ({@link LoginFailure}), so
 * every replica of the API counts the same failures and a restart keeps them.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginAttemptService {

    static final int MAX_ATTEMPTS = 5;
    static final Duration LOCKOUT = Duration.ofMinutes(15);

    private final LoginFailureRepository failures;
    private final Clock clock;

    /** Clears any recorded failures for the account after a successful login. */
    public void loginSucceeded(String key) {
        failures.forget(hash(key));
    }

    /** Records a failed login, starting a fresh lockout window when none is active. */
    public void loginFailed(String key) {
        String hash = hash(key);
        Instant now = clock.instant();
        if (failures.failed(hash, now, now.plus(LOCKOUT)) > 0) {
            return;
        }
        LoginFailure first = new LoginFailure();
        first.setAccountKey(hash);
        first.setFailures(1);
        first.setWindowEndsAt(now.plus(LOCKOUT));
        try {
            failures.saveAndFlush(first);
        } catch (DataIntegrityViolationException raced) {
            // Another replica counted the address's first failure at the same moment: this one counts into its row.
            failures.failed(hash, now, now.plus(LOCKOUT));
        }
    }

    /** True when the account has reached the attempt limit and its lockout window is still active. */
    public boolean isBlocked(String key) {
        return failures.existsByAccountKeyAndFailuresGreaterThanEqualAndWindowEndsAtAfter(hash(key), MAX_ATTEMPTS, clock.instant());
    }

    /** Every night, the failures whose window ended. */
    @Scheduled(cron = "0 25 4 * * *", zone = "Europe/Paris")
    public void forgetEnded() {
        int dropped = failures.forgetEndedBefore(clock.instant());
        if (dropped > 0) {
            log.debug("Dropped {} ended login failure windows", dropped);
        }
    }

    private static String hash(String key) {
        return Tokens.sha256Hex(key == null ? "" : key.trim().toLowerCase(Locale.ROOT));
    }
}
