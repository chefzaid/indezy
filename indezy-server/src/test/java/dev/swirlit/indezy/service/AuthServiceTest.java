package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.LoginRequest;
import dev.swirlit.indezy.dto.LoginResponse;
import dev.swirlit.indezy.dto.RegisterRequest;
import dev.swirlit.indezy.exception.AccountAlreadyExistsException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.TwoFactorRequiredException;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.model.enums.SignInMethod;
import dev.swirlit.indezy.model.enums.EmploymentStatus;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.authentication.BadCredentialsException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private FreelanceRepository freelanceRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private AccountSessionService sessions;

    @Mock
    private AccountEventService events;

    @Mock
    private JwtDecoder keycloakJwtDecoder;

    @Mock
    private TotpService totpService;

    @Mock
    private JobBoardSources jobBoardSources;

    @Mock
    private dev.swirlit.indezy.service.account.AccountDeletionService deletion;

    @Mock
    private AccountEmailService accountEmails;

    @Spy
    private Transactions transactions = Transactions.inline();

    @InjectMocks
    private AuthService authService;

    private User testUser;
    private Freelance testFreelance;
    private LoginRequest loginRequest;
    private RegisterRequest registerRequest;

    @BeforeEach
    void setUp() {
        testUser = new User();
        testUser.setId(1L);
        testUser.setEmail("test@example.com");
        testUser.setFirstName("John");
        testUser.setLastName("Doe");
        testUser.setPasswordHash("hashedPassword");

        testFreelance = new Freelance();
        testFreelance.setId(41L);
        testFreelance.setEmail("test@example.com");
        lenient().when(freelanceRepository.findByEmail(any(String.class)))
                .thenReturn(Optional.of(testFreelance));

        loginRequest = new LoginRequest();
        loginRequest.setEmail("test@example.com");
        loginRequest.setPassword("password123");

        registerRequest = new RegisterRequest();
        registerRequest.setFirstName("John");
        registerRequest.setLastName("Doe");
        registerRequest.setEmail("test@example.com");
        registerRequest.setPassword("password123");
    }

    @Test
    void login_ShouldReturnLoginResponse_WhenCredentialsAreValid() {
        // Given
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));
        when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
        when(sessions.open(any(User.class), any(SignInMethod.class))).thenReturn("jwt-token");

        // When
        LoginResponse response = authService.login(loginRequest);

        // Then
        assertThat(response).isNotNull();
        assertThat(response.getToken()).isEqualTo("jwt-token");
        assertThat(response.getUser().getId()).isEqualTo(41L);
        assertThat(response.getUser().getAccountId()).isEqualTo(1L);
        assertThat(response.getUser().getEmail()).isEqualTo("test@example.com");
        assertThat(response.getUser().getFirstName()).isEqualTo("John");
        assertThat(response.getUser().getLastName()).isEqualTo("Doe");
        verify(sessions).open(testUser, SignInMethod.PASSWORD);
    }

    @Test
    void login_WithTwoFactorEnabled_ShouldAskForTheCodeThenCheckIt() {
        testUser.setTwoFactorEnabled(true);
        testUser.setTwoFactorSecret("SECRET");
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));
        when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);

        // Right password, no code: the client must ask for it.
        assertThatThrownBy(() -> authService.login(loginRequest)).isInstanceOf(TwoFactorRequiredException.class);

        // Wrong code: rejected like a wrong password.
        loginRequest.setTotpCode("000000");
        when(totpService.matchingStep("SECRET", "000000", null)).thenReturn(java.util.OptionalLong.empty());
        assertThatThrownBy(() -> authService.login(loginRequest)).isInstanceOf(ResourceNotFoundException.class);
        verify(events).record(1L, AccountEventType.SIGN_IN_REFUSED, "TWO_FACTOR");

        // Valid code: signed in and atomically claims the accepted step to prevent replay.
        loginRequest.setTotpCode(" 123456 ");
        when(totpService.matchingStep("SECRET", "123456", null)).thenReturn(java.util.OptionalLong.of(42L));
        when(userRepository.claimTotpStep(1L, 42L)).thenReturn(1);
        when(sessions.open(any(User.class), any(SignInMethod.class))).thenReturn("jwt-token");
        assertThat(authService.login(loginRequest).getToken()).isEqualTo("jwt-token");
        verify(userRepository).claimTotpStep(1L, 42L);

        // Concurrent replay on the same step is rejected even if another thread loaded null lastTotpStep before DB write.
        testUser.setLastTotpStep(null);
        when(userRepository.claimTotpStep(1L, 42L)).thenReturn(0);
        assertThatThrownBy(() -> authService.login(loginRequest)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void login_WithBlankCodeOrTwoFactorWithoutSecret_ShouldAskForTheCodeOrSkipIt() {
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));
        when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
        when(sessions.open(any(User.class), any(SignInMethod.class))).thenReturn("jwt-token");

        // A blank code is no code.
        testUser.setTwoFactorEnabled(true);
        testUser.setTwoFactorSecret("SECRET");
        loginRequest.setTotpCode("   ");
        assertThatThrownBy(() -> authService.login(loginRequest)).isInstanceOf(TwoFactorRequiredException.class);

        // Turned on but never set up (no secret): the password is enough, as before it was turned on.
        testUser.setTwoFactorSecret(null);
        assertThat(authService.login(loginRequest).getToken()).isEqualTo("jwt-token");
        verify(totpService, never()).validateCode(any(), any());
    }

    @Test
    void resetPassword_ShouldOpenNoSessionForAnAccountOnHoldOrDisabled() {
        when(accountEmails.reset("token", "N3w-password!")).thenReturn(testUser);
        when(sessions.open(testUser, SignInMethod.EMAIL_LINK)).thenReturn("jwt-token");
        assertThat(authService.resetPassword("token", "N3w-password!").getToken()).isEqualTo("jwt-token");

        // The password is changed all the same, but the link signs nobody in.
        testUser.setDeletedAt(java.time.LocalDateTime.now());
        assertThat(authService.resetPassword("token", "N3w-password!").getToken()).isNull();
        testUser.setDeletedAt(null);
        testUser.setDisabledAt(java.time.LocalDateTime.now());
        assertThat(authService.resetPassword("token", "N3w-password!").getToken()).isNull();
        testUser.setDisabledAt(null);
        testUser.setTwoFactorEnabled(true);
        testUser.setTwoFactorSecret("SECRET");
        assertThat(authService.resetPassword("token", "N3w-password!").getToken()).isNull();
        verify(sessions, times(1)).open(any(), any());
    }

    @Test
    void login_ShouldThrowException_WhenUserNotFound() {
        // Given
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> authService.login(loginRequest))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Invalid email or password");
    }

    @Test
    void login_ShouldThrowException_WhenAccountIsSoftDeleted() {
        // Given a soft-deleted account
        testUser.setDeletedAt(java.time.LocalDateTime.now());
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));

        // When & Then login is refused with the generic error and the password is never checked.
        assertThatThrownBy(() -> authService.login(loginRequest))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Invalid email or password");
        verify(passwordEncoder, never()).matches(any(), any());
    }

    @Test
    void login_ShouldThrowException_WhenPasswordIsInvalid() {
        // Given
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));
        when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(false);

        // When & Then
        assertThatThrownBy(() -> authService.login(loginRequest))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Invalid email or password");
        verify(events).record(1L, AccountEventType.SIGN_IN_REFUSED, "PASSWORD");
        verify(sessions, never()).open(any(), any());
    }

    @Test
    void register_ShouldReturnLoginResponse_WhenDataIsValid() {
        // Given
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.empty());
        when(passwordEncoder.encode("password123")).thenReturn("hashedPassword");
        when(userRepository.save(any(User.class))).thenReturn(testUser);
        when(sessions.open(any(User.class), any(SignInMethod.class))).thenReturn("jwt-token");

        // When
        LoginResponse response = authService.register(registerRequest);

        // Then
        assertThat(response).isNotNull();
        assertThat(response.getToken()).isEqualTo("jwt-token");
        assertThat(response.getUser().getId()).isEqualTo(41L);
        assertThat(response.getUser().getAccountId()).isEqualTo(1L);
        assertThat(response.getUser().getEmail()).isEqualTo("test@example.com");
        assertThat(response.getUser().getFirstName()).isEqualTo("John");
        assertThat(response.getUser().getLastName()).isEqualTo("Doe");

        verify(userRepository).save(any(User.class));
    }

    @Test
    void register_ShouldSendTheConfirmationLinkOnceTheAccountIsSaved_WhenTheAddressMustBeConfirmed() {
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.empty());
        when(passwordEncoder.encode("password123")).thenReturn("hashedPassword");
        when(userRepository.save(any(User.class))).thenReturn(testUser);
        when(accountEmails.verificationRequired()).thenReturn(true);
        AccountEmailService.Pending link = new AccountEmailService.Pending(null, 1L);
        when(accountEmails.requireVerification(testUser)).thenReturn(link);

        LoginResponse response = authService.register(registerRequest);

        assertThat(response.getToken()).isNull();
        // Hashed before the transaction, the link sent after it.
        InOrder order = inOrder(passwordEncoder, transactions, accountEmails);
        order.verify(passwordEncoder).encode("password123");
        order.verify(transactions).write(any());
        order.verify(accountEmails).deliver(link);
        verify(sessions, never()).open(any(), any());
    }

    @Test
    void register_ShouldThrowException_WhenUserAlreadyExists() {
        // Given
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));

        // When & Then
        assertThatThrownBy(() -> authService.register(registerRequest))
                .isInstanceOf(AccountAlreadyExistsException.class)
                .hasMessage("User with this email already exists");

        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void loginWithKeycloak_ShouldLinkVerifiedIdentityAndReturnLocalSession() {
        Jwt identity = Jwt.withTokenValue("keycloak-token")
                .header("alg", "RS256")
                .subject("keycloak-user-id")
                .claim("email", "test@example.com")
                .claim("email_verified", true)
                .claim("preferred_username", "testuser")
                .build();
        when(keycloakJwtDecoder.decode("keycloak-token")).thenReturn(identity);
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));
        when(sessions.resumeOrOpen(any(User.class), eq(SignInMethod.KEYCLOAK), isNull())).thenReturn("jwt-token");

        LoginResponse response = authService.loginWithKeycloak("keycloak-token", false);

        assertThat(response.getToken()).isEqualTo("jwt-token");
        assertThat(response.getUser().getEmail()).isEqualTo("test@example.com");
        assertThat(response.getUser().isOnboardingPending()).isFalse();
        verify(keycloakJwtDecoder).decode("keycloak-token");
    }

    @Test
    void loginWithKeycloak_ShouldFindAnAccountRegisteredWithCapitals() {
        // Registered as Test@Example.com before addresses were kept in lower case: the identity signs in to it, no second one.
        Jwt identity = Jwt.withTokenValue("keycloak-token")
                .header("alg", "RS256")
                .subject("keycloak-user-id")
                .claim("email", "test@example.com")
                .claim("email_verified", true)
                .claim("preferred_username", "testuser")
                .build();
        when(keycloakJwtDecoder.decode("keycloak-token")).thenReturn(identity);
        when(userRepository.findFirstByEmailIgnoreCaseOrderByIdAsc("test@example.com")).thenReturn(Optional.of(testUser));
        when(sessions.resumeOrOpen(any(User.class), eq(SignInMethod.KEYCLOAK), isNull())).thenReturn("jwt-token");

        assertThat(authService.loginWithKeycloak("keycloak-token", false).getToken()).isEqualTo("jwt-token");
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void loginWithKeycloak_ShouldProvisionAProfileForANewVerifiedIdentity() {
        Jwt identity = Jwt.withTokenValue("keycloak-token")
                .header("alg", "RS256")
                .subject("keycloak-user-id")
                .claim("email", "ZAID@swirlit.dev")
                .claim("email_verified", true)
                .claim("preferred_username", "zaid")
                .build();
        when(keycloakJwtDecoder.decode("keycloak-token")).thenReturn(identity);
        when(userRepository.findByEmail("zaid@swirlit.dev")).thenReturn(Optional.empty());
        when(passwordEncoder.encode(any(String.class))).thenReturn("unusable-random-hash");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User saved = invocation.getArgument(0);
            saved.setId(7L);
            return saved;
        });
        when(freelanceRepository.findByEmail("zaid@swirlit.dev")).thenReturn(Optional.empty());
        when(freelanceRepository.save(any(Freelance.class))).thenAnswer(invocation -> {
            Freelance saved = invocation.getArgument(0);
            saved.setId(8L);
            return saved;
        });
        when(sessions.resumeOrOpen(any(User.class), eq(SignInMethod.KEYCLOAK), isNull())).thenReturn("jwt-token");

        LoginResponse response = authService.loginWithKeycloak("keycloak-token", false);

        assertThat(response.getUser().getFirstName()).isEqualTo("zaid");
        assertThat(response.getUser().getLastName()).isEqualTo("User");
        assertThat(response.getUser().getEmail()).isEqualTo("zaid@swirlit.dev");
        assertThat(response.getUser().getId()).isEqualTo(8L);
        assertThat(response.getUser().getAccountId()).isEqualTo(7L);
        // A first sign-in through Keycloak is welcomed like a registration.
        assertThat(response.getUser().isOnboardingPending()).isTrue();
        verify(userRepository).save(argThat(user ->
                "unusable-random-hash".equals(user.getPasswordHash()) && user.getAutoArchive() &&
                    Integer.valueOf(3).equals(user.getContactRetentionYears())));
        verify(freelanceRepository).save(argThat(freelance ->
                freelance.getStatus() == EmploymentStatus.FREELANCE &&
                        "zaid@swirlit.dev".equals(freelance.getEmail())));
        verify(jobBoardSources).seed(8L);
    }

    @Test
    void loginWithKeycloak_ShouldRejectMissingOrIncompleteIdentity() {
        assertThatThrownBy(() -> authService.loginWithKeycloak(" ", false))
                .isInstanceOf(BadCredentialsException.class);

        Jwt identity = Jwt.withTokenValue("keycloak-token")
                .header("alg", "RS256")
                .subject("keycloak-user-id")
                .claim("email", "test@example.com")
                .claim("email_verified", false)
                .claim("preferred_username", "testuser")
                .build();
        when(keycloakJwtDecoder.decode("keycloak-token")).thenReturn(identity);

        assertThatThrownBy(() -> authService.loginWithKeycloak("keycloak-token", false))
                .isInstanceOf(BadCredentialsException.class);
    }

    @Test
    void loginWithKeycloak_ShouldRejectSoftDeletedAccount() {
        Jwt identity = Jwt.withTokenValue("keycloak-token")
                .header("alg", "RS256")
                .subject("keycloak-user-id")
                .claim("email", "test@example.com")
                .claim("email_verified", true)
                .claim("preferred_username", "testuser")
                .build();
        testUser.setDeletedAt(java.time.LocalDateTime.now());
        when(keycloakJwtDecoder.decode("keycloak-token")).thenReturn(identity);
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));

        assertThatThrownBy(() -> authService.loginWithKeycloak("keycloak-token", false))
                .isInstanceOf(BadCredentialsException.class);
    }

    @Test
    void login_ShouldSayAnAccountIsOnHoldAndRestoreItWhenAsked() {
        testUser.setDeletedAt(java.time.LocalDateTime.of(2026, 11, 17, 9, 0));
        LoginRequest request = new LoginRequest();
        request.setEmail("test@example.com");
        request.setPassword("password");
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));
        when(deletion.restorable(testUser)).thenReturn(true);
        when(passwordEncoder.matches("password", testUser.getPasswordHash())).thenReturn(true);

        assertThatThrownBy(() -> authService.login(request)).isInstanceOf(dev.swirlit.indezy.exception.AccountOnHoldException.class)
            .satisfies(e -> assertThat(((dev.swirlit.indezy.exception.AccountOnHoldException) e).getPurgeOn())
                .isEqualTo(java.time.LocalDate.of(2026, 12, 17)));
        verify(deletion, never()).restore(any());

        request.setRestore(true);
        org.mockito.Mockito.doAnswer(call -> {
            testUser.setDeletedAt(null);
            return null;
        }).when(deletion).restore(testUser);
        try {
            authService.login(request);
        } catch (RuntimeException ignored) {
            // What follows the restore (the workspace, the session) is covered by the sign-in tests.
        }
        verify(deletion).restore(testUser);
    }

    @Test
    void coversRecoveryCodesVerifyEmailKeycloakClaimsMfaAssertionsAndRestorableKeycloak() {
        // Recovery code login (both last recovery code -> null and remaining recovery codes kept)
        testUser.setTwoFactorEnabled(true);
        testUser.setTwoFactorSecret("SECRET");
        testUser.setTwoFactorRecoveryCodes("HASH1\nHASH2");
        loginRequest.setTotpCode("RECOV-1");
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));
        when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
        when(totpService.matchingStep("SECRET", "RECOV-1", null)).thenReturn(java.util.OptionalLong.empty());
        when(totpService.consumeRecoveryCode("HASH1\nHASH2", "RECOV-1")).thenReturn(Optional.of("HASH2"));
        when(sessions.open(testUser, SignInMethod.PASSWORD)).thenReturn("jwt-recov");
        assertThat(authService.login(loginRequest).getToken()).isEqualTo("jwt-recov");
        assertThat(testUser.getTwoFactorRecoveryCodes()).isEqualTo("HASH2");

        when(totpService.consumeRecoveryCode("HASH2", "RECOV-1")).thenReturn(Optional.of(""));
        assertThat(authService.login(loginRequest).getToken()).isEqualTo("jwt-recov");
        assertThat(testUser.getTwoFactorRecoveryCodes()).isNull();

        // verifyEmail: missing user & happy path
        when(accountEmails.verify("tok-missing")).thenReturn(new AccountEmailService.Verified(999L, "s"));
        when(userRepository.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> authService.verifyEmail("tok-missing")).isInstanceOf(ResourceNotFoundException.class);
        when(accountEmails.verify("tok-ok")).thenReturn(new AccountEmailService.Verified(1L, "sess-ok"));
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        assertThat(authService.verifyEmail("tok-ok").getToken()).isEqualTo("sess-ok");

        // Keycloak null token & incomplete claims (null/blank email, null/blank username)
        assertThatThrownBy(() -> authService.loginWithKeycloak(null, false)).isInstanceOf(BadCredentialsException.class);
        for (Jwt bad : java.util.List.of(
                Jwt.withTokenValue("t").header("alg", "RS256").subject("s").claim("email_verified", true).claim("preferred_username", "u").build(),
                Jwt.withTokenValue("t").header("alg", "RS256").subject("s").claim("email", "  ").claim("email_verified", true).claim("preferred_username", "u").build(),
                Jwt.withTokenValue("t").header("alg", "RS256").subject("s").claim("email", "a@b.c").claim("email_verified", true).build(),
                Jwt.withTokenValue("t").header("alg", "RS256").subject("s").claim("email", "a@b.c").claim("email_verified", true).claim("preferred_username", "  ").build())) {
            when(keycloakJwtDecoder.decode("bad")).thenReturn(bad);
            assertThatThrownBy(() -> authService.loginWithKeycloak("bad", false)).isInstanceOf(BadCredentialsException.class);
        }

        // Keycloak 2FA: refused without MFA or weak amr/acr; accepted with amr (mfa/otp/hwk/swk) or acr (mfa/2fa/aal2/loa-2)
        Jwt noMfa = Jwt.withTokenValue("t").header("alg", "RS256").subject("s")
            .claim("email", "test@example.com").claim("email_verified", true).claim("preferred_username", "u")
            .claim("amr", java.util.List.of("pwd")).claim("acr", "loa-1").build();
        when(keycloakJwtDecoder.decode("no-mfa")).thenReturn(noMfa);
        assertThatThrownBy(() -> authService.loginWithKeycloak("no-mfa", false)).isInstanceOf(TwoFactorRequiredException.class);

        when(sessions.resumeOrOpen(any(User.class), eq(SignInMethod.KEYCLOAK), isNull())).thenReturn("kc-tok");
        for (String method : java.util.List.of("mfa", "otp", "hwk", "swk")) {
            Jwt jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject("s")
                .claim("email", "test@example.com").claim("email_verified", true).claim("preferred_username", "u")
                .claim("amr", java.util.List.of(method)).build();
            when(keycloakJwtDecoder.decode("amr-" + method)).thenReturn(jwt);
            assertThat(authService.loginWithKeycloak("amr-" + method, false).getToken()).isEqualTo("kc-tok");
        }
        for (String acr : java.util.List.of("urn:mfa", "urn:2fa", "aal2", "loa-2")) {
            Jwt jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject("s")
                .claim("email", "test@example.com").claim("email_verified", true).claim("preferred_username", "u")
                .claim("acr", acr).build();
            when(keycloakJwtDecoder.decode("acr-" + acr)).thenReturn(jwt);
            assertThat(authService.loginWithKeycloak("acr-" + acr, false).getToken()).isEqualTo("kc-tok");
        }

        // Keycloak restorable soft-deleted account + non-blank given_name/family_name provisioning
        testUser.setTwoFactorEnabled(false);
        testUser.setDeletedAt(java.time.LocalDateTime.of(2026, 11, 17, 9, 0));
        when(deletion.restorable(testUser)).thenReturn(true);
        assertThat(authService.loginWithKeycloak("no-mfa", true).getToken()).isEqualTo("kc-tok");
        verify(deletion).restore(testUser);

        Jwt named = Jwt.withTokenValue("t").header("alg", "RS256").subject("s")
            .claim("email", "named@example.com").claim("email_verified", true).claim("preferred_username", "u")
            .claim("given_name", "Marie").claim("family_name", "   ").build();
        when(keycloakJwtDecoder.decode("named")).thenReturn(named);
        when(userRepository.findByEmail("named@example.com")).thenReturn(Optional.empty());
        when(passwordEncoder.encode(any())).thenReturn("h");
        when(userRepository.save(any())).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(99L);
            return u;
        });
        LoginResponse provisioned = authService.loginWithKeycloak("named", false);
        assertThat(provisioned.getUser().getFirstName()).isEqualTo("Marie");
        assertThat(provisioned.getUser().getLastName()).isEqualTo("User");
    }

    @Test
    void loginWith2faRestoreUpdatesInMemoryLastTotpStepBeforeRestore() {
        testUser.setTwoFactorEnabled(true);
        testUser.setTwoFactorSecret("SECRET");
        testUser.setLastTotpStep(100L);
        testUser.setDeletedAt(java.time.LocalDateTime.of(2026, 11, 17, 9, 0));
        loginRequest.setTotpCode("123456");
        loginRequest.setRestore(true);

        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));
        when(deletion.restorable(testUser)).thenReturn(true);
        when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
        when(totpService.matchingStep("SECRET", "123456", 100L)).thenReturn(java.util.OptionalLong.of(101L));
        when(userRepository.claimTotpStep(1L, 101L)).thenReturn(1);
        when(sessions.open(testUser, SignInMethod.PASSWORD)).thenReturn("restored-tok");

        LoginResponse res = authService.login(loginRequest);
        assertThat(res.getToken()).isEqualTo("restored-tok");
        assertThat(testUser.getLastTotpStep()).isEqualTo(101L);
        verify(deletion).restore(testUser);
    }
}
