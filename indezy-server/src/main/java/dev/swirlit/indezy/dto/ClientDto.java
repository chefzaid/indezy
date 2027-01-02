package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.FreeText;
import dev.swirlit.indezy.model.enums.ActivityReportLayout;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import dev.swirlit.indezy.util.BillingText;
import lombok.Data;
import lombok.ToString;

import java.time.LocalDateTime;

@Data
public class ClientDto {
    private Long id;

    /** The version read, sent back with a change: one made from a version changed meanwhile (another tab) is refused. */
    private Long version;

    @ToString.Exclude
    @NotBlank(message = "Company name is required")
    @Size(max = 255)
    private String companyName;

    @ToString.Exclude
    @Size(max = 255)
    private String address;

    @NotBlank(message = "City is required")
    @Size(max = 255)
    private String city;

    @Size(max = 255)
    private String domain;

    @NotNull(message = "Final client status is required")
    private Boolean isFinal;

    @Size(max = FreeText.MAX)
    private String notes;

    @Min(value = 1, message = "Rating must be between 1 and 5")
    @Max(value = 5, message = "Rating must be between 1 and 5")
    private Integer rating;

    private Boolean isBlacklisted;

    @Size(max = FreeText.MAX)
    private String blacklistReason;

    // Billing: what the client's invoices state of it
    @ToString.Exclude
    @Pattern(regexp = "\\d{9}", message = "A SIREN has 9 digits")
    private String siren;

    @ToString.Exclude
    @Pattern(regexp = "\\d{14}", message = "A SIRET has 14 digits")
    private String siret;

    @ToString.Exclude
    @Pattern(regexp = "[A-Z]{2}[0-9A-Z]{2,13}", message = "A VAT number starts with its country code")
    private String vatNumber;

    // Activity report PDF template; null fields use the defaults
    @Size(max = 120, message = "Activity report title must be at most 120 characters")
    private String activityReportTitle;

    private ActivityReportLayout activityReportLayout;

    private Boolean activityReportShowsLocation;

    private DocumentLanguage activityReportLanguage;

    @Size(max = 500, message = "Activity report footer must be at most 500 characters")
    private String activityReportFooter;

    // Related entities
    @NotNull(message = "Freelance ID is required")
    private Long freelanceId;

    // Computed fields
    private Integer totalProjects;
    private Integer totalContacts;
    private Double averageDailyRate;

    // Audit fields
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    /** Spaces dropped, as people write a SIREN in groups ("123 456 789"); a 14-digit SIRET derives its 9-digit SIREN. */
    public void setSiren(final String siren) {
        String compacted = BillingText.compact(siren, false);
        if (compacted != null && compacted.matches("\\d{14}")) {
            if (this.siret == null) {
                this.siret = compacted;
            }
            this.siren = compacted.substring(0, 9);
        } else {
            this.siren = compacted;
        }
    }

    /** Spaces dropped; when 14 digits are given and SIREN is unset, derives the 9-digit SIREN automatically. */
    public void setSiret(final String siret) {
        String compacted = BillingText.compact(siret, false);
        this.siret = compacted;
        if (compacted != null && compacted.matches("\\d{14}") && this.siren == null) {
            this.siren = compacted.substring(0, 9);
        }
    }

    /** Spaces dropped and upper case, as a VAT number is compared; blank means none. */
    public void setVatNumber(final String vatNumber) {
        this.vatNumber = BillingText.compact(vatNumber, true);
    }
}
