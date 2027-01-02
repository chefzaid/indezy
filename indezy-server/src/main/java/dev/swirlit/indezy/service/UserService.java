package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.*;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.mapper.UserMapper;
import dev.swirlit.indezy.media.NetworkImages;
import dev.swirlit.indezy.util.DashboardLayout;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(rollbackFor = IOException.class)
public class UserService {

    private final UserRepository userRepository;
    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final TotpService totpService;
    private final FreelanceRepository freelances;
    private final ResendMailer mailer;
    private final Transactions transactions;
    private Clock clock = Clock.systemUTC();

    private static final String TWO_FACTOR_ISSUER = "Indezy";

    @Autowired(required = false)
    void setClock(Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }


    /**
     * Get user profile by ID
     */
    @Transactional(readOnly = true)
    public UserDto getUserProfile(Long userId) {
        log.debug("Getting user profile for user ID: {}", userId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
        UserDto profile = userMapper.toDto(user);
        freelances.findByEmail(user.getEmail()).ifPresent(freelance -> {
            profile.setAvailabilityDate(freelance.getAvailabilityDate());
            profile.setReversionRate(freelance.getReversionRate());
            profile.setIncomeTaxRate(freelance.getIncomeTaxRate());
        });
        return profile;
    }

    /**
     * Update user profile
     */
    public UserDto updateUserProfile(Long userId, UserDto userDto) {
        log.debug("Updating user profile for user ID: {}", userId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
        OptimisticLocks.check(User.class, userId, userDto.getVersion(), user.getVersion());

        userMapper.updateEntity(userDto, user);
        User savedUser = userRepository.saveAndFlush(user);
        UserDto profile = userMapper.toDto(savedUser);
        // Keep shared identity fields and availability date in sync with the workspace record.
        freelances.findByEmail(savedUser.getEmail()).ifPresent(freelance -> {
            if (savedUser.getFirstName() != null && !savedUser.getFirstName().isBlank()) {
                freelance.setFirstName(savedUser.getFirstName());
            }
            if (savedUser.getLastName() != null && !savedUser.getLastName().isBlank()) {
                freelance.setLastName(savedUser.getLastName());
            }
            freelance.setPhone(savedUser.getPhone());
            freelance.setAddress(savedUser.getAddress());
            freelance.setCity(savedUser.getCity());
            freelance.setAvailabilityDate(userDto.getAvailabilityDate());
            if (userDto.getReversionRate() != null) {
                freelance.setReversionRate(userDto.getReversionRate());
            }
            if (userDto.getIncomeTaxRate() != null) {
                freelance.setIncomeTaxRate(userDto.getIncomeTaxRate());
            }
            freelances.saveAndFlush(freelance);
            profile.setAvailabilityDate(freelance.getAvailabilityDate());
            profile.setReversionRate(freelance.getReversionRate());
            profile.setIncomeTaxRate(freelance.getIncomeTaxRate());
        });
        return profile;
    }

    /** Ends the welcome steps of a new account, finished or skipped; signing in no longer leads to them. */
    public void completeOnboarding(Long userId) {
        completeOnboarding(userId, null);
    }

    /** Ends the welcome steps of a new account, enforcing an optional optimistic-lock version on the user row. */
    public void completeOnboarding(Long userId, Long version) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
        OptimisticLocks.check(User.class, userId, version, user.getVersion());
        user.setOnboardingPending(false);
        userRepository.saveAndFlush(user);
    }

    /** Largest accepted avatar image; the web app downscales photos to 256px before uploading. */
    static final long MAX_AVATAR_BYTES = 512L * 1024;
    private static final Set<String> AVATAR_TYPES = Set.of("image/png", "image/jpeg", "image/webp", "image/gif");
    private dev.swirlit.indezy.media.MalwareScanner malwareScanner;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setMalwareScanner(dev.swirlit.indezy.media.MalwareScanner malwareScanner) {
        this.malwareScanner = malwareScanner;
    }

    /**
     * Stores the user's avatar as a data URL in the database and returns it. Keeping the image
     * in the database works on read-only, ephemeral container filesystems and needs no file route.
     * Image transcoding runs outside any DB transaction so connections are not held during CPU work.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public String uploadAvatar(Long userId, MultipartFile file) throws IOException {
        return uploadAvatar(userId, file, null);
    }

    /** Uploads the user's avatar as a data URL, enforcing an optional optimistic-lock version on the account row. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public String uploadAvatar(Long userId, MultipartFile file, Long version) throws IOException {
        log.debug("Uploading avatar for user ID: {}", userId);
        User existing = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
        OptimisticLocks.check(User.class, userId, version, existing.getVersion());
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Avatar file is empty");
        }
        String typed = file.getContentType();
        String contentType = typed != null ? typed.toLowerCase(Locale.ROOT) : "";
        if (!AVATAR_TYPES.contains(contentType)) {
            throw new IllegalArgumentException("Avatar must be a PNG, JPEG, WebP or GIF image");
        }
        if (file.getSize() > MAX_AVATAR_BYTES) {
            throw new IllegalArgumentException("Avatar image is larger than 512 KB");
        }

        byte[] bytes = file.getBytes();
        if (malwareScanner != null) {
            malwareScanner.scan(bytes).ifPresent(sig -> {
                throw new IllegalArgumentException(dev.swirlit.indezy.media.MalwareScanner.refusal(sig));
            });
        }
        NetworkImages.Image image = NetworkImages.process(bytes);
        String avatarUrl = "data:" + image.contentType() + ";base64," + Base64.getEncoder().encodeToString(image.content());
        transactions.run(() -> {
            User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
            OptimisticLocks.check(User.class, userId, version, user.getVersion());
            user.setAvatarImage(avatarUrl);
            userRepository.saveAndFlush(user);
        });
        return avatarUrl;
    }

    /**
     * Changes the password, once the current one is right. Both are hashed with no transaction open (it takes a moment);
     * the new hash is saved in a short transaction of its own, on the account as it is then.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public boolean changePassword(Long userId, PasswordChangeRequestDto request) {
        log.debug("Changing password for user ID: {}", userId);
        
        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new FieldRejectedException("confirmPassword", "New password and confirmation do not match");
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
        OptimisticLocks.check(User.class, userId, request.getVersion(), user.getVersion());

        // Verify current password
        if (!passwordEncoder.matches(request.getCurrentPassword(), user.getPasswordHash())) {
            throw new FieldRejectedException("currentPassword", "Current password is incorrect");
        }

        String passwordHash = passwordEncoder.encode(request.getNewPassword());
        transactions.run(() -> {
            User current = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
            OptimisticLocks.check(User.class, userId, request.getVersion(), current.getVersion());
            current.setPasswordHash(passwordHash);
            current.setLastPasswordChange(LocalDateTime.now(clock.withZone(dev.swirlit.indezy.scraping.FrenchDates.PARIS)));
            userRepository.saveAndFlush(current);
        });
        return true;
    }

    /**
     * Get user preferences
     */
    @Transactional(readOnly = true)
    public UserPreferencesDto getUserPreferences(Long userId) {
        log.debug("Getting user preferences for user ID: {}", userId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
        return userMapper.toPreferencesDto(user);
    }

    /**
     * Update user preferences
     */
    public UserPreferencesDto updateUserPreferences(Long userId, UserPreferencesDto preferencesDto) {
        log.debug("Updating user preferences for user ID: {}", userId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
        OptimisticLocks.check(User.class, userId, preferencesDto.getVersion(), user.getVersion());

        userMapper.updatePreferences(preferencesDto, user);
        if (preferencesDto.getDashboardWidgets() != null) {
            user.setDashboardLayout(DashboardLayout.write(preferencesDto.getDashboardWidgets()));
        }
        User savedUser = userRepository.saveAndFlush(user);
        return userMapper.toPreferencesDto(savedUser);
    }

    /**
     * Get notification settings
     */
    @Transactional(readOnly = true)
    public UserNotificationSettingsDto getNotificationSettings(Long userId) {
        log.debug("Getting notification settings for user ID: {}", userId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
        return withAvailability(userMapper.toNotificationSettingsDto(user));
    }

    /**
     * Update notification settings
     */
    public UserNotificationSettingsDto updateNotificationSettings(Long userId, UserNotificationSettingsDto settingsDto) {
        log.debug("Updating notification settings for user ID: {}", userId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
        OptimisticLocks.check(User.class, userId, settingsDto.getVersion(), user.getVersion());

        userMapper.updateNotificationSettings(settingsDto, user);
        if (settingsDto.getWeeklyDigestSections() != null) {
            user.setWeeklyDigestSections(settingsDto.getWeeklyDigestSections());
        }
        WeeklyDigestService.prepare(user);
        User savedUser = userRepository.saveAndFlush(user);
        return withAvailability(userMapper.toNotificationSettingsDto(savedUser));
    }

    private UserNotificationSettingsDto withAvailability(UserNotificationSettingsDto settings) {
        settings.setEmailsAvailable(mailer.configured());
        return settings;
    }

    /**
     * Get security settings
     */
    @Transactional(readOnly = true)
    public UserSecuritySettingsDto getSecuritySettings(Long userId) {
        log.debug("Getting security settings for user ID: {}", userId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
        return userMapper.toSecuritySettingsDto(user);
    }

    /**
     * Starts two-factor setup: generates and stores a fresh secret (leaving 2FA disabled until a
     * code is verified) and returns it with the provisioning URI for an authenticator app.
     */
    public TwoFactorSetupDto enableTwoFactor(Long userId) {
        return enableTwoFactor(userId, null);
    }

    /** Starts two-factor setup, enforcing an optional optimistic-lock version on the account row. */
    public TwoFactorSetupDto enableTwoFactor(Long userId, Long version) {
        log.debug("Starting 2FA setup for user ID: {}", userId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
        OptimisticLocks.check(User.class, userId, version, user.getVersion());
        if (Boolean.TRUE.equals(user.getTwoFactorEnabled())) {
            throw new InvalidStateException("Two-factor authentication is already enabled");
        }

        String secret = totpService.generateSecret();
        java.util.List<String> recoveryCodes = totpService.generateRecoveryCodes();
        user.setTwoFactorSecret(secret);
        user.setTwoFactorEnabled(false);
        user.setLastTotpStep(null);
        user.setTwoFactorRecoveryCodes(totpService.encodeRecoveryCodes(recoveryCodes));
        userRepository.saveAndFlush(user);

        String otpauthUri = totpService.buildProvisioningUri(secret, user.getEmail(), TWO_FACTOR_ISSUER);
        return new TwoFactorSetupDto(secret, otpauthUri, recoveryCodes == null ? java.util.List.of() : recoveryCodes);
    }

    /** Confirms setup by validating a code against the stored secret and activating 2FA on success. */
    public boolean verifyTwoFactor(Long userId, String code) {
        return verifyTwoFactor(userId, code, null);
    }

    /** Confirms setup by validating a code, enforcing an optional optimistic-lock version on the account row. */
    public boolean verifyTwoFactor(Long userId, String code, Long version) {
        log.debug("Verifying 2FA code for user ID: {}", userId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
        OptimisticLocks.check(User.class, userId, version, user.getVersion());

        var matched = totpService.matchingStep(user.getTwoFactorSecret(), code == null ? null : code.trim(), user.getLastTotpStep());
        if (matched.isEmpty()) {
            return false;
        }
        user.setTwoFactorEnabled(true);
        user.setLastTotpStep(matched.getAsLong());
        userRepository.saveAndFlush(user);
        return true;
    }

    /**
     * Disable two-factor authentication after validating a current, non-replayed code or a one-time recovery code.
     */
    public boolean disableTwoFactor(Long userId, String code) {
        return disableTwoFactor(userId, code, null);
    }

    /** Disables two-factor authentication, enforcing an optional optimistic-lock version on the account row. */
    public boolean disableTwoFactor(Long userId, String code, Long version) {
        log.debug("Disabling 2FA for user ID: {}", userId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
        OptimisticLocks.check(User.class, userId, version, user.getVersion());

        String trimmed = code == null ? null : code.trim();
        var matched = totpService.matchingStep(user.getTwoFactorSecret(), trimmed, user.getLastTotpStep());
        boolean recovered = matched.isEmpty() &&
                totpService.consumeRecoveryCode(user.getTwoFactorRecoveryCodes(), trimmed).isPresent();
        if (matched.isEmpty() && !recovered) {
            throw new IllegalArgumentException("Invalid verification code");
        }

        user.setTwoFactorEnabled(false);
        user.setTwoFactorSecret(null);
        user.setLastTotpStep(null);
        user.setTwoFactorRecoveryCodes(null);
        userRepository.saveAndFlush(user);

        return true;
    }

}
