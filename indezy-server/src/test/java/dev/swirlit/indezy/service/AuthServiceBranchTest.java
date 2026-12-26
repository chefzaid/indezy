package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.LoginRequest;
import dev.swirlit.indezy.dto.RegisterRequest;
import dev.swirlit.indezy.exception.AccountOnHoldException;
import dev.swirlit.indezy.exception.TwoFactorRequiredException;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.account.AccountDeletionService;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthServiceBranchTest {

    @Test
    void coversKeycloakMfaAssertionsRecoveryCodesResetAndOnHoldBranches() {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        AccountSessionService sessions = mock(AccountSessionService.class);
        AccountEventService events = mock(AccountEventService.class);
        JwtDecoder decoder = mock(JwtDecoder.class);
        TotpService totp = mock(TotpService.class);
        JobBoardSources sources = mock(JobBoardSources.class);
        AccountDeletionService deletion = mock(AccountDeletionService.class);
        AccountEmailService emails = mock(AccountEmailService.class);
        Transactions tx = mock(Transactions.class);
        when(tx.write(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());

        AuthService service = new AuthService(users, freelances, encoder, sessions, events, decoder, totp, sources, deletion, emails, tx);

        User user = new User();
        user.setId(1L);
        user.setEmail("z@ex.com");
        user.setFirstName("Zaid");
        user.setLastName("Dev");
        user.setPasswordHash("hash");
        user.setTwoFactorEnabled(true);
        user.setTwoFactorSecret("SECRET");
        user.setTwoFactorRecoveryCodes("CODE1,CODE2");
        user.setEmailVerified(true);

        Freelance freelance = new Freelance();
        freelance.setId(10L);
        freelance.setEmail("z@ex.com");

        when(users.findByEmail("z@ex.com")).thenReturn(Optional.of(user));
        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(freelances.findByEmail("z@ex.com")).thenReturn(Optional.of(freelance));
        when(encoder.matches("pw", "hash")).thenReturn(true);
        when(sessions.open(any(), any())).thenReturn("tok");
        when(sessions.resumeOrOpen(any(), any(), any())).thenReturn("kc-tok");

        LoginRequest req = new LoginRequest();
        req.setEmail("z@ex.com");
        req.setPassword("pw");
        req.setTotpCode("CODE1");
        when(totp.matchingStep("SECRET", "CODE1", null)).thenReturn(OptionalLong.empty());
        when(totp.consumeRecoveryCode("CODE1,CODE2", "CODE1")).thenReturn(Optional.of(""));
        assertThat(service.login(req).getToken()).isEqualTo("tok");

        req.setTotpCode("123456");
        when(totp.matchingStep("SECRET", "123456", null)).thenReturn(OptionalLong.of(42L));
        when(users.claimTotpStep(1L, 42L)).thenReturn(0);
        assertThatThrownBy(() -> service.login(req)).isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        user.setTwoFactorEnabled(false);
        user.setDeletedAt(LocalDateTime.now().minusDays(1));
        when(deletion.restorable(user)).thenReturn(true);
        assertThatThrownBy(() -> service.login(req)).isInstanceOf(AccountOnHoldException.class);

        when(emails.reset("rst", "newpw")).thenReturn(user);
        assertThat(service.resetPassword("rst", "newpw").getToken()).isNull();

        assertThatThrownBy(() -> service.loginWithKeycloak("   ", false)).isInstanceOf(BadCredentialsException.class);
        Jwt unverified = Jwt.withTokenValue("t").header("alg", "none").claim("email", "z@ex.com")
            .claim("preferred_username", "z").claim("email_verified", false).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        when(decoder.decode("unverified")).thenReturn(unverified);
        assertThatThrownBy(() -> service.loginWithKeycloak("unverified", false)).isInstanceOf(BadCredentialsException.class);

        user.setDeletedAt(null);
        user.setTwoFactorEnabled(true);
        // Reset password and Keycloak login when twoFactorEnabled=true but secret is null
        user.setTwoFactorSecret(null);
        assertThat(service.resetPassword("rst", "newpw").getToken()).isEqualTo("tok");
        Jwt noAcr = Jwt.withTokenValue("t").header("alg", "none").claim("email", "z@ex.com")
            .claim("preferred_username", "z").claim("email_verified", true)
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        when(decoder.decode("noacr")).thenReturn(noAcr);
        assertThat(service.loginWithKeycloak("noacr", false).getToken()).isEqualTo("kc-tok");

        // Secret present + missing acr/amr claims -> requires 2FA
        user.setTwoFactorSecret("SECRET");
        assertThatThrownBy(() -> service.loginWithKeycloak("noacr", false)).isInstanceOf(TwoFactorRequiredException.class);

        Jwt noMfa = Jwt.withTokenValue("t").header("alg", "none").claim("email", "z@ex.com")
            .claim("preferred_username", "z").claim("email_verified", true).claim("acr", "loa-1")
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        when(decoder.decode("nomfa")).thenReturn(noMfa);
        assertThatThrownBy(() -> service.loginWithKeycloak("nomfa", false)).isInstanceOf(TwoFactorRequiredException.class);

        for (Map<String, Object> mfaClaims : List.of(
            Map.<String, Object>of("amr", List.of("otp")),
            Map.<String, Object>of("amr", List.of("hwk")),
            Map.<String, Object>of("amr", List.of("swk")),
            Map.<String, Object>of("amr", List.of("mfa")),
            Map.<String, Object>of("acr", "aal2"),
            Map.<String, Object>of("acr", "urn:mfa:2fa"),
            Map.<String, Object>of("acr", "loa-2"))) {
            Jwt.Builder jb = Jwt.withTokenValue("t").header("alg", "none").claim("email", "z@ex.com")
                .claim("preferred_username", "z").claim("email_verified", true)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
            mfaClaims.forEach(jb::claim);
            when(decoder.decode("mfa")).thenReturn(jb.build());
            assertThat(service.loginWithKeycloak("mfa", false).getToken()).isEqualTo("kc-tok");
        }

        user.setDisabledAt(LocalDateTime.now());
        when(deletion.restorable(user)).thenReturn(false);
        assertThatThrownBy(() -> service.loginWithKeycloak("mfa", false)).isInstanceOf(BadCredentialsException.class);
        assertRegisterVerificationRequired(service, users, freelances, encoder, emails);
    }

    private static void assertRegisterVerificationRequired(AuthService service, UserRepository users,
                                                           FreelanceRepository freelances, PasswordEncoder encoder,
                                                           AccountEmailService emails) {
        RegisterRequest reg = new RegisterRequest();
        reg.setEmail("new@ex.com");
        reg.setFirstName("New");
        reg.setLastName("User");
        reg.setPassword("secret123456");
        when(encoder.encode("secret123456")).thenReturn("h");
        when(users.findByEmail("new@ex.com")).thenReturn(Optional.empty());
        when(users.existsByEmailIgnoreCase("new@ex.com")).thenReturn(false);
        when(users.save(any())).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(99L);
            return u;
        });
        when(freelances.findByEmail("new@ex.com")).thenReturn(Optional.empty());
        when(freelances.save(any())).thenAnswer(inv -> {
            Freelance fl = inv.getArgument(0);
            fl.setId(88L);
            return fl;
        });
        when(emails.verificationRequired()).thenReturn(true);
        AccountEmailService.Pending pending = mock(AccountEmailService.Pending.class);
        when(emails.requireVerification(any())).thenReturn(pending);
        assertThat(service.register(reg).getToken()).isNull();
    }
}
