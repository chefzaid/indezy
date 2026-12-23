package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.FreeText;
import dev.swirlit.indezy.model.enums.ContactLegalBasis;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;

import java.time.LocalDate;
import java.time.LocalDateTime;

// Spring MVC logs bodies through toString at DEBUG: the id alone, never the person (see docs/security.md).
@Data
@ToString(onlyExplicitlyIncluded = true)
public class ContactDto {
    @ToString.Include
    private Long id;

    /** The version read, sent back with a change: one made from a version changed meanwhile (another tab) is refused. */
    private Long version;

    @NotBlank(message = "First name is required")
    @Size(max = 255)
    private String firstName;

    @Size(max = 255)
    private String lastName;

    @Size(max = 255)
    private String jobTitle;

    @Email(message = "Email should be valid")
    @Size(max = 255)
    private String email;

    @Size(max = 255)
    private String phone;
    @Size(max = FreeText.MAX)
    private String notes;
    /** Why the freelancer keeps the contact's data; omitted, legitimate interest (or unchanged). */
    private ContactLegalBasis legalBasis;
    /** The contact asked not to be prospected; omitted, unchanged (false for a new contact). */
    private Boolean doNotContact;

    // Related entities
    private Long clientId;
    private String clientName;
    private Long freelanceId;
    /** Whom the contact reports to, in the same workspace; null for nobody. */
    private Long managerId;
    private String managerName;

    // Computed fields
    private String fullName;
    /** When the contact was anonymized after the retention period; read-only. */
    private LocalDateTime anonymizedAt;
    /** When an email to this contact bounced; read-only. */
    private LocalDateTime emailBouncedAt;
    /** Bounce reason reported by mail provider; read-only. */
    private String emailBounceReason;
    /** When the contact reported an email as spam; read-only. */
    private LocalDateTime emailComplainedAt;
    /** The day of the latest recorded exchange; read-only. */
    private LocalDate lastContactedOn;
}
