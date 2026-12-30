package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.service.AccountRequestLimiter;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.service.account.AccountDeletionService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.LocalDate;

@RestController
@RequestMapping("/users/me/deletion")
@RequiredArgsConstructor
@Tag(name = "Account deletion", description = "Delete one's own account, after 30 days on hold")
public class AccountDeletionController {

    private final AccountDeletionService deletion;
    private AccountRequestLimiter requestLimiter;

    @Autowired(required = false)
    void setRequestLimiter(AccountRequestLimiter requestLimiter) {
        this.requestLimiter = requestLimiter;
    }

    /** The account's email, plus current password (for password-signed-in accounts) and TOTP code (when 2FA is active). */
    public record Request(@NotBlank @Size(max = 255) String confirmation,
                          @Size(max = 200) String currentPassword,
                          @Size(max = 32) String totpCode) {

        public Request(String confirmation) {
            this(confirmation, null, null);
        }

        @Override
        public String toString() {
            return "Request[]";
        }
    }

    /** The day the account will be deleted for good, unless restored by signing in before then. */
    public record Hold(LocalDate purgeOn) {
    }

    @Operation(summary = "Delete one's own account: on hold at once, deleted for good after 30 days",
        description = "Ends every session; signing in within 30 days offers to restore it. 400 when confirmation, password, or 2FA code is invalid")
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Hold request(@Valid @RequestBody Request request) {
        Long userId = SecurityUtils.getCurrentUserId();
        AccountRequestLimiter limiter = this.requestLimiter;
        if (limiter != null && !limiter.allow("deletion:" + userId)) {
            throw new TooManyRequestsException("Too many deletion attempts: try again later", Duration.ofMinutes(15));
        }
        return new Hold(deletion.request(userId, SecurityUtils.getCurrentSessionId(),
            request.confirmation(), request.currentPassword(), request.totpCode()));
    }
}
