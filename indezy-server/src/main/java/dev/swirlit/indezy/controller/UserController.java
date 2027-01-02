package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.*;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.AccountEventService;
import dev.swirlit.indezy.service.AccountRequestLimiter;
import dev.swirlit.indezy.service.AccountSessionService;
import dev.swirlit.indezy.service.ApiTokenService;
import dev.swirlit.indezy.service.UserDataExportService;
import dev.swirlit.indezy.service.FeatureFlagService;
import dev.swirlit.indezy.service.PublicProfileService;
import dev.swirlit.indezy.service.UserService;
import dev.swirlit.indezy.service.WorkspaceImportService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;

/** The signed-in account: profile, preferences, notifications, security and data export. */
@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "User Management", description = "Profile, preferences and security of the signed-in account")
public class UserController {

    private final UserService userService;
    private final UserDataExportService userDataExportService;
    private final WorkspaceImportService workspaceImportService;
    private final PublicProfileService publicProfileService;
    private final AdminService adminService;
    private final AccountEventService accountEvents;
    private final AccountSessionService accountSessions;
    private final FeatureFlagService featureFlagService;
    private final AccessGuard accessGuard;
    private AccountRequestLimiter requestLimiter;
    private ApiTokenService apiTokens;
    private dev.swirlit.indezy.service.WeeklyDigestService weeklyDigestService;
    private dev.swirlit.indezy.service.EmailUnsubscribeService emailUnsubscribeService;
    private dev.swirlit.indezy.service.UserStorageQuotaService storageQuotaService;

    @Autowired(required = false)
    void setSecurityDependencies(AccountRequestLimiter limiter, ApiTokenService tokenService) {
        this.requestLimiter = limiter;
        this.apiTokens = tokenService;
    }

    @Autowired(required = false)
    void setEmailDependencies(dev.swirlit.indezy.service.WeeklyDigestService digestService,
                              dev.swirlit.indezy.service.EmailUnsubscribeService unsubscribeService) {
        this.weeklyDigestService = digestService;
        this.emailUnsubscribeService = unsubscribeService;
    }

    @Autowired(required = false)
    void setStorageQuotaService(dev.swirlit.indezy.service.UserStorageQuotaService quotaService) {
        this.storageQuotaService = quotaService;
    }

