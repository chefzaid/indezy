package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.LoginRequest;
import dev.swirlit.indezy.dto.LoginResponse;
import dev.swirlit.indezy.dto.RegisterRequest;
import dev.swirlit.indezy.exception.AccountOnHoldException;
import dev.swirlit.indezy.exception.EmailUnverifiedException;
import dev.swirlit.indezy.exception.AccountAlreadyExistsException;
import dev.swirlit.indezy.exception.ExceptionLogDetails;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.TwoFactorRequiredException;
import dev.swirlit.indezy.service.AccountEmailService;
import dev.swirlit.indezy.service.AccountRequestLimiter;
import dev.swirlit.indezy.util.ClientAddress;
import jakarta.servlet.http.HttpServletRequest;
import dev.swirlit.indezy.service.AuthService;
import dev.swirlit.indezy.validation.PasswordMaxBytes;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import dev.swirlit.indezy.service.LoginAttemptService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.web.bind.annotation.*;

/**
 * Login, registration and Keycloak SSO. The email and any other request value are personal data and are never logged:
 * rejected requests (wrong credentials, a locked account, an existing account) are client errors logged at WARN without
 * a stack trace, and only unexpected faults are logged at ERROR with their stack trace.
 */
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
@Slf4j
@org.springframework.validation.annotation.Validated
@Tag(name = "Authentication", description = "Authentication and user registration operations")
public class AuthController {

    private final AuthService authService;
    private final LoginAttemptService loginAttemptService;
    private final AccountEmailService accountEmails;
    private final AccountRequestLimiter limiter;
    private final dev.swirlit.indezy.service.FailedLoginLimiter failedLogins;

