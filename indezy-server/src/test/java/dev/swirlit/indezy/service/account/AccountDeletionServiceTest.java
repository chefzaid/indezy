package dev.swirlit.indezy.service.account;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.AccountDeletionEmailComposer;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.AccountSession;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.SignInMethod;
import dev.swirlit.indezy.repository.AccountSessionRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.AccountEventService;
import dev.swirlit.indezy.service.AccountSessionService;
import dev.swirlit.indezy.service.ApiTokenService;
import dev.swirlit.indezy.service.TotpService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountDeletionServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final AccountSessionService sessions = mock(AccountSessionService.class);
    private final AccountEventService events = mock(AccountEventService.class);
    private final AccountPurge purge = mock(AccountPurge.class);
    private final ResendMailer mailer = mock(ResendMailer.class);
    private final AccountDeletionEmailComposer composer = mock(AccountDeletionEmailComposer.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-17T09:00:00Z"), ZoneId.of("Europe/Paris"));
    private final AccountDeletionService service = new AccountDeletionService(users, sessions, events, purge, mailer, composer, transactions,
        clock);

    private static User user(Long id) {
        User user = new User();
        user.setId(id);
        user.setEmail("camille@example.test");
        user.setFirstName("Camille");
        user.setLanguagePreference("en");
        return user;
    }

    @Test
    @SuppressWarnings("unchecked")
    void putsTheAccountOnHoldAndEmailsTheDayItGoes() throws Exception {
        User camille = user(1L);
        when(users.findById(1L)).thenReturn(Optional.of(camille));
        when(mailer.configured()).thenReturn(true);
        // The email goes once the hold is saved, outside the transaction.
        java.util.concurrent.atomic.AtomicBoolean inside = new java.util.concurrent.atomic.AtomicBoolean();
        when(transactions.execute(any())).thenAnswer(call -> {
            inside.set(true);
            try {
                return ((TransactionCallback<Object>) call.getArgument(0)).doInTransaction(null);
            } finally {
                inside.set(false);
            }
        });
        when(mailer.send(any())).thenAnswer(call -> {
            assertThat(inside).isFalse();
            return "e-1";
        });
        Email email = new Email("camille@example.test", "s", "h", "t", Map.of(), "k");
        when(composer.compose(eq("Camille"), eq("camille@example.test"), any(), eq(LocalDate.of(2026, 12, 17)), anyString())).thenReturn(email);
        assertThat(service.request(1L, "CAMILLE@example.test")).isEqualTo(LocalDate.of(2026, 12, 17));
        verify(sessions).endAll(1L);
        verify(mailer).send(email);
        assertThat(service.restorable(camille)).isTrue();

        // A mail that fails does not undo the hold.
        User again = user(2L);
        when(users.findById(2L)).thenReturn(Optional.of(again));
        when(mailer.send(any())).thenThrow(new MailException("refused"));
        assertThat(service.request(2L, "camille@example.test")).isNotNull();
        assertThatThrownBy(() -> service.request(3L, "x")).isInstanceOf(ResourceNotFoundException.class);
        User other = user(4L);
        when(users.findById(4L)).thenReturn(Optional.of(other));
        assertThatThrownBy(() -> service.request(4L, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void purgesOnlyAccountsStillOnHoldPastTheirThirtyDays() {
        User due = user(1L);
        due.setDeletedAt(LocalDateTime.of(2026, 10, 1, 9, 0));
        User restored = user(2L);
        User disabled = user(3L);
        disabled.setDeletedAt(LocalDateTime.of(2026, 10, 1, 9, 0));
        disabled.setDisabledAt(LocalDateTime.of(2026, 10, 2, 9, 0));
        when(users.heldBefore(any())).thenReturn(List.of(1L, 2L, 3L, 4L));
        when(users.findById(1L)).thenReturn(Optional.of(due));
        when(users.findById(2L)).thenReturn(Optional.of(restored));
        when(users.findById(3L)).thenReturn(Optional.of(disabled));
        when(users.findById(4L)).thenThrow(new IllegalStateException("database down"));
        when(purge.purge(1L)).thenReturn(40);
        when(transactions.execute(any())).thenAnswer(call -> ((TransactionCallback<Integer>) call.getArgument(0)).doInTransaction(null));
        assertThat(service.purgeDue()).isOne();
        verify(purge, never()).purge(2L);
        verify(purge, never()).purge(3L);
        assertThat(service.restorable(disabled)).isFalse();
        assertThat(service.restorable(due)).isFalse();

        when(users.heldBefore(any())).thenReturn(List.of());
        assertThat(service.purgeDue()).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void checksPasswordTotpSsoRevokesApiTokensRestoresAndHandlesInterruptedMail() throws Exception {
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        TotpService totp = mock(TotpService.class);
        AccountSessionRepository sessionRepo = mock(AccountSessionRepository.class);
        ApiTokenService apiTokens = mock(ApiTokenService.class);
        service.setSecurityDependencies(encoder, totp, sessionRepo);
        service.setApiTokens(apiTokens);
        when(transactions.execute(any())).thenAnswer(call -> ((TransactionCallback<Object>) call.getArgument(0)).doInTransaction(null));

        User bob = user(10L);
        bob.setLanguagePreference("fr");
        bob.setPasswordHash("hashed");
        bob.setTwoFactorEnabled(true);
        bob.setTwoFactorSecret("SECRET");
        when(users.findById(10L)).thenReturn(Optional.of(bob));
        when(encoder.matches("good", "hashed")).thenReturn(true);

        // Wrong email, missing/wrong password, invalid TOTP rejected
        assertThatThrownBy(() -> service.request(10L, null, "wrong@example.test", "good", "123456"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.request(10L, null, "camille@example.test", " ", "123456"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.request(10L, null, "camille@example.test", "bad", "123456"))
            .isInstanceOf(IllegalArgumentException.class);
        when(totp.matchingStep("SECRET", "000000", null)).thenReturn(java.util.OptionalLong.empty());
        assertThatThrownBy(() -> service.request(10L, null, "camille@example.test", "good", "000000"))
            .isInstanceOf(IllegalArgumentException.class);

        // SSO session skips password check, valid TOTP succeeds, API tokens revoked, InterruptedException handled
        AccountSession sso = new AccountSession();
        sso.setMethod(SignInMethod.KEYCLOAK);
        when(sessionRepo.findById(50L)).thenReturn(Optional.of(sso));
        when(totp.matchingStep("SECRET", "123456", null)).thenReturn(java.util.OptionalLong.of(42L));
        when(mailer.configured()).thenReturn(true);
        when(composer.compose(any(), any(), any(), any(), any())).thenReturn(new Email("camille@example.test", "s", "h", "t", Map.of(), "k"));
        when(mailer.send(any())).thenThrow(new InterruptedException("stop"));

        assertThat(service.request(10L, 50L, "camille@example.test", null, " 123456 ")).isEqualTo(LocalDate.of(2026, 12, 17));
        assertThat(Thread.interrupted()).isTrue();
        assertThat(bob.getLastTotpStep()).isEqualTo(42L);
        verify(apiTokens).revokeAll(10L);

        // Restore clears deletedAt
        service.restore(bob);
        assertThat(bob.getDeletedAt()).isNull();
        assertThat(service.restorable(bob)).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void coversPasswordAndTotpValidationAndPurgeEdgeBranches() {
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        TotpService totp = mock(TotpService.class);
        AccountSessionRepository sessionRepo = mock(AccountSessionRepository.class);
        service.setSecurityDependencies(encoder, totp, sessionRepo);
        when(transactions.execute(any())).thenAnswer(call -> ((TransactionCallback<Object>) call.getArgument(0)).doInTransaction(null));

        User u = new User();
        u.setId(20L);
        u.setEmail("pw@example.test");
        u.setPasswordHash("$2a$hash");
        u.setTwoFactorEnabled(true);
        u.setTwoFactorSecret("SEC");
        when(users.findById(20L)).thenReturn(Optional.of(u));
        AccountSession pwSession = new AccountSession();
        pwSession.setMethod(SignInMethod.PASSWORD);
        when(sessionRepo.findById(60L)).thenReturn(Optional.of(pwSession));

        // Blank password and wrong password rejected
        assertThatThrownBy(() -> service.request(20L, 60L, "pw@example.test", null, "123456"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.request(20L, 60L, "pw@example.test", "  ", "123456"))
            .isInstanceOf(IllegalArgumentException.class);
        when(encoder.matches("wrong", "$2a$hash")).thenReturn(false);
        assertThatThrownBy(() -> service.request(20L, 60L, "pw@example.test", "wrong", "123456"))
            .isInstanceOf(IllegalArgumentException.class);

        // Valid password + invalid/null TOTP rejected
        when(encoder.matches("good", "$2a$hash")).thenReturn(true);
        when(totp.matchingStep("SEC", null, null)).thenReturn(java.util.OptionalLong.empty());
        assertThatThrownBy(() -> service.request(20L, 60L, "pw@example.test", "good", null))
            .isInstanceOf(IllegalArgumentException.class);

        // sessionId != null with null sessionRepository falls back to password check; null passwordEncoder skips password check
        service.setSecurityDependencies(null, totp, null);
        u.setTwoFactorEnabled(false);
        assertThat(service.request(20L, 60L, "pw@example.test", null, null)).isEqualTo(LocalDate.of(2026, 12, 17));
        u.setDeletedAt(null);

        // Blank and null passwordHash users bypass password check; null secret bypasses TOTP check
        service.setSecurityDependencies(encoder, totp, sessionRepo);
        u.setPasswordHash("  ");
        u.setTwoFactorEnabled(true);
        u.setTwoFactorSecret(null);
        assertThat(service.request(20L, null, "pw@example.test", null, null)).isEqualTo(LocalDate.of(2026, 12, 17));
        u.setDeletedAt(null);
        u.setPasswordHash(null);
        assertThat(service.request(20L, null, "pw@example.test", null, null)).isEqualTo(LocalDate.of(2026, 12, 17));

        // purgeDue: still-restorable user skipped & null transaction result handled
        User recent = user(21L);
        recent.setDeletedAt(LocalDateTime.of(2026, 11, 15, 9, 0));
        when(users.heldBefore(any())).thenReturn(List.of(21L, 22L));
        when(users.findById(21L)).thenReturn(Optional.of(recent));
        org.mockito.Mockito.doAnswer(call -> {
            Object res = ((TransactionCallback<Integer>) call.getArgument(0)).doInTransaction(null);
            return Integer.valueOf(0).equals(res) ? null : res;
        }).when(transactions).execute(any());
        when(users.findById(22L)).thenReturn(Optional.empty());
        assertThat(service.purgeDue()).isZero();
    }
}