    @Operation(summary = "Get the profile")
    @GetMapping("/profile")
    public UserDto getUserProfile() {
        return userService.getUserProfile(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "Update the profile")
    @PutMapping("/profile")
    public UserDto updateUserProfile(@Valid @RequestBody UserDto userDto) {
        return userService.updateUserProfile(SecurityUtils.getCurrentUserId(), userDto);
    }

    @Operation(summary = "Upload an avatar", description = "Stored as a data URL (PNG, JPEG, WebP or GIF, 512 KB max)")
    @PostMapping("/avatar")
    public ResponseEntity<String> uploadAvatar(@RequestParam("file") MultipartFile file,
                                               @RequestParam(required = false) Long version) {
        try {
            return ResponseEntity.ok(userService.uploadAvatar(SecurityUtils.getCurrentUserId(), file, version));
        } catch (IOException e) {
            log.error("Error uploading avatar", e);
            return ResponseEntity.badRequest().body("Error uploading file");
        }
    }

    @Operation(summary = "Change the password",
        description = "400 when the new password is under 8 characters or over 72 bytes, the confirmation differs, or the current password is wrong")
    @PostMapping("/change-password")
    public boolean changePassword(@Valid @RequestBody PasswordChangeRequestDto request) {
        Long userId = SecurityUtils.getCurrentUserId();
        AccountRequestLimiter limiter = this.requestLimiter;
        if (limiter != null && !limiter.allow("password:" + userId)) {
            throw new TooManyRequestsException("Too many password change attempts: try again later", Duration.ofMinutes(15));
        }
        boolean changed = userService.changePassword(userId, request);
        if (changed) {
            // Whoever knew the old password is signed out everywhere else and API tokens are revoked.
            accountEvents.record(userId, AccountEventType.PASSWORD_CHANGED, null);
            accountSessions.endOthers(userId, SecurityUtils.getCurrentSessionId());
            ApiTokenService tokenService = this.apiTokens;
            if (tokenService != null) {
                tokenService.revokeAll(userId);
            }
        }
        return changed;
    }

    @Operation(summary = "Finish or skip the welcome steps of a new account")
    @PostMapping("/onboarding/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> completeOnboarding(@RequestParam(required = false) Long version) {
        if (version != null) {
            userService.completeOnboarding(SecurityUtils.getCurrentUserId(), version);
        } else {
            userService.completeOnboarding(SecurityUtils.getCurrentUserId());
        }
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "What the account may open: the admin console, and which features are on")
    @GetMapping("/capabilities")
    public AdminDtos.Capabilities capabilities() {
        return new AdminDtos.Capabilities(adminService.isAdmin(SecurityUtils.getCurrentUserId()), featureFlagService.all());
    }

    @Operation(summary = "Whether the public profile is shown, and its address name")
    @GetMapping("/public-profile")
    public PublicProfileSettingsDto getPublicProfile() {
        return publicProfileService.settings(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "Show or hide the public profile and choose its address name",
        description = "400 without an address when showing it, 409 for an address another account took")
    @PutMapping("/public-profile")
    public PublicProfileSettingsDto updatePublicProfile(@Valid @RequestBody PublicProfileSettingsDto settings) {
        return publicProfileService.update(SecurityUtils.getCurrentUserId(), settings);
    }

    @Operation(summary = "Get the preferences")
    @GetMapping("/preferences")
    public UserPreferencesDto getUserPreferences() {
        return userService.getUserPreferences(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "Update the preferences")
    @PutMapping("/preferences")
    public UserPreferencesDto updateUserPreferences(@Valid @RequestBody UserPreferencesDto preferencesDto) {
        return userService.updateUserPreferences(SecurityUtils.getCurrentUserId(), preferencesDto);
    }

    @Operation(summary = "Get the notification settings")
    @GetMapping("/notifications")
    public UserNotificationSettingsDto getNotificationSettings() {
        return userService.getNotificationSettings(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "Update the notification settings")
    @PutMapping("/notifications")
    public UserNotificationSettingsDto updateNotificationSettings(
            @Valid @RequestBody UserNotificationSettingsDto settingsDto) {
        return userService.updateNotificationSettings(SecurityUtils.getCurrentUserId(), settingsDto);
    }

    @Operation(summary = "Send a test weekly digest email immediately")
    @PostMapping("/notifications/test-digest")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void sendTestDigest() throws InterruptedException {
        Long userId = SecurityUtils.getCurrentUserId();
        if (requestLimiter != null && !requestLimiter.allow("test-digest:" + userId)) {
            throw new TooManyRequestsException("Too many test digest requests: try again later", Duration.ofMinutes(15));
        }
        if (weeklyDigestService != null) {
            weeklyDigestService.sendTest(userId);
        }
    }

    @Operation(summary = "Unsubscribe from all non-transactional emails (digest, alerts, network messages & notices)")
    @PostMapping("/notifications/unsubscribe-all")
    public UserNotificationSettingsDto unsubscribeAllEmails(@RequestParam(required = false) Long version) {
        Long userId = SecurityUtils.getCurrentUserId();
        if (emailUnsubscribeService != null) {
            emailUnsubscribeService.unsubscribeAll(userId, version);
        }
        return userService.getNotificationSettings(userId);
    }

    @Operation(summary = "Get the security settings")
    @GetMapping("/security")
    public UserSecuritySettingsDto getSecuritySettings() {
        return userService.getSecuritySettings(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "Start two-factor setup", description = "Returns the TOTP secret and QR code URI")
    @PostMapping("/security/2fa/enable")
    public TwoFactorSetupDto enableTwoFactor(@RequestParam(required = false) Long version) {
        Long userId = SecurityUtils.getCurrentUserId();
        limitTwoFactorAttempts(userId);
        return userService.enableTwoFactor(userId, version);
    }

    @Operation(summary = "Verify a TOTP code and activate two-factor authentication",
        description = "false when the code is wrong; 400 when it is missing")
    @PostMapping("/security/2fa/verify")
    public boolean verifyTwoFactor(@Valid @RequestBody TwoFactorCodeRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        limitTwoFactorAttempts(userId);
        boolean enabled = userService.verifyTwoFactor(userId, request.getCode(), request.getVersion());
        if (enabled) {
            accountEvents.record(userId, AccountEventType.TWO_FACTOR_ENABLED, null);
        }
        return enabled;
    }

    @Operation(summary = "Disable two-factor authentication", description = "400 when the code is missing or wrong")
    @PostMapping("/security/2fa/disable")
    public boolean disableTwoFactor(@Valid @RequestBody TwoFactorCodeRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        limitTwoFactorAttempts(userId);
        boolean disabled = userService.disableTwoFactor(userId, request.getCode(), request.getVersion());
        if (disabled) {
            accountEvents.record(userId, AccountEventType.TWO_FACTOR_DISABLED, null);
        }
        return disabled;
    }

    private void limitTwoFactorAttempts(Long userId) {
        AccountRequestLimiter limiter = this.requestLimiter;
        if (limiter != null && !limiter.allow("2fa:" + userId)) {
            throw new TooManyRequestsException("Too many verification attempts: try again later", Duration.ofMinutes(15));
        }
    }

    private dev.swirlit.indezy.media.MalwareScanner malwareScanner;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setMalwareScanner(dev.swirlit.indezy.media.MalwareScanner malwareScanner) {
        this.malwareScanner = malwareScanner;
    }

    @Operation(summary = "Preview the import of an account export into the workspace",
        description = "Lists each record as new, already there or invalid, writing nothing; 400 for a file that is not an export")
    @PostMapping(value = "/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public WorkspaceImportReport previewImport(@RequestParam("file") MultipartFile file) throws IOException {
        if (file == null || file.isEmpty() || file.getSize() > WorkspaceImportService.MAX_BYTES) {
            throw new IllegalArgumentException("An export file holds 20 MB at most");
        }
        byte[] bytes = file.getBytes();
        scanImportUpload(bytes);
        return workspaceImportService.preview(currentWorkspace(), bytes);
    }

    @Operation(summary = "Import an account export into the workspace",
        description = "Adds the new records and leaves those already there; the report says what was done")
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public WorkspaceImportReport importData(@RequestParam("file") MultipartFile file) throws IOException {
        if (file == null || file.isEmpty() || file.getSize() > WorkspaceImportService.MAX_BYTES) {
            throw new IllegalArgumentException("An export file holds 20 MB at most");
        }
        byte[] bytes = file.getBytes();
        scanImportUpload(bytes);
        WorkspaceImportReport report = workspaceImportService.apply(currentWorkspace(), bytes);
        accountEvents.record(SecurityUtils.getCurrentUserId(), AccountEventType.DATA_IMPORTED, null);
        return report;
    }

    private void scanImportUpload(byte[] bytes) {
        if (malwareScanner != null) {
            malwareScanner.scan(bytes).ifPresent(sig -> {
                throw new IllegalArgumentException(dev.swirlit.indezy.media.MalwareScanner.refusal(sig));
            });
        }
    }

    private Long currentWorkspace() {
        return accessGuard.currentFreelanceId().orElseThrow(() -> new AccessDeniedException("No workspace for this account"));
    }

    @Operation(summary = "Get the account and workspace storage usage against the per-user quota")
    @GetMapping("/storage")
    public StorageUsageDto getStorageUsage() {
        Long userId = SecurityUtils.getCurrentUserId();
        Long workspaceId = accessGuard.currentFreelanceId().orElse(null);
        dev.swirlit.indezy.service.UserStorageQuotaService quota = this.storageQuotaService;
        if (quota == null) {
            return new StorageUsageDto(0L, dev.swirlit.indezy.service.UserStorageQuotaService.DEFAULT_QUOTA_BYTES,
                dev.swirlit.indezy.service.UserStorageQuotaService.DEFAULT_QUOTA_BYTES, 0.0,
                new StorageUsageDto.Breakdown(0L, 0L, 0L, 0L, 0L, 0L, 0L));
        }
        return quota.usage(workspaceId, userId);
    }

    @Operation(summary = "Export every piece of data of the account as JSON")
    @GetMapping("/export")
    public ResponseEntity<byte[]> exportUserData() {
        // The account's workspace is found by its email, like every other resource: user and workspace ids differ.
        Long userId = SecurityUtils.getCurrentUserId();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
        headers.setContentDisposition(org.springframework.http.ContentDisposition.attachment().filename("user-data.json").build());
        headers.setCacheControl(org.springframework.http.CacheControl.noStore().cachePrivate());
        accountEvents.record(userId, AccountEventType.DATA_EXPORTED, null);
        return ResponseEntity.ok()
            .headers(headers)
            .body(userDataExportService.exportUserData(userId, accessGuard.currentFreelanceId().orElse(null)));
    }
}