    @PostMapping("/login")
    @Operation(summary = "User login", description = "Authenticate user and return JWT token")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        log.debug("POST /auth/login - Login attempt");
        String address = ClientAddress.of(http);
        if (failedLogins.blocked(address)) {
            log.warn("Login blocked: too many failed sign-ins from one address");
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        if (loginAttemptService.isBlocked(request.getEmail())) {
            log.warn("Login blocked after too many failed attempts");
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        try {
            LoginResponse response = authService.login(request);
            loginAttemptService.loginSucceeded(request.getEmail());
            return ResponseEntity.ok(response);
        } catch (AccountOnHoldException e) {
            // The credentials were right: the account waits for its deletion, and signing in with restore takes it back.
            loginAttemptService.loginSucceeded(request.getEmail());
            return ResponseEntity.status(HttpStatus.CONFLICT).body(onHold(e));
        } catch (EmailUnverifiedException e) {
            // The credentials were right: the account first confirms its email, through the link sent (or sent again).
            loginAttemptService.loginSucceeded(request.getEmail());
            LoginResponse unverified = new LoginResponse();
            unverified.setEmailVerificationRequired(true);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(unverified);
        } catch (TwoFactorRequiredException e) {
            // Not a failed attempt: the password was right, the client must now ask for the code.
            LoginResponse challenge = new LoginResponse();
            challenge.setTwoFactorRequired(true);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(challenge);
        } catch (ResourceNotFoundException | AuthenticationException e) {
            // AuthService reports an unknown email, a wrong password and a wrong two-factor code alike.
            loginAttemptService.loginFailed(request.getEmail());
            failedLogins.failed(address);
            log.warn("Login rejected: invalid credentials");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        } catch (RuntimeException e) {
            // Infrastructure faults (e.g. database outage) must neither masquerade as bad credentials nor lock out the user.
            logFailure("Login", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    @PostMapping("/register")
    @Operation(summary = "User registration", description = "Register new user and return JWT token")
    public ResponseEntity<LoginResponse> register(@Valid @RequestBody RegisterRequest request, HttpServletRequest http) {
        log.debug("POST /auth/register - Registration attempt");
        if (!limiter.allow(ClientAddress.of(http))) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        try {
            LoginResponse response = authService.register(request);
            return ResponseEntity.ok(response);
        } catch (AccountAlreadyExistsException e) {
            log.warn("Registration rejected: an account already exists for this email");
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (DataIntegrityViolationException e) {
            // Concurrent registration for the same email hits the unique constraint; log constraint only and answer 409.
            logFailure("Registration", e);
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (IllegalArgumentException e) {
            // Invalid input that validation missed (it rejects a password over BCrypt's 72 bytes) is not an existing
            // account, so 400; its message may quote the input, so only its origin is logged.
            log.warn("Registration rejected at {}", ExceptionLogDetails.originOf(e));
            return ResponseEntity.badRequest().build();
        } catch (RuntimeException e) {
            logFailure("Registration", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    /** A confirmation or reset link's secret. */
    public record LinkRequest(@NotBlank @Size(max = 100) String token) {

        @Override
        public String toString() {
            return "LinkRequest[]";
        }
    }

    /** An address to send a link to. */
    public record EmailRequest(@NotBlank @Size(max = 254) String email) {

        @Override
        public String toString() {
            return "EmailRequest[]";
        }
    }

    /** The reset link's secret and the new password. */
    public record ResetRequest(@NotBlank @Size(max = 100) String token,
                               @NotBlank @Size(min = 8, message = "Password must be at least 8 characters long") @PasswordMaxBytes String password) {

        @Override
        public String toString() {
            return "ResetRequest[]";
        }
    }

    @PostMapping("/verify-email")
    @Operation(summary = "Confirm the email of an account registered with a password, and sign in")
    public ResponseEntity<LoginResponse> verifyEmail(@Valid @RequestBody LinkRequest request, HttpServletRequest http) {
        if (!limiter.allow(ClientAddress.of(http))) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        return ResponseEntity.ok(authService.verifyEmail(request.token()));
    }

    @PostMapping("/verify-email/resend")
    @Operation(summary = "Send the email confirmation link again", description = "Answers the same whether the address has an account or not")
    public ResponseEntity<Void> resendVerification(@Valid @RequestBody EmailRequest request, HttpServletRequest http) {
        if (!limiter.allow(ClientAddress.of(http))) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        accountEmails.resendVerification(request.email());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password/forgot")
    @Operation(summary = "Send a link to set a new password", description = "Answers the same whether the address has an account or not")
    public ResponseEntity<Void> forgotPassword(@Valid @RequestBody EmailRequest request, HttpServletRequest http) {
        if (!limiter.allow(ClientAddress.of(http))) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        accountEmails.requestReset(request.email());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password/reset")
    @Operation(summary = "Set a new password from the reset link, and sign in", description = "Every other session of the account ends")
    public ResponseEntity<LoginResponse> resetPassword(@Valid @RequestBody ResetRequest request, HttpServletRequest http) {
        if (!limiter.allow(ClientAddress.of(http))) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        return ResponseEntity.ok(authService.resetPassword(request.token(), request.password()));
    }

    @GetMapping("/sso")
    @Operation(summary = "Keycloak SSO", description = "Exchange the ingress-validated Keycloak identity for an Indezy session")
    public ResponseEntity<LoginResponse> sso(
            @RequestHeader(value = "X-Auth-Request-Access-Token", required = false) @Size(max = 8192) String accessToken) {
        return exchangeSso(accessToken, false);
    }

    @PostMapping("/sso/restore")
    @Operation(summary = "Restore on-hold account via Keycloak SSO", description = "State-changing restore requires POST and a custom X-Requested-With header")
    public ResponseEntity<LoginResponse> restoreSso(
            @RequestHeader(value = "X-Auth-Request-Access-Token", required = false) @Size(max = 8192) String accessToken,
            @RequestHeader(value = "X-Requested-With", required = false) @Size(max = 100) String requestedWith) {
        if (requestedWith == null || requestedWith.isBlank()) {
            log.warn("Keycloak SSO restore rejected: missing X-Requested-With header");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        return exchangeSso(accessToken, true);
    }

    private ResponseEntity<LoginResponse> exchangeSso(String accessToken, boolean restore) {
        try {
            return ResponseEntity.ok(authService.loginWithKeycloak(accessToken, restore));
        } catch (AccountOnHoldException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(onHold(e));
        } catch (TwoFactorRequiredException e) {
            LoginResponse challenge = new LoginResponse();
            challenge.setTwoFactorRequired(true);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(challenge);
        } catch (AuthenticationException | BadJwtException exception) {
            // Fixed text or a token validation error (expired, wrong issuer or audience), never a claim value.
            log.warn("Keycloak SSO exchange rejected: {}", exception.getMessage());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        } catch (DataIntegrityViolationException exception) {
            logFailure("Keycloak SSO exchange", exception);
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (RuntimeException exception) {
            logFailure("Keycloak SSO exchange", exception);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    private static LoginResponse onHold(AccountOnHoldException e) {
        LoginResponse response = new LoginResponse();
        response.setAccountOnHold(true);
        response.setPurgeOn(e.getPurgeOn());
        return response;
    }

    /**
     * A database constraint error (two requests creating the same account at once, a name too long for its column) is
     * logged at WARN with its constraint and SQL state but without its message, which quotes the stored values, the
     * email included. Any other fault is unexpected and keeps its stack trace at ERROR.
     */
    private static void logFailure(String operation, RuntimeException exception) {
        if (exception instanceof DataIntegrityViolationException violation) {
            log.warn("{} rejected by a database constraint: {}", operation, ExceptionLogDetails.describe(violation));
        } else {
            log.error("{} failed with an unexpected error", operation, exception);
        }
    }
}
