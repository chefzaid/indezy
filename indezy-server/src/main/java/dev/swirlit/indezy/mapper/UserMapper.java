package dev.swirlit.indezy.mapper;

import dev.swirlit.indezy.dto.*;
import dev.swirlit.indezy.model.SkillDetail;
import dev.swirlit.indezy.model.User;
import org.mapstruct.*;

import java.util.HashMap;
import java.util.Map;

@Mapper(componentModel = "spring")
public interface UserMapper {

    @Mapping(target = "fullName", expression = "java(user.getFirstName() + \" \" + user.getLastName())")
    @Mapping(target = "avatar", expression = "java(user.getAvatarImage() != null ? user.getAvatarImage() : user.getAvatar())")
    @Mapping(target = "notifications", source = "user")
    @Mapping(target = "preferences", source = "user")
    @Mapping(target = "availabilityDate", ignore = true)
    @Mapping(target = "publicProfileSlug",
        expression = "java(Boolean.TRUE.equals(user.getPublicProfileEnabled()) ? user.getPublicProfileSlug() : null)")
    UserDto toDto(User user);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "passwordHash", ignore = true)
    @Mapping(target = "lastPasswordChange", ignore = true)
    @Mapping(target = "twoFactorSecret", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "email", ignore = true) // Don't allow email updates through profile update
    @Mapping(target = "avatar", ignore = true) // Avatars only change through the upload endpoint
    @Mapping(target = "avatarImage", ignore = true)
    @Mapping(target = "skills", ignore = true)
    @Mapping(target = "skillDetails", ignore = true)
    @Mapping(target = "languages", ignore = true)
    @Mapping(target = "onboardingPending", ignore = true)
    @Mapping(target = "publicProfileSlug", ignore = true)
    @Mapping(target = "publicProfileEnabled", ignore = true)
    @Mapping(target = "disabledAt", ignore = true)
    @Mapping(target = "weeklyDigestToken", ignore = true)
    @Mapping(target = "weeklyDigestSentOn", ignore = true)
    @Mapping(target = "dashboardLayout", ignore = true)
    void updateEntity(UserDto dto, @MappingTarget User user);

    /**
     * Sets the profile's lists whole: the entity hands out copies, which a generated update would empty and fill in
     * vain. The skills go first, since only their details are kept.
     */
    @AfterMapping
    default void replaceLists(UserDto dto, @MappingTarget User user) {
        user.setSkills(dto.getSkills());
        user.setLanguages(dto.getLanguages());
        Map<String, SkillDetail> details = new HashMap<>();
        if (dto.getSkillDetails() != null) {
            dto.getSkillDetails().forEach((skill, detail) -> {
                if (detail != null) {
                    details.put(skill, new SkillDetail(detail.level(), detail.years()));
                }
            });
        }
        user.setSkillDetails(details);
    }

    // Notification settings mapping
    @Mapping(target = "weeklyReports", expression = "java(Boolean.TRUE.equals(user.getWeeklyReports()))")
    @Mapping(target = "newOffersBadge", expression = "java(!Boolean.FALSE.equals(user.getNewOffersBadge()))")
    @Mapping(target = "bookingEmails", expression = "java(!Boolean.FALSE.equals(user.getBookingEmails()))")
    @Mapping(target = "messageEmails", expression = "java(!Boolean.FALSE.equals(user.getMessageEmails()))")
    @Mapping(target = "emailsAvailable", ignore = true)
    UserNotificationSettingsDto toNotificationSettingsDto(User user);

    /**
     * Sets the switches the request names, leaving the others as they are. The digest's sections are set by the service:
     * mapped, they would be added to the copy the account's getter returns.
     */
    @BeanMapping(nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE, ignoreUnmappedSourceProperties = "emailsAvailable")
    @Mapping(target = "weeklyDigestSections", ignore = true)
    @Mapping(target = "version", ignore = true)
    void updateNotificationSettings(UserNotificationSettingsDto dto, @MappingTarget User user);

    // Preferences mapping
    @Mapping(target = "theme", source = "theme")
    @Mapping(target = "language", source = "languagePreference")
    @Mapping(target = "dashboardWidgets", expression = "java(dev.swirlit.indezy.util.DashboardLayout.read(user.getDashboardLayout()))")
    @Mapping(target = "contactRetentionYears", expression = "java(user.getContactRetentionYears() == null ? 0 : user.getContactRetentionYears())")
    UserPreferencesDto toPreferencesDto(User user);

    /**
     * Sets the preferences the request names, leaving the others as they are: a switch saved on its own (the autopilot,
     * sharing the rates) keeps the theme and the language.
     */
    @BeanMapping(nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "languagePreference", source = "language")
    @Mapping(target = "inactivityDays", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "autoArchive", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "shareRates", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "shareEsnRecords", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "autopilot", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "vehicleType", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "vehicleHorsepower", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "vehicleElectric", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "followUpDays", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "contactRetentionYears", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "onboardingPending", ignore = true)
    @Mapping(target = "publicProfileSlug", ignore = true)
    @Mapping(target = "publicProfileEnabled", ignore = true)
    @Mapping(target = "disabledAt", ignore = true)
    @Mapping(target = "weeklyDigestToken", ignore = true)
    @Mapping(target = "weeklyDigestSentOn", ignore = true)
    @Mapping(target = "dashboardLayout", ignore = true)
    @Mapping(target = "version", ignore = true)
    void updatePreferences(UserPreferencesDto dto, @MappingTarget User user);

    // Security settings mapping
    @Mapping(target = "twoFactorEnabled", source = "twoFactorEnabled")
    @Mapping(target = "lastPasswordChange", source = "lastPasswordChange")
    UserSecuritySettingsDto toSecuritySettingsDto(User user);
}
