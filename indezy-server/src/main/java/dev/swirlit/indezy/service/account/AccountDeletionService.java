package dev.swirlit.indezy.service.account;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.AccountDeletionEmailComposer;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.SignInMethod;
import dev.swirlit.indezy.repository.AccountSessionRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.AccountEventService;
import dev.swirlit.indezy.service.AccountSessionService;
import dev.swirlit.indezy.service.TotpService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/**
 * Account deletion (see docs/security.md#data-privacy): asked for by the account, typing its email to confirm, it puts
 * the account on hold at once (no sign-in, every session ended, hidden from the network and the public profile) and
 * emails the day it goes; signing in within 30 days offers to restore it; after 30 days, everything it holds is deleted
 * for good, every night.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AccountDeletionService {

    public static final Duration HOLD = Duration.ofDays(30);

    private final UserRepository users;
    private final AccountSessionService sessions;
    private final AccountEventService events;
    private final AccountPurge purge;
    private final ResendMailer mailer;
    private final AccountDeletionEmailComposer composer;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private dev.swirlit.indezy.service.ApiTokenService apiTokens;
    private dev.swirlit.indezy.service.Transactions tx = dev.swirlit.indezy.service.Transactions.inline();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTx(dev.swirlit.indezy.service.Transactions tx) {
        this.tx = tx == null ? dev.swirlit.indezy.service.Transactions.inline() : tx;
    }
    private PasswordEncoder passwords;
    private TotpService totp;
    private AccountSessionRepository sessionRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setApiTokens(dev.swirlit.indezy.service.ApiTokenService tokenService) {
        this.apiTokens = tokenService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSecurityDependencies(PasswordEncoder encoder, TotpService totpService, AccountSessionRepository sessionRepo) {
        this.passwords = encoder;
        this.totp = totpService;
        this.sessionRepository = sessionRepo;
    }

    /** When an account on hold is deleted for good (Paris calendar date matching user-facing notices). */
    public static LocalDate purgeOn(User user) {
        return user.getDeletedAt().plus(HOLD).atZone(java.time.ZoneOffset.UTC)
            .withZoneSameInstant(dev.swirlit.indezy.scraping.FrenchDates.PARIS).toLocalDate();
    }

    /** Whether the account is on hold and may still be restored: asked for less than 30 days ago, not disabled. */
    public boolean restorable(User user) {
        return user.getDeletedAt() != null && user.getDisabledAt() == null &&
            user.getDeletedAt().plus(HOLD).isAfter(LocalDateTime.now(clock.withZone(java.time.ZoneOffset.UTC)));
    }

    /**
     * Puts the account on hold, once its email is typed to confirm; answers the day it will be deleted. The email saying so
     * goes once the hold is saved, outside the transaction.
     */
    public LocalDate request(Long userId, String confirmation) {
        return request(userId, null, confirmation, null, null);
    }

    /**
     * Puts the account on hold after verifying email confirmation, current password (for non-SSO sessions), and 2FA code
     * when 2FA is enabled.
     */
    public LocalDate request(Long userId, Long sessionId, String confirmation, String currentPassword, String totpCode) {
        // Read user & run BCrypt password verification outside any write transaction so no DB connection is held during hashing.
        User snapshot = users.findById(userId).filter(User::isActive).orElseThrow(() -> new ResourceNotFoundException("User not found"));
        if (confirmation == null || !confirmation.strip().equalsIgnoreCase(snapshot.getEmail())) {
            throw new IllegalArgumentException("Type the account's email address to confirm");
        }
        boolean ssoSession = sessionId != null && sessionRepository != null && sessionRepository.findById(sessionId)
            .map(session -> session.getMethod() == SignInMethod.KEYCLOAK).orElse(false);
        if (!ssoSession && passwords != null && snapshot.getPasswordHash() != null && !snapshot.getPasswordHash().isBlank()) {
            if (currentPassword == null || currentPassword.isBlank() || !passwords.matches(currentPassword, snapshot.getPasswordHash())) {
                throw new IllegalArgumentException("Current password is invalid");
            }
        }
        record Held(User user, LocalDate purgeOn) {
        }
        Held held = transactions.execute(status -> {
            User user = users.findById(userId).filter(User::isActive).orElseThrow(() -> new ResourceNotFoundException("User not found"));
            if (totp != null && Boolean.TRUE.equals(user.getTwoFactorEnabled()) && user.getTwoFactorSecret() != null) {
                String trimmedCode = totpCode == null ? null : totpCode.trim();
                var matched = totp.matchingStep(user.getTwoFactorSecret(), trimmedCode, user.getLastTotpStep());
                if (matched.isPresent()) {
                    user.setLastTotpStep(matched.getAsLong());
                } else {
                    var remaining = totp.consumeRecoveryCode(user.getTwoFactorRecoveryCodes(), trimmedCode);
                    if (remaining.isEmpty()) {
                        throw new IllegalArgumentException("Authenticator code is invalid");
                    }
                    user.setTwoFactorRecoveryCodes(remaining.get());
                }
            }
            user.setDeletedAt(LocalDateTime.now(clock.withZone(java.time.ZoneOffset.UTC)));
            users.save(user);
            int ended = sessions.endAll(userId);
            dev.swirlit.indezy.service.ApiTokenService tokenService = this.apiTokens;
            if (tokenService != null) {
                tokenService.revokeAll(userId);
            }
            LocalDate purgeOn = purgeOn(user);
            log.info("Account {} asked for its deletion: on hold until {}, {} sessions ended", userId, purgeOn, ended);
            return new Held(user, purgeOn);
        });
        events.record(userId, AccountEventType.ACCOUNT_DELETION_REQUESTED, held.purgeOn().toString());
        notify(held.user(), held.purgeOn());
        return held.purgeOn();
    }

    /** Takes the account off hold, as it was. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public void restore(User user) {
        tx.write(() -> {
            user.setDeletedAt(null);
            users.save(user);
            return null;
        });
        events.record(user.getId(), AccountEventType.ACCOUNT_RESTORED, null);
        log.info("Account {} restored from its hold", user.getId());
    }

    /** Deletes for good, every night, the accounts on hold for 30 days, each in its own transaction; answers how many. */
    @Scheduled(cron = "0 20 4 * * *", zone = "Europe/Paris")
    public int purgeDue() {
        List<Long> due = users.heldBefore(LocalDateTime.now(clock.withZone(java.time.ZoneOffset.UTC)).minus(HOLD));
        int purged = 0;
        for (Long userId : due) {
            try {
                Integer rows = transactions.execute(status -> users.findById(userId)
                    .filter(user -> user.getDeletedAt() != null && user.getDisabledAt() == null && !restorable(user))
                    .map(user -> purge.purge(userId)).orElse(0));
                purged += rows != null && rows > 0 ? 1 : 0;
            } catch (RuntimeException e) {
                log.error("Account {} could not be purged: {}", userId, e.getClass().getSimpleName(), e);
            }
        }
        if (!due.isEmpty()) {
            log.info("Purged {} of {} accounts due", purged, due.size());
        }
        return purged;
    }

    private void notify(User user, LocalDate purgeOn) {
        if (!mailer.configured()) {
            return;
        }
        DocumentLanguage language = "en".equalsIgnoreCase(user.getLanguagePreference()) ? DocumentLanguage.EN : DocumentLanguage.FR;
        try {
            mailer.send(composer.compose(user.getFirstName(), user.getEmail(), language, purgeOn,
                "account-deletion-" + user.getId() + "-" + purgeOn.toString().toLowerCase(Locale.ROOT)));
        } catch (MailException e) {
            log.warn("The deletion email of account {} could not be sent: {}", user.getId(), e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
