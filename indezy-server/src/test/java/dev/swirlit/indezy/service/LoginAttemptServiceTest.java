package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.LoginFailure;
import dev.swirlit.indezy.repository.LoginFailureRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/** The failed sign-ins counted in the database, as every replica of the API reads them. */
@DataJpaTest
@ActiveProfiles("test")
class LoginAttemptServiceTest {

    @Autowired
    private LoginFailureRepository failures;


    /** A clock the test can advance to exercise the lockout window. */
    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public Instant instant() {
            return instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    private MutableClock clock;
    private LoginAttemptService service;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        service = new LoginAttemptService(failures, clock);
    }

    @Test
    void isBlocked_ShouldBeFalseForUnknownAccount() {
        assertThat(service.isBlocked("user@example.com")).isFalse();
    }

    @Test
    void isBlocked_ShouldBeFalseBelowTheAttemptLimit() {
        for (int i = 0; i < LoginAttemptService.MAX_ATTEMPTS - 1; i++) {
            service.loginFailed("user@example.com");
        }
        assertThat(service.isBlocked("user@example.com")).isFalse();
    }

    @Test
    void isBlocked_ShouldBeTrueOnceTheAttemptLimitIsReached() {
        for (int i = 0; i < LoginAttemptService.MAX_ATTEMPTS; i++) {
            service.loginFailed("user@example.com");
        }
        assertThat(service.isBlocked("user@example.com")).isTrue();
        // Keying is case-insensitive, so the same account is blocked regardless of casing.
        assertThat(service.isBlocked("USER@example.com")).isTrue();
    }

    @Test
    void loginSucceeded_ShouldClearFailures() {
        for (int i = 0; i < LoginAttemptService.MAX_ATTEMPTS; i++) {
            service.loginFailed("user@example.com");
        }

        service.loginSucceeded("user@example.com");

        assertThat(service.isBlocked("user@example.com")).isFalse();
    }

    @Test
    void isBlocked_ShouldResetAfterTheLockoutWindowExpires() {
        for (int i = 0; i < LoginAttemptService.MAX_ATTEMPTS; i++) {
            service.loginFailed("user@example.com");
        }
        assertThat(service.isBlocked("user@example.com")).isTrue();

        clock.advance(LoginAttemptService.LOCKOUT.plusMinutes(1));

        assertThat(service.isBlocked("user@example.com")).isFalse();
    }

    @Test
    void anotherReplicaCountsTheSameFailures() {
        LoginAttemptService other = new LoginAttemptService(failures, clock);
        for (int i = 0; i < LoginAttemptService.MAX_ATTEMPTS - 1; i++) {
            service.loginFailed("user@example.com");
        }
        other.loginFailed(" User@Example.com ");

        assertThat(other.isBlocked("user@example.com")).isTrue();
        assertThat(service.isBlocked("user@example.com")).isTrue();
        // One row for the address, holding no email.
        assertThat(failures.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getFailures()).isEqualTo(LoginAttemptService.MAX_ATTEMPTS);
            assertThat(row.getAccountKey()).hasSize(64).doesNotContain("example");
        });
    }

    @Test
    void aFailureAfterTheWindowStartsANewOne() {
        for (int i = 0; i < LoginAttemptService.MAX_ATTEMPTS; i++) {
            service.loginFailed("user@example.com");
        }
        clock.advance(LoginAttemptService.LOCKOUT.plusMinutes(1));

        service.loginFailed("user@example.com");

        assertThat(service.isBlocked("user@example.com")).isFalse();
        assertThat(failures.findAll()).singleElement().extracting(LoginFailure::getFailures).isEqualTo(1);
    }

    @Test
    void forgetsTheWindowsThatEnded() {
        service.loginFailed("ended@example.com");
        clock.advance(LoginAttemptService.LOCKOUT.plusMinutes(1));
        service.loginFailed("running@example.com");

        service.forgetEnded();

        assertThat(failures.findAll()).singleElement().extracting(LoginFailure::getWindowEndsAt)
            .isEqualTo(clock.instant().plus(LoginAttemptService.LOCKOUT));
    }
}
