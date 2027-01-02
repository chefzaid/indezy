package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.FreeText;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.RefusedBy;
import dev.swirlit.indezy.model.enums.WorkMode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Data
public class ProjectDto {

    /** A daily rate no mission reaches: past it, a typing slip, refused rather than counted. */
    public static final int RATE_MAX = 100_000;

    /** Ten years: a mission's duration or renewal past it is a typing slip, and past the calendar's reach its end cannot be told. */
    public static final int MONTHS_MAX = 120;

    private Long id;

    /** The version read, sent back with a change: one made from a version changed meanwhile (another tab) is refused. */
    private Long version;

    @NotBlank(message = "Role is required")
    @Size(max = 255)
    private String role;

    private ProjectStatus status;
    @Size(max = FreeText.MAX)
    private String description;
    @Size(max = Project.TECH_STACK_MAX)
    private String techStack;

    @NotNull(message = "Daily rate is required")
    @Min(0)
    @Max(RATE_MAX)
    private Integer dailyRate;

    private OfferPricingKind pricingKind;

    @Min(0)
    @Max(10_000_000)
    private Integer fixedBudget;

    @Min(0)
    @Max(RATE_MAX)
    private Integer clientDailyRate;
    @Min(0)
    @Max(RATE_MAX)
    private Integer askedDailyRate;
    @Min(0)
    @Max(RATE_MAX)
    private Integer offeredDailyRate;

    private WorkMode workMode;
    @Min(0)
    @Max(31)
    private Integer remoteDaysPerMonth;
    @Min(0)
    @Max(31)
    private Integer onsiteDaysPerMonth;
    @Size(max = FreeText.MAX)
    private String advantages;
    private LocalDate startDate;
    @Min(0)
    @Max(MONTHS_MAX)
    private Integer durationInMonths;
    @Min(0)
    @Max(MONTHS_MAX)
    private Integer orderRenewalInMonths;
    /** Where the mission is worked, when not at the client's address; the commute goes there. */
    @ToString.Exclude
    @Size(max = 255)
    private String workAddress;
    /** Where the mission is worked, as shown: its place of work, else its client's city; read only. */
    @Size(max = 255)
    private String place;
    /** Months the ESN's non-solicitation clause runs after the mission. */
    @Min(1)
    @Max(36)
    private Integer nonSolicitationMonths;
    @Min(1)
    @Max(366)
    private Integer daysPerYear;
    @Size(max = 50)
    private List<@NotBlank @Size(max = 255) String> documents;
    @Size(max = Project.LINK_MAX)
    private String link;

    @Min(value = 1, message = "Personal rating must be between 1 and 5")
    @Max(value = 5, message = "Personal rating must be between 1 and 5")
    private Integer personalRating;

    @Size(max = FreeText.MAX)
    private String notes;

    private RefusedBy refusedBy;

    private LostReason lostReason;

    private Boolean isFavorite;

    /** When the opportunity was archived, or null in the pipeline; changed only by archiving and restoring it. */
    private LocalDateTime archivedAt;

    /** The day the won mission ended, and why; changed only by ending and resuming it. */
    private LocalDate endedOn;
    @Size(max = 500)
    private String endReason;

    // Related entities
    private Long freelanceId;
    private Long clientId;
    @ToString.Exclude
    private String clientName;
    private Long middlemanId;
    private String middlemanName;
    private Long sourceId;
    private String sourceName;
    private Long seasonId;
    private String seasonName;
    /** When true on creation, leaves the opportunity outside any season even while one is running. */
    private Boolean noSeason;

    // Computed fields
    private Integer totalRevenue;
    private Integer margin;
    private Integer marginPercentage;
    private Integer totalSteps;
    private Integer completedSteps;
    private Integer failedSteps;

    /** The contract's points checked before signing; written through {@code PUT /projects/{id}/contract-checks} only. */
    @Size(max = 100)
    private List<ContractCheckDto> contractChecks;

    // Interview steps (only populated when explicitly requested)
    @Size(max = 100)
    private List<InterviewStepDto> steps;

    // Custom getters and setters for collections to prevent EI_EXPOSE_REP
    public List<String> getDocuments() {
        return documents != null ? new ArrayList<>(documents) : new ArrayList<>();
    }

    public void setDocuments(final List<String> documents) {
        this.documents = documents != null ? new ArrayList<>(documents) : new ArrayList<>();
    }

    public List<ContractCheckDto> getContractChecks() {
        return contractChecks != null ? new ArrayList<>(contractChecks) : new ArrayList<>();
    }

    public void setContractChecks(final List<ContractCheckDto> contractChecks) {
        this.contractChecks = contractChecks != null ? new ArrayList<>(contractChecks) : new ArrayList<>();
    }

    public List<InterviewStepDto> getSteps() {
        return steps != null ? new ArrayList<>(steps) : new ArrayList<>();
    }

    public void setSteps(final List<InterviewStepDto> steps) {
        this.steps = steps != null ? new ArrayList<>(steps) : new ArrayList<>();
    }
}
