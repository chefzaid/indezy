package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.EmploymentStatus;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;

import java.time.LocalDate;

// Spring MVC logs bodies through toString at DEBUG: the id alone, never the person (see docs/security.md).
@Data
@ToString(onlyExplicitlyIncluded = true)
public class FreelanceDto {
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

    @NotNull(message = "Employment status is required")
    private EmploymentStatus status;

    @Min(0)
    @Max(365)
    private Integer noticePeriodInDays;
    private LocalDate availabilityDate;
    /** A share of the revenue, in percent. */
    @DecimalMin("0")
    @DecimalMax("100")
    private Double reversionRate;
    /** In percent. */
    @DecimalMin("0")
    @DecimalMax("100")
    private Double incomeTaxRate;
    private String cvFilePath;

    // Computed fields
    private String fullName;
    private Integer totalProjects;
    private Double averageDailyRate;
    /** Annual billed-days objective from the linked user profile, when configured. */
    private Integer billedDaysTarget;
    private Long version;
}
