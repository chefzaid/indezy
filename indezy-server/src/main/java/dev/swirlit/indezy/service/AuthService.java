package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.RetriedOnRace;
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
import dev.swirlit.indezy.util.SecurityUtils;
import dev.swirlit.indezy.exception.AccountOnHoldException;
import dev.swirlit.indezy.service.account.AccountDeletionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import dev.swirlit.indezy.exception.EmailUnverifiedException;

import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class AuthService {

    private final UserRepository userRepository;
    private final FreelanceRepository freelanceRepository;
    private final PasswordEncoder passwordEncoder;
    private final AccountSessionService sessions;
    private final AccountEventService events;
    private final JwtDecoder keycloakJwtDecoder;
    private final TotpService totpService;
    private final JobBoardSources jobBoardSources;
    private final AccountDeletionService deletion;
    private final AccountEmailService accountEmails;
    private final Transactions transactions;

    /**
     * Signs in with a password. The password is checked outside any transaction: hashing it takes a moment, and sign-ins
     * coming fast (a burst of attempts) would otherwise hold the pool's connections meanwhile; the session opens in a short
     * transaction once it is right.
     */
    @RetriedOnRace
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public LoginResponse login(LoginRequest request) {
        log.debug("Attempting login");
        
        User user = AccountLookup.byTypedEmail(userRepository, request.getEmail())
                .orElseThrow(() -> new ResourceNotFoundException("Invalid email or password"));

        // Disabled accounts, and deleted ones past their hold, cannot log in; report the same generic error to avoid
        // leaking state. An account on hold is told so only once its credentials are checked.
        if (!user.isActive() && !deletion.restorable(user)) {
            throw new ResourceNotFoundException("Invalid email or password");
        }

        if (!passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            events.record(user.getId(), AccountEventType.SIGN_IN_REFUSED, "PASSWORD");
            throw new ResourceNotFoundException("Invalid email or password");
        }
        TwoFactorCheck twoFactor = requireTwoFactorCode(user, request.getTotpCode());
        if (AccountEmailService.unverified(user)) {
            throw new EmailUnverifiedException();
        }
        record LoginOutcome(LoginResponse response, Long userId, Long restoredUserId, boolean twoFactorRefused) {
        }
        LoginOutcome outcome = transactions.write(() -> {
            // Reload the managed User inside the transaction so concurrent TOTP claims or account edits are never clobbered.
            User managed = userRepository.findById(user.getId()).orElse(user);
            if (!managed.isActive() && !deletion.restorable(managed)) {
                throw new ResourceNotFoundException("Invalid email or password");
            }
            if (twoFactor.step() != null) {
                if (userRepository.claimTotpStep(managed.getId(), twoFactor.step()) == 0) {
                    return new LoginOutcome(null, managed.getId(), null, true);
                }
                managed.setLastTotpStep(twoFactor.step());
            }
            if (twoFactor.consumedRecovery()) {
                // Re-verify against the managed entity so a single recovery code cannot be consumed concurrently twice.
                var remaining = totpService.consumeRecoveryCode(managed.getTwoFactorRecoveryCodes(), request.getTotpCode().trim());
                if (remaining.isEmpty()) {
                    return new LoginOutcome(null, managed.getId(), null, true);
                }
                managed.setTwoFactorRecoveryCodes(remaining.get().isEmpty() ? null : remaining.get());
                userRepository.saveAndFlush(managed);
            }
            boolean restored = offHold(managed, request.getRestore());
            Freelance freelance = ensureFreelanceProfile(managed);
            String token = sessions.open(managed, SignInMethod.PASSWORD);
            log.debug("Login successful for user ID: {}", managed.getId());
            return new LoginOutcome(toLoginResponse(managed, freelance.getId(), token), managed.getId(), restored ? managed.getId() : null, false);
        });
        if (outcome.twoFactorRefused()) {
            events.record(outcome.userId(), AccountEventType.SIGN_IN_REFUSED, "TWO_FACTOR");
            throw new ResourceNotFoundException("Invalid email or password");
        }
        if (outcome.restoredUserId() != null) {
            deletion.recordRestored(outcome.restoredUserId());
        }
        sessions.recordSignedIn(outcome.userId(), SignInMethod.PASSWORD);
        return outcome.response();
    }

    private record TwoFactorCheck(Long step, boolean consumedRecovery, String remainingRecoveryCodes) {
        static final TwoFactorCheck NOT_REQUIRED = new TwoFactorCheck(null, false, null);

        @Override
        public String toString() {
            return "TwoFactorCheck[step=" + step + ", consumedRecovery=" + consumedRecovery + "]";
        }
    }

    /** Accounts with two-factor authentication enabled must also present a valid, non-replayed TOTP or one-time recovery code. */
    private TwoFactorCheck requireTwoFactorCode(User user, String code) {
        if (!Boolean.TRUE.equals(user.getTwoFactorEnabled()) || user.getTwoFactorSecret() == null) {
            return TwoFactorCheck.NOT_REQUIRED;
        }
        if (code == null || code.isBlank()) {
            throw new TwoFactorRequiredException();
        }
        String trimmed = code.trim();
        var matched = totpService.matchingStep(user.getTwoFactorSecret(), trimmed, user.getLastTotpStep());
        if (matched.isPresent()) {
            return new TwoFactorCheck(matched.getAsLong(), false, null);
        }
        var recovery = totpService.consumeRecoveryCode(user.getTwoFactorRecoveryCodes(), trimmed);
        if (recovery.isPresent()) {
            return new TwoFactorCheck(null, true, recovery.get().isEmpty() ? null : recovery.get());
        }
        events.record(user.getId(), AccountEventType.SIGN_IN_REFUSED, "TWO_FACTOR");
        throw new ResourceNotFoundException("Invalid email or password");
    }

    /**
     * Opens an account and its workspace; registering twice at once, the second is told the account exists. The password
     * is hashed before, and the confirmation link sent after, the transaction saving them: no connection is held meanwhile.
     */
    @RetriedOnRace
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public LoginResponse register(RegisterRequest request) {
        log.debug("Attempting registration");
        record Registered(User user, Long freelanceId, AccountEmailService.Pending link, String token) {

            @Override
            public String toString() {
                return "Registered[freelanceId=" + freelanceId + "]";
            }
        }
        String passwordHash = passwordEncoder.encode(request.getPassword());
        Registered registered = transactions.write(() -> {
            // An address is kept in lower case, and is the same account whatever its case.
            String email = request.getEmail().strip().toLowerCase(Locale.ROOT);
            if (userRepository.findByEmail(email).isPresent() || userRepository.existsByEmailIgnoreCase(email)) {
                throw new AccountAlreadyExistsException("User with this email already exists");
            }
            User user = new User();
            user.setFirstName(request.getFirstName());
            user.setLastName(request.getLastName());
            user.setEmail(email);
            user.setPasswordHash(passwordHash);
            user.applyNewAccountDefaults();
            user = userRepository.save(user);
            Freelance freelance = ensureFreelanceProfile(user);
            // In production the address is confirmed first: the link signs in, nothing opens before.
            if (accountEmails.verificationRequired()) {
                return new Registered(user, freelance.getId(), accountEmails.requireVerification(user), null);
            }
            return new Registered(user, freelance.getId(), null, sessions.open(user, SignInMethod.REGISTRATION));
        });
        if (registered.link() != null) {
            accountEmails.deliver(registered.link());
            return AccountEmailService.awaitingVerification();
        }
        sessions.recordSignedIn(registered.user().getId(), SignInMethod.REGISTRATION);
        log.debug("Registration successful for user ID: {}", registered.user().getId());
        return toLoginResponse(registered.user(), registered.freelanceId(), registered.token());
    }

    /** Signs in through the email confirmation link. */
    @RetriedOnRace
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public LoginResponse verifyEmail(String token) {
        AccountEmailService.Verified verified = accountEmails.verify(token);
        return transactions.write(() -> {
            User user = userRepository.findById(verified.userId()).orElseThrow(() -> new ResourceNotFoundException("User not found"));
            return toLoginResponse(user, ensureFreelanceProfile(user).getId(), verified.session());
        });
    }

    /** Signs in with the new password set from the reset link, unless 2FA requires a full sign-in. */
    @RetriedOnRace
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public LoginResponse resetPassword(String token, String password) {
        User user = accountEmails.reset(token, password);
        if (user.getDeletedAt() != null || !user.isActive() ||
                (Boolean.TRUE.equals(user.getTwoFactorEnabled()) && user.getTwoFactorSecret() != null)) {
            return new LoginResponse();
        }
        LoginResponse response = transactions.write(() -> toLoginResponse(user, ensureFreelanceProfile(user).getId(),
            sessions.open(user, SignInMethod.EMAIL_LINK)));
        sessions.recordSignedIn(user.getId(), SignInMethod.EMAIL_LINK);
        return response;
    }

    /** An account on hold is restored when asked, and otherwise told it is on hold, with the day it goes. */
    private boolean offHold(User user, Boolean restore) {
        if (user.getDeletedAt() == null) {
            return false;
        }
        if (!Boolean.TRUE.equals(restore)) {
            throw new AccountOnHoldException(AccountDeletionService.purgeOn(user));
        }
        deletion.restore(user);
        return true;
    }

    /**
     * Signs in with the Keycloak identity, its account and workspace created at the first sign-in: once more when another
     * request (a second tab, the app exchanging the identity on each load) created them at the same moment.
     */
    @RetriedOnRace
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public LoginResponse loginWithKeycloak(String accessToken, Boolean restore) {
        if (accessToken == null || accessToken.isBlank()) {
            throw new BadCredentialsException("Keycloak access token is missing");
        }

        Jwt identity = keycloakJwtDecoder.decode(accessToken);
        String email = identity.getClaimAsString("email");
        String username = identity.getClaimAsString("preferred_username");
        Boolean emailVerified = identity.getClaimAsBoolean("email_verified");
        if (email == null || email.isBlank() || username == null || username.isBlank() ||
                !Boolean.TRUE.equals(emailVerified)) {
            throw new BadCredentialsException("Keycloak identity is incomplete or unverified");
        }

        String normalizedEmail = email.toLowerCase(Locale.ROOT);
        boolean exists = transactions.read(() -> AccountLookup.byTypedEmail(userRepository, normalizedEmail).isPresent());
        String initialPasswordHash = exists ? null : passwordEncoder.encode(UUID.randomUUID().toString());
        Long currentSessionId = SecurityUtils.getCurrentSessionId();
        record KeycloakOutcome(LoginResponse response, Long userId, Long restoredUserId) {
        }
        KeycloakOutcome outcome = transactions.write(() -> {
            // The account of the address whatever its case, one registered with capitals included; else a new one.
            User user = AccountLookup.byTypedEmail(userRepository, normalizedEmail).orElseGet(() -> {
                User created = new User();
                String givenName = identity.getClaimAsString("given_name");
                String familyName = identity.getClaimAsString("family_name");
                created.setFirstName(valueOrFallback(givenName, username));
                created.setLastName(valueOrFallback(familyName, "User"));
                created.setEmail(normalizedEmail);
                created.setPasswordHash(initialPasswordHash != null ? initialPasswordHash :
                    passwordEncoder.encode(UUID.randomUUID().toString()));
                created.applyNewAccountDefaults();
                return userRepository.save(created);
            });
            if (!user.isActive() && !deletion.restorable(user)) {
                throw new BadCredentialsException("Invalid account");
            }
            if (Boolean.TRUE.equals(user.getTwoFactorEnabled()) && user.getTwoFactorSecret() != null && !hasMfaAssertion(identity)) {
                throw new TwoFactorRequiredException();
            }
            boolean restored = offHold(user, restore);

            Freelance freelance = ensureFreelanceProfile(user);
            // The app exchanges the Keycloak identity on every load: the session its token belongs to goes on.
            String token = sessions.resumeOrOpen(user, SignInMethod.KEYCLOAK, currentSessionId);
            return new KeycloakOutcome(toLoginResponse(user, freelance.getId(), token), user.getId(), restored ? user.getId() : null);
        });
        if (outcome.restoredUserId() != null) {
            deletion.recordRestored(outcome.restoredUserId());
        }
        if (currentSessionId == null) {
            sessions.recordSignedIn(outcome.userId(), SignInMethod.KEYCLOAK);
        }
        return outcome.response();
    }

    /** Whether the Keycloak token asserts multi-factor authentication via its standard {@code amr} or {@code acr} claims. */
    private static boolean hasMfaAssertion(Jwt identity) {
        var amr = identity.getClaimAsStringList("amr");
        if (amr != null && amr.stream().anyMatch(method ->
                "mfa".equalsIgnoreCase(method) || "otp".equalsIgnoreCase(method) ||
                "hwk".equalsIgnoreCase(method) || "swk".equalsIgnoreCase(method))) {
            return true;
        }
        String acr = identity.getClaimAsString("acr");
        if (acr != null) {
            String lower = acr.toLowerCase(Locale.ROOT);
            return lower.contains("mfa") || lower.contains("2fa") || lower.contains("aal2") || lower.contains("loa-2");
        }
        return false;
    }

    private static String valueOrFallback(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private Freelance ensureFreelanceProfile(User user) {
        return freelanceRepository.findByEmail(user.getEmail()).orElseGet(() -> {
            Freelance created = new Freelance();
            created.setFirstName(user.getFirstName());
            created.setLastName(user.getLastName());
            created.setEmail(user.getEmail());
            created.setStatus(EmploymentStatus.FREELANCE);
            Freelance saved = freelanceRepository.save(created);
            jobBoardSources.seed(saved.getId());
            return saved;
        });
    }

    private static LoginResponse toLoginResponse(User user, Long freelanceId, String token) {
        LoginResponse response = new LoginResponse();
        response.setToken(token);

        LoginResponse.UserInfo userInfo = new LoginResponse.UserInfo();
        // The web application has historically used user.id as its freelance
        // profile identifier. Keep that public contract and expose the
        // authentication-account identifier separately.
        userInfo.setId(freelanceId);
        userInfo.setAccountId(user.getId());
        userInfo.setEmail(user.getEmail());
        userInfo.setFirstName(user.getFirstName());
        userInfo.setLastName(user.getLastName());
        userInfo.setOnboardingPending(user.getOnboardingPending());
        response.setUser(userInfo);
        return response;
    }
}
