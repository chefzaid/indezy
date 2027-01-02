package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.PasswordChangeRequestDto;
import dev.swirlit.indezy.dto.PublicProfileSettingsDto;
import dev.swirlit.indezy.dto.TwoFactorCodeRequest;
import dev.swirlit.indezy.dto.TwoFactorSetupDto;
import dev.swirlit.indezy.dto.UserDto;
import dev.swirlit.indezy.dto.UserNotificationSettingsDto;
import dev.swirlit.indezy.dto.UserPreferencesDto;
import dev.swirlit.indezy.dto.UserSecuritySettingsDto;
import dev.swirlit.indezy.dto.WorkspaceImportReport;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.AccountEventService;
import dev.swirlit.indezy.service.AccountRequestLimiter;
import dev.swirlit.indezy.service.AccountSessionService;
import dev.swirlit.indezy.service.ApiTokenService;
import dev.swirlit.indezy.service.EmailUnsubscribeService;
import dev.swirlit.indezy.service.FeatureFlagService;
import dev.swirlit.indezy.service.PublicProfileService;
import dev.swirlit.indezy.service.UserDataExportService;
import dev.swirlit.indezy.service.UserService;
import dev.swirlit.indezy.service.WeeklyDigestService;
import dev.swirlit.indezy.service.WorkspaceImportService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserControllerTest {

    private final UserService userService = mock(UserService.class);
    private final UserDataExportService exportService = mock(UserDataExportService.class);
    private final WorkspaceImportService importService = mock(WorkspaceImportService.class);
    private final PublicProfileService publicProfileService = mock(PublicProfileService.class);
    private final AdminService adminService = mock(AdminService.class);
    private final AccountEventService accountEvents = mock(AccountEventService.class);
    private final AccountSessionService accountSessions = mock(AccountSessionService.class);
    private final FeatureFlagService featureFlagService = mock(FeatureFlagService.class);
    private final AccessGuard accessGuard = mock(AccessGuard.class);
    private final UserController controller = new UserController(userService, exportService, importService,
        publicProfileService, adminService, accountEvents, accountSessions, featureFlagService, accessGuard);

    @BeforeEach
    void authenticate() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(7L, null, List.of()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void delegatesProfileAvatarOnboardingCapabilitiesPreferencesNotificationsAndExport() throws Exception {
        UserDto user = new UserDto();
        when(userService.getUserProfile(7L)).thenReturn(user);
        when(userService.updateUserProfile(7L, user)).thenReturn(user);
        assertThat(controller.getUserProfile()).isSameAs(user);
        assertThat(controller.updateUserProfile(user)).isSameAs(user);

        MultipartFile file = new MockMultipartFile("file", "a.png", "image/png", new byte[] {1});
        when(userService.uploadAvatar(7L, file, null)).thenReturn("data:image/png;base64,AQ==");
        assertThat(controller.uploadAvatar(file, null).getStatusCode()).isEqualTo(HttpStatus.OK);
        when(userService.uploadAvatar(7L, file, null)).thenThrow(new IOException("disk"));
        assertThat(controller.uploadAvatar(file, null).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        assertThat(controller.completeOnboarding(null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(userService).completeOnboarding(7L);
        assertThat(controller.completeOnboarding(4L).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(userService).completeOnboarding(7L, 4L);

        when(adminService.isAdmin(7L)).thenReturn(true);
        when(featureFlagService.all()).thenReturn(Map.of());
        assertThat(controller.capabilities().admin()).isTrue();

        PublicProfileSettingsDto pub = new PublicProfileSettingsDto(true, "alice");
        when(publicProfileService.settings(7L)).thenReturn(pub);
        when(publicProfileService.update(7L, pub)).thenReturn(pub);
        assertThat(controller.getPublicProfile()).isSameAs(pub);
        assertThat(controller.updatePublicProfile(pub)).isSameAs(pub);

        UserPreferencesDto prefs = new UserPreferencesDto();
        when(userService.getUserPreferences(7L)).thenReturn(prefs);
        when(userService.updateUserPreferences(7L, prefs)).thenReturn(prefs);
        assertThat(controller.getUserPreferences()).isSameAs(prefs);
        assertThat(controller.updateUserPreferences(prefs)).isSameAs(prefs);

        UserNotificationSettingsDto notifs = new UserNotificationSettingsDto();
        when(userService.getNotificationSettings(7L)).thenReturn(notifs);
        when(userService.updateNotificationSettings(7L, notifs)).thenReturn(notifs);
        assertThat(controller.getNotificationSettings()).isSameAs(notifs);
        assertThat(controller.updateNotificationSettings(notifs)).isSameAs(notifs);

        // Optional email dependencies unset -> safe no-ops; wired -> delegated
        controller.sendTestDigest();
        assertThat(controller.unsubscribeAllEmails(null)).isSameAs(notifs);
        WeeklyDigestService digest = mock(WeeklyDigestService.class);
        EmailUnsubscribeService unsub = mock(EmailUnsubscribeService.class);
        controller.setEmailDependencies(digest, unsub);
        controller.sendTestDigest();
        controller.unsubscribeAllEmails(null);
        verify(digest).sendTest(7L);
        verify(unsub).unsubscribeAll(7L, null);

        when(accessGuard.currentFreelanceId()).thenReturn(Optional.of(10L));
        when(exportService.exportUserData(7L, 10L)).thenReturn("{}".getBytes(StandardCharsets.UTF_8));
        ResponseEntity<byte[]> exported = controller.exportUserData();
        assertThat(exported.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(accountEvents).record(7L, AccountEventType.DATA_EXPORTED, null);
    }

    @Test
    void handlesPasswordChangeTwoFactorRateLimitAndImportValidation() throws Exception {
        PasswordChangeRequestDto pwd = new PasswordChangeRequestDto();
        when(userService.changePassword(7L, pwd)).thenReturn(false);
        assertThat(controller.changePassword(pwd)).isFalse();
        verify(accountEvents, never()).record(eq(7L), eq(AccountEventType.PASSWORD_CHANGED), any());

        when(userService.changePassword(7L, pwd)).thenReturn(true);
        assertThat(controller.changePassword(pwd)).isTrue();
        verify(accountEvents).record(7L, AccountEventType.PASSWORD_CHANGED, null);

        TwoFactorCodeRequest code = new TwoFactorCodeRequest();
        code.setCode("123456");

        // Before limiter & storage quota are wired: 2FA verify skips limiter and storage returns zero default
        when(userService.verifyTwoFactor(7L, "123456", null)).thenReturn(false);
        assertThat(controller.verifyTwoFactor(code)).isFalse();
        when(accessGuard.currentFreelanceId()).thenReturn(Optional.of(10L));
        assertThat(controller.getStorageUsage().usedBytes()).isZero();

        dev.swirlit.indezy.service.UserStorageQuotaService quota = mock(dev.swirlit.indezy.service.UserStorageQuotaService.class);
        dev.swirlit.indezy.dto.StorageUsageDto usage = new dev.swirlit.indezy.dto.StorageUsageDto(
            100L, 1000L, 900L, 10.0, new dev.swirlit.indezy.dto.StorageUsageDto.Breakdown(100L, 0L, 0L, 0L, 0L, 0L, 0L));
        when(quota.usage(10L, 7L)).thenReturn(usage);
        controller.setStorageQuotaService(quota);
        assertThat(controller.getStorageUsage()).isSameAs(usage);

        AccountRequestLimiter limiter = mock(AccountRequestLimiter.class);
        ApiTokenService apiTokens = mock(ApiTokenService.class);
        controller.setSecurityDependencies(limiter, apiTokens);
        when(limiter.allow("password:7")).thenReturn(false);
        assertThatThrownBy(() -> controller.changePassword(pwd)).isInstanceOf(TooManyRequestsException.class);
        when(limiter.allow("password:7")).thenReturn(true);
        assertThat(controller.changePassword(pwd)).isTrue();
        verify(apiTokens).revokeAll(7L);

        when(userService.getSecuritySettings(7L)).thenReturn(new UserSecuritySettingsDto());
        when(userService.enableTwoFactor(7L, null)).thenReturn(new TwoFactorSetupDto());
        assertThat(controller.getSecuritySettings()).isNotNull();

        when(limiter.allow("2fa:7")).thenReturn(false);
        assertThatThrownBy(() -> controller.enableTwoFactor(null)).isInstanceOf(TooManyRequestsException.class);
        assertThatThrownBy(() -> controller.verifyTwoFactor(code)).isInstanceOf(TooManyRequestsException.class);

        when(limiter.allow("2fa:7")).thenReturn(true);
        assertThat(controller.enableTwoFactor(null)).isNotNull();
        when(userService.verifyTwoFactor(7L, "123456", null)).thenReturn(false, true);
        assertThat(controller.verifyTwoFactor(code)).isFalse();
        assertThat(controller.verifyTwoFactor(code)).isTrue();
        verify(accountEvents).record(7L, AccountEventType.TWO_FACTOR_ENABLED, null);

        when(userService.disableTwoFactor(7L, "123456", null)).thenReturn(false, true);
        assertThat(controller.disableTwoFactor(code)).isFalse();
        assertThat(controller.disableTwoFactor(code)).isTrue();
        verify(accountEvents).record(7L, AccountEventType.TWO_FACTOR_DISABLED, null);

        // Import preview/apply validation: null, empty, oversized, missing workspace, valid
        MultipartFile empty = new MockMultipartFile("file", "e.json", "application/json", new byte[0]);
        MultipartFile oversized = mock(MultipartFile.class);
        when(oversized.isEmpty()).thenReturn(false);
        when(oversized.getSize()).thenReturn((long) WorkspaceImportService.MAX_BYTES + 1L);
        assertThatThrownBy(() -> controller.previewImport(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.previewImport(empty)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.previewImport(oversized)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.importData(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.importData(empty)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.importData(oversized)).isInstanceOf(IllegalArgumentException.class);

        MultipartFile valid = new MockMultipartFile("file", "exp.json", "application/json", "{}".getBytes(StandardCharsets.UTF_8));
        when(accessGuard.currentFreelanceId()).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller.previewImport(valid)).isInstanceOf(AccessDeniedException.class);

        when(accessGuard.currentFreelanceId()).thenReturn(Optional.of(10L));
        WorkspaceImportReport report = new WorkspaceImportReport(false, List.of());
        when(importService.preview(eq(10L), any())).thenReturn(report);
        when(importService.apply(eq(10L), any())).thenReturn(report);
        assertThat(controller.previewImport(valid)).isSameAs(report);
        assertThat(controller.importData(valid)).isSameAs(report);
        verify(accountEvents).record(7L, AccountEventType.DATA_IMPORTED, null);
    }
}
