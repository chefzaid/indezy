package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.util.WholeNumberDeserializer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

// Spring MVC logs bodies through toString at DEBUG: the id alone, never the person (see docs/security.md).
@Data
@ToString(onlyExplicitlyIncluded = true)
public class UserDto {
    @ToString.Include
    private Long id;

    @NotBlank(message = "First name is required")
    @Size(max = 255)
    private String firstName;

    @NotBlank(message = "Last name is required")
    @Size(max = 255)
    private String lastName;

    @NotBlank(message = "Email is required")
    @Email(message = "Email should be valid")
    @Size(max = 255)
    private String email;

    @Size(max = 255)
    private String phone;
    private LocalDate birthDate;
    @Size(max = 255)
    private String address;
    @Size(max = 255)
    private String city;
    @Size(max = 300_000)
    private String avatar;
    @Size(max = User.BIO_MAX)
    private String bio;
    @Size(max = 255)
    private String company;
    @Size(max = 255)
    private String position;
    @Size(max = 255)
    private String website;
    @Size(max = 255)
    private String linkedin;
    @Size(max = 255)
    private String github;
    @Size(max = 50)
    private List<@NotBlank @Size(max = 60) String> skills;
    /** A level and years of experience for some of the skills, keyed by skill. */
    @Size(max = 50)
    private Map<String, @Valid SkillDetailDto> skillDetails;
    @Size(max = 30)
    private List<@NotBlank @Size(max = 60) String> languages;

    @Min(1)
    @JsonDeserialize(using = WholeNumberDeserializer.class)
    private Integer targetDailyRate;

    /** Days to bill in a year, against the validated activity reports. */
    @Min(1)
    @Max(366)
    @JsonDeserialize(using = WholeNumberDeserializer.class)
    private Integer billedDaysTarget;

    /** The longest acceptable drive, one way at rush hour, in minutes. */
    @Min(1)
    @Max(600)
    @JsonDeserialize(using = WholeNumberDeserializer.class)
    private Integer maxDriveMinutes;

    /** The longest acceptable public transport trip, one way at rush hour, in minutes. */
    @Min(1)
    @Max(600)
    @JsonDeserialize(using = WholeNumberDeserializer.class)
    private Integer maxTransitMinutes;

    /** How much each part of the offers' match score counts: 0 not at all, 1 as usual (or null), 2 double; skills 1 or 2. */
    @Min(1)
    @Max(2)
    private Integer matchWeightSkills;

    @Min(0)
    @Max(2)
    private Integer matchWeightRate;

    @Min(0)
    @Max(2)
    private Integer matchWeightPlace;

    @Min(0)
    @Max(2)
    private Integer matchWeightStart;

    /** What a kilometre driven costs, in euros. */
    @DecimalMin("0.00")
    @DecimalMax("5.00")
    @Digits(integer = 1, fraction = 2)
    private BigDecimal kmRate;

    /** The monthly public transport pass, in euros. */
    @DecimalMin("0.00")
    @DecimalMax("1000.00")
    @Digits(integer = 4, fraction = 2)
    private BigDecimal transitPassMonthly;

    /** Public profile URL slug, exposed read-only while the public profile is enabled. */
    @Size(max = 80)
    private String publicProfileSlug;

    /** When the workspace is next available (its freelance record's), which offers' start dates are matched against. */
    private LocalDate availabilityDate;

    /** Reversion rate (%) synced with the workspace freelance record. */
    @DecimalMin("0")
    @DecimalMax("100")
    private Double reversionRate;

    /** Income tax rate (%) synced with the workspace freelance record. */
    @DecimalMin("0")
    @DecimalMax("50")
    private Double incomeTaxRate;

    // Computed fields
    private String fullName;
    private UserNotificationSettingsDto notifications;
    private UserPreferencesDto preferences;
    private Long version;
}
