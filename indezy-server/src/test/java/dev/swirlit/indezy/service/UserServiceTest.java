package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.PasswordChangeRequestDto;
import dev.swirlit.indezy.dto.TwoFactorSetupDto;
import dev.swirlit.indezy.dto.UserDto;
import dev.swirlit.indezy.dto.UserNotificationSettingsDto;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.dto.UserPreferencesDto;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.UserMapper;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;


    @Mock
    private UserMapper userMapper;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Spy
    private TotpService totpService = new TotpService();

    @Mock
    private FreelanceRepository freelances;

    @Mock
    private ResendMailer mailer;

    @Spy
    private Transactions transactions = Transactions.inline();

    @InjectMocks
    private UserService userService;

    private User testUser;
    private UserDto testUserDto;

    @BeforeEach
    void setUp() {
        testUser = new User();
        testUser.setId(1L);
        testUser.setEmail("john.doe@example.com");
        testUser.setFirstName("John");
        testUser.setLastName("Doe");
        testUser.setPasswordHash("hashed");

        testUserDto = new UserDto();
        testUserDto.setId(1L);
        testUserDto.setEmail("john.doe@example.com");
        testUserDto.setFirstName("John");
        testUserDto.setLastName("Doe");
    }

    @Test
    void getUserProfile_WithExistingId_ShouldReturnUser() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(userMapper.toDto(testUser)).thenReturn(testUserDto);

        UserDto result = userService.getUserProfile(1L);

        assertThat(result.getEmail()).isEqualTo("john.doe@example.com");
    }

    @Test
    void editsTheWorkspacesAvailabilityWithTheProfile() {
        Freelance workspace = new Freelance();
        workspace.setAvailabilityDate(LocalDate.of(2026, 11, 2));
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(userRepository.saveAndFlush(testUser)).thenReturn(testUser);
        when(userMapper.toDto(testUser)).thenAnswer(invocation -> new UserDto());
        when(freelances.findByEmail("john.doe@example.com")).thenReturn(Optional.of(workspace));

        assertThat(userService.getUserProfile(1L).getAvailabilityDate()).isEqualTo(LocalDate.of(2026, 11, 2));
        testUserDto.setAvailabilityDate(LocalDate.of(2026, 12, 1));
        assertThat(userService.updateUserProfile(1L, testUserDto).getAvailabilityDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(workspace.getAvailabilityDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        // Left empty, the workspace has no availability date any more.
        testUserDto.setAvailabilityDate(null);
        assertThat(userService.updateUserProfile(1L, testUserDto).getAvailabilityDate()).isNull();
        assertThat(workspace.getAvailabilityDate()).isNull();
    }

    @Test
    void getUserProfile_WithNonExistingId_ShouldThrowResourceNotFoundException() {
        when(userRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.getUserProfile(999L))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateUserProfile_ShouldMapAndSave() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(userRepository.saveAndFlush(testUser)).thenReturn(testUser);
        when(userMapper.toDto(testUser)).thenReturn(testUserDto);

        UserDto result = userService.updateUserProfile(1L, testUserDto);

        assertThat(result).isNotNull();
        verify(userMapper).updateEntity(testUserDto, testUser);
        verify(userRepository).saveAndFlush(testUser);
    }

    @Test
    void changePassword_WithValidRequest_ShouldUpdateHash() {
        PasswordChangeRequestDto request = new PasswordChangeRequestDto();
        request.setCurrentPassword("old");
        request.setNewPassword("newPass123");
        request.setConfirmPassword("newPass123");

        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(passwordEncoder.matches("old", "hashed")).thenReturn(true);
        when(passwordEncoder.encode("newPass123")).thenReturn("newHash");

        boolean result = userService.changePassword(1L, request);

        assertThat(result).isTrue();
        assertThat(testUser.getPasswordHash()).isEqualTo("newHash");
        assertThat(testUser.getLastPasswordChange()).isNotNull();
        verify(userRepository).save(testUser);
    }

    @Test
    void changePassword_WithMismatchedConfirmation_ShouldRejectTheConfirmation() {
        PasswordChangeRequestDto request = new PasswordChangeRequestDto();
        request.setCurrentPassword("old");
        request.setNewPassword("newPass123");
        request.setConfirmPassword("different");

        assertThatThrownBy(() -> userService.changePassword(1L, request))
            .isInstanceOfSatisfying(FieldRejectedException.class, rejected -> assertThat(rejected.getField()).isEqualTo("confirmPassword"))
            .hasMessageContaining("do not match");
        verify(userRepository, never()).save(any());
    }

    @Test
    void changePassword_WithWrongCurrentPassword_ShouldRejectTheCurrentPassword() {
        PasswordChangeRequestDto request = new PasswordChangeRequestDto();
        request.setCurrentPassword("wrong");
        request.setNewPassword("newPass123");
        request.setConfirmPassword("newPass123");

        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(passwordEncoder.matches("wrong", "hashed")).thenReturn(false);

        assertThatThrownBy(() -> userService.changePassword(1L, request))
            .isInstanceOfSatisfying(FieldRejectedException.class, rejected -> assertThat(rejected.getField()).isEqualTo("currentPassword"))
            .hasMessageContaining("incorrect");
        verify(userRepository, never()).save(any());
    }

    @Test
    void getUserPreferences_ShouldReturnPreferences() {
        UserPreferencesDto prefs = new UserPreferencesDto();
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(userMapper.toPreferencesDto(testUser)).thenReturn(prefs);

        assertThat(userService.getUserPreferences(1L)).isSameAs(prefs);
    }

    @Test
    void updateUserPreferences_ShouldMapAndSave() {
        UserPreferencesDto prefs = new UserPreferencesDto();
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(userRepository.saveAndFlush(testUser)).thenReturn(testUser);
        when(userMapper.toPreferencesDto(testUser)).thenReturn(prefs);

        assertThat(userService.updateUserPreferences(1L, prefs)).isSameAs(prefs);
        verify(userMapper).updatePreferences(prefs, testUser);
    }

    @Test
    void getNotificationSettings_ShouldReturnSettings() {
        UserNotificationSettingsDto settings = new UserNotificationSettingsDto();
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(userMapper.toNotificationSettingsDto(testUser)).thenReturn(settings);

        when(mailer.configured()).thenReturn(true);
        assertThat(userService.getNotificationSettings(1L)).isSameAs(settings);
        assertThat(settings.isEmailsAvailable()).isTrue();
    }

    @Test
    void updateNotificationSettings_ShouldMapAndSave() {
        UserNotificationSettingsDto settings = new UserNotificationSettingsDto();
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(userRepository.saveAndFlush(testUser)).thenReturn(testUser);
        when(userMapper.toNotificationSettingsDto(testUser)).thenReturn(settings);

        settings.setWeeklyReports(true);
        testUser.setWeeklyReports(true);
        assertThat(userService.updateNotificationSettings(1L, settings)).isSameAs(settings);
        assertThat(testUser.getWeeklyDigestToken()).isNotNull();
        verify(userMapper).updateNotificationSettings(settings, testUser);
    }

    @Test
    void enableTwoFactor_ShouldStoreSecretButLeaveDisabledUntilVerified() {
        testUser.setEmail("john.doe@example.com");
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));

        TwoFactorSetupDto setup = userService.enableTwoFactor(1L);

        assertThat(setup.getSecret()).isNotBlank();
        assertThat(setup.getOtpauthUri()).startsWith("otpauth://totp/Indezy:");
        assertThat(testUser.getTwoFactorSecret()).isEqualTo(setup.getSecret());
        assertThat(testUser.getTwoFactorEnabled()).isFalse();
        verify(userRepository).save(testUser);
    }

    @Test
    void verifyTwoFactor_WithValidCode_ShouldEnable() {
        String secret = totpService.generateSecret();
        testUser.setTwoFactorSecret(secret);
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));

        boolean result = userService.verifyTwoFactor(1L, totpService.generateCurrentCode(secret));

        assertThat(result).isTrue();
        assertThat(testUser.getTwoFactorEnabled()).isTrue();
        verify(userRepository).save(testUser);
    }

    @Test
    void verifyTwoFactor_WithInvalidCode_ShouldNotEnable() {
        testUser.setTwoFactorSecret(totpService.generateSecret());
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));

        boolean result = userService.verifyTwoFactor(1L, "000000");

        assertThat(result).isFalse();
        assertThat(testUser.getTwoFactorEnabled()).isFalse();
        verify(userRepository, never()).save(any());
    }

    @Test
    void disableTwoFactor_WithValidCode_ShouldClearSecret() {
        String secret = totpService.generateSecret();
        testUser.setTwoFactorEnabled(true);
        testUser.setTwoFactorSecret(secret);
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));

        boolean result = userService.disableTwoFactor(1L, totpService.generateCurrentCode(secret));

        assertThat(result).isTrue();
        assertThat(testUser.getTwoFactorEnabled()).isFalse();
        assertThat(testUser.getTwoFactorSecret()).isNull();
    }

    @Test
    void disableTwoFactor_WithInvalidCode_ShouldThrowIllegalArgumentException() {
        testUser.setTwoFactorSecret(totpService.generateSecret());
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));

        assertThatThrownBy(() -> userService.disableTwoFactor(1L, "000000"))
            .isInstanceOf(IllegalArgumentException.class);
        verify(userRepository, never()).save(any());
    }

    @Test
    void enableTwoFactor_WhenAlreadyEnabled_ShouldThrowInvalidStateException() {
        testUser.setTwoFactorEnabled(true);
        testUser.setTwoFactorSecret(totpService.generateSecret());
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));

        assertThatThrownBy(() -> userService.enableTwoFactor(1L))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);
        assertThat(testUser.getTwoFactorEnabled()).isTrue();
        verify(userRepository, never()).save(any());
    }

    @Test
    void uploadAvatar_ShouldStoreImageAsDataUrl() throws Exception {
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        java.awt.image.BufferedImage picture = new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(picture, "png", png);
        MockMultipartFile file = new MockMultipartFile("file", "me.png", "image/png", png.toByteArray());

        String avatar = userService.uploadAvatar(1L, file);

        assertThat(avatar).startsWith("data:image/png;base64,");
        assertThat(testUser.getAvatarImage()).isEqualTo(avatar);
        verify(userRepository).save(testUser);
    }

    @Test
    void uploadAvatar_ShouldRejectSpoofedImageContent() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        MockMultipartFile file = new MockMultipartFile("file", "fake.png", "image/png", new byte[] {1, 2, 3});

        assertThatThrownBy(() -> userService.uploadAvatar(1L, file))
            .isInstanceOf(IllegalArgumentException.class);
        verify(userRepository, never()).save(any());
    }

    @Test
    void uploadAvatar_ShouldRejectNonImageFiles() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        MockMultipartFile file = new MockMultipartFile("file", "notes.txt", "text/plain", new byte[] {1});

        assertThatThrownBy(() -> userService.uploadAvatar(1L, file))
            .isInstanceOf(IllegalArgumentException.class);
        verify(userRepository, never()).save(any());
    }

    @Test
    void uploadAvatar_ShouldRejectOversizedImages() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        byte[] tooLarge = new byte[(int) UserService.MAX_AVATAR_BYTES + 1];
        MockMultipartFile file = new MockMultipartFile("file", "big.jpg", "image/jpeg", tooLarge);

        assertThatThrownBy(() -> userService.uploadAvatar(1L, file))
            .isInstanceOf(IllegalArgumentException.class);
        verify(userRepository, never()).save(any());
    }

    @Test
    void coversOnboardingClockSecurityRecoveryCodeAndMissingOrNullInputs() {
        userService.setClock(null);
        userService.setClock(java.time.Clock.fixed(java.time.Instant.parse("2026-06-15T10:00:00Z"), java.time.ZoneOffset.UTC));

        // Complete onboarding
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        userService.completeOnboarding(1L);
        assertThat(testUser.getOnboardingPending()).isFalse();
        when(userRepository.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> userService.completeOnboarding(404L)).isInstanceOf(ResourceNotFoundException.class);

        // Profile update syncing reversionRate & incomeTaxRate, plus blank first/last name skipped
        Freelance workspace = new Freelance();
        workspace.setFirstName("KeepFirst");
        workspace.setLastName("KeepLast");
        testUser.setFirstName("   ");
        testUser.setLastName(null);
        testUserDto.setReversionRate(55.0);
        testUserDto.setIncomeTaxRate(12.5);
        when(userRepository.saveAndFlush(testUser)).thenReturn(testUser);
        when(userMapper.toDto(testUser)).thenReturn(new UserDto());
        when(freelances.findByEmail("john.doe@example.com")).thenReturn(Optional.of(workspace));
        UserDto updated = userService.updateUserProfile(1L, testUserDto);
        assertThat(workspace.getFirstName()).isEqualTo("KeepFirst");
        assertThat(workspace.getLastName()).isEqualTo("KeepLast");
        assertThat(updated.getReversionRate()).isEqualTo(55.0);
        assertThat(updated.getIncomeTaxRate()).isEqualTo(12.5);

        // Null firstName and blank lastName also leave workspace names intact
        testUser.setFirstName(null);
        testUser.setLastName("   ");
        userService.updateUserProfile(1L, testUserDto);
        assertThat(workspace.getFirstName()).isEqualTo("KeepFirst");
        assertThat(workspace.getLastName()).isEqualTo("KeepLast");

        // Avatar null, empty, and null content type
        assertThatThrownBy(() -> userService.uploadAvatar(1L, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> userService.uploadAvatar(1L, new MockMultipartFile("file", "a.png", "image/png", new byte[0])))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> userService.uploadAvatar(1L, new MockMultipartFile("file", "a.png", null, new byte[]{1})))
            .isInstanceOf(IllegalArgumentException.class);

        // Preferences with dashboardWidgets & notifications with weeklyDigestSections
        UserPreferencesDto prefs = new UserPreferencesDto();
        prefs.setDashboardWidgets(java.util.List.of(
            new dev.swirlit.indezy.dto.DashboardWidgetDto(dev.swirlit.indezy.model.enums.DashboardWidget.values()[0], true)));
        when(userRepository.save(testUser)).thenReturn(testUser);
        when(userMapper.toPreferencesDto(testUser)).thenReturn(prefs);
        userService.updateUserPreferences(1L, prefs);
        assertThat(testUser.getDashboardLayout()).isNotBlank();

        UserNotificationSettingsDto notif = new UserNotificationSettingsDto();
        notif.setWeeklyDigestSections(java.util.Set.of(dev.swirlit.indezy.model.enums.DigestSection.PIPELINE));
        when(userMapper.toNotificationSettingsDto(testUser)).thenReturn(notif);
        userService.updateNotificationSettings(1L, notif);
        assertThat(testUser.getWeeklyDigestSections()).containsExactly(dev.swirlit.indezy.model.enums.DigestSection.PIPELINE);

        // Security settings
        var sec = new dev.swirlit.indezy.dto.UserSecuritySettingsDto();
        when(userMapper.toSecuritySettingsDto(testUser)).thenReturn(sec);
        assertThat(userService.getSecuritySettings(1L)).isSameAs(sec);

        // Verify 2FA with null code -> false; disable 2FA with recovery code -> true; disable with null code -> throws
        String secret = totpService.generateSecret();
        java.util.List<String> recovery = totpService.generateRecoveryCodes();
        testUser.setTwoFactorSecret(secret);
        testUser.setTwoFactorEnabled(true);
        testUser.setTwoFactorRecoveryCodes(totpService.encodeRecoveryCodes(recovery));
        assertThat(userService.verifyTwoFactor(1L, null)).isFalse();
        assertThatThrownBy(() -> userService.disableTwoFactor(1L, null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(userService.disableTwoFactor(1L, recovery.getFirst())).isTrue();
        assertThat(testUser.getTwoFactorEnabled()).isFalse();
    }
}
