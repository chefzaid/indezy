package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.RefusedBy;
import dev.swirlit.indezy.model.enums.WorkMode;
import jakarta.persistence.*;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.annotations.OptimisticLock;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "projects", indexes = {
    @Index(name = "idx_projects_freelance", columnList = "freelance_id"),
    @Index(name = "idx_projects_freelance_status", columnList = "freelance_id, status"),
    @Index(name = "idx_projects_freelance_season", columnList = "freelance_id, season_id"),
    @Index(name = "idx_projects_client", columnList = "client_id"),
    @Index(name = "idx_projects_middleman", columnList = "middleman_id"),
    @Index(name = "idx_projects_season", columnList = "season_id"),
    @Index(name = "idx_projects_source", columnList = "source_id"),
    @Index(name = "idx_projects_activity_validator", columnList = "activity_validator_id"),
    @Index(name = "idx_projects_activity_validator_2", columnList = "activity_validator_2_id"),
    @Index(name = "idx_projects_freelance_link", columnList = "freelance_id, link"),
    @Index(name = "idx_projects_freelance_archived_status_updated", columnList = "freelance_id, archived_at, status, updated_at"),
    @Index(name = "idx_projects_freelance_season_created", columnList = "freelance_id, season_id, created_at"),
    @Index(name = "idx_projects_freelance_middleman_client", columnList = "freelance_id, middleman_id, client_id")
})
@Getter
@Setter
public class Project extends BaseEntity {

    /** Working days a year assumed for a mission that states none, as the yearly review does. */
    public static final int DEFAULT_DAYS_PER_YEAR = 218;

    /** The average year, to turn a period's calendar days into its share of a year. */
    private static final double DAYS_IN_A_YEAR = 365.25;


    /** The tags of the tech stack, comma-separated, fit in its column. */
    public static final int TECH_STACK_MAX = 255;

    /** Maximum URL length for an opportunity link, matching {@link JobOffer}'s URL column. */
    public static final int LINK_MAX = 1_000;

    @NotBlank
    @Column(name = "role", nullable = false)
    private String role;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ProjectStatus status = ProjectStatus.CONTACT;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "tech_stack", length = TECH_STACK_MAX)
    private String techStack;

    @NotNull
    @Column(name = "daily_rate", nullable = false)
    private Integer dailyRate;

    /** Whether the opportunity is priced by daily rate ({@code REGIE}) or fixed project budget ({@code FORFAIT}). */
    @Enumerated(EnumType.STRING)
    @Column(name = "pricing_kind", length = 20)
    private OfferPricingKind pricingKind;

    /** Total fixed-price project budget (excl. VAT), used when {@link #pricingKind} is {@code FORFAIT}. */
    @Column(name = "fixed_budget")
    private Integer fixedBudget;

    /** Daily rate the end client pays the intermediary/ESN; the margin is the gap with {@link #dailyRate}. */
    @Column(name = "client_daily_rate")
    private Integer clientDailyRate;

    /** Rate first asked by the freelance during negotiation; {@link #dailyRate} holds the agreed rate. */
    @Column(name = "asked_daily_rate")
    private Integer askedDailyRate;

    /** Rate offered by the client/intermediary during negotiation; {@link #dailyRate} holds the agreed rate. */
    @Column(name = "offered_daily_rate")
    private Integer offeredDailyRate;

    @Enumerated(EnumType.STRING)
    @Column(name = "work_mode")
    private WorkMode workMode;

    @Column(name = "remote_days_per_month")
    private Integer remoteDaysPerMonth;

    @Column(name = "onsite_days_per_month")
    private Integer onsiteDaysPerMonth;

    @Column(name = "advantages", columnDefinition = "TEXT")
    private String advantages;

    @Column(name = "start_date")
    private LocalDate startDate;

    @Column(name = "duration_in_months")
    private Integer durationInMonths;

    @Column(name = "order_renewal_in_months")
    private Integer orderRenewalInMonths;

    /** Where the mission is worked when not at the client's head office (a campus, La Défense, an ESN's premises). */
    @Column(name = "work_address")
    private String workAddress;

    /** Months after the mission the ESN's non-solicitation clause forbids working for its end client without it. */
    @Column(name = "non_solicitation_months")
    private Integer nonSolicitationMonths;

    @Column(name = "days_per_year")
    private Integer daysPerYear;

    /** The contract's points checked before signing the mission. */
    @ElementCollection
    @org.hibernate.annotations.BatchSize(size = 50)
    @CollectionTable(name = "project_contract_checks", joinColumns = @JoinColumn(name = "project_id"),
        indexes = @jakarta.persistence.Index(name = "idx_project_contract_checks_project", columnList = "project_id"))
    @OrderColumn(name = "position")
    private List<ContractCheck> contractChecks = new ArrayList<>();

    @ElementCollection
    @org.hibernate.annotations.BatchSize(size = 50)
    @CollectionTable(name = "project_documents", joinColumns = @JoinColumn(name = "project_id"),
        indexes = @Index(name = "idx_project_documents_project", columnList = "project_id"))
    @Column(name = "document_path")
    private List<String> documents = new ArrayList<>();

    @Column(name = "link", length = LINK_MAX)
    private String link;

    @Min(1)
    @Max(5)
    @Column(name = "personal_rating")
    private Integer personalRating;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    /** Who refused the opportunity, as its status says: the recruiter when LOST, the freelance when WITHDRAWN. */
    @Enumerated(EnumType.STRING)
    @Column(name = "refused_by")
    private RefusedBy refusedBy;

    /** Why the opportunity was refused, when it was said; only meaningful when it was refused. */
    @Enumerated(EnumType.STRING)
    @Column(name = "lost_reason")
    private LostReason lostReason;

    /** Pins hot leads to the top of their Kanban column and the favorites view. */
    @Column(name = "is_favorite", nullable = false, columnDefinition = "boolean default false")
    private Boolean isFavorite = false;

    /**
     * When the opportunity left the pipeline for the archive, by hand or after the inactivity period; its status is
     * kept, so restoring it puts it back in its Kanban column. Null while it is in the pipeline.
     */
    @Column(name = "archived_at")
    private LocalDateTime archivedAt;

    /** The day a won mission ended, set when it is ended from its page; null while it runs. */
    @Column(name = "ended_on")
    private LocalDate endedOn;

    /** Why the mission ended, as written when it was ended. */
    @Column(name = "end_reason", columnDefinition = "TEXT")
    private String endReason;

    /** Manual priority within a Kanban column (lower comes first); null keeps default ordering. */
    @Column(name = "board_position")
    private Integer boardPosition;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "freelance_id", nullable = false)
    private Freelance freelance;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "client_id", nullable = false)
    private Client client;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "middleman_id")
    private Client middleman;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_id")
    private Source source;

    /**
     * Who validates the mission's activity reports, emailed each month's validation link: one of the workspace's contacts,
     * chosen on the first submission; deleting the contact forgets it. Chosen from the activity report card, it leaves
     * the mission's version alone, so a project form open meanwhile still saves.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "activity_validator_id")
    @OnDelete(action = OnDeleteAction.SET_NULL)
    @OptimisticLock(excluded = true)
    private Contact activityValidator;

    /** Optional second contact designated to validate the mission's activity reports alongside {@link #activityValidator}. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "activity_validator_2_id")
    @OnDelete(action = OnDeleteAction.SET_NULL)
    @OptimisticLock(excluded = true)
    private Contact secondaryActivityValidator;

    /** Job-hunting season the opportunity belongs to; null for opportunities outside any season. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "season_id")
    private Season season;

    @OneToMany(mappedBy = "project", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    @org.hibernate.annotations.BatchSize(size = 50)
    private List<InterviewStep> steps = new ArrayList<>();

    /** Coerce null to false so the non-nullable column is always populated. */
    public void setIsFavorite(final Boolean isFavorite) {
        this.isFavorite = isFavorite != null && isFavorite;
    }

    // Custom getters and setters for collections to prevent EI_EXPOSE_REP
    public List<String> getDocuments() {
        return documents != null ? new ArrayList<>(documents) : new ArrayList<>();
    }

    public void setDocuments(final List<String> documents) {
        this.documents = documents != null ? new ArrayList<>(documents) : new ArrayList<>();
    }

    public List<ContractCheck> getContractChecks() {
        return contractChecks != null ? new ArrayList<>(contractChecks) : new ArrayList<>();
    }

    public void setContractChecks(final List<ContractCheck> contractChecks) {
        this.contractChecks = contractChecks != null ? new ArrayList<>(contractChecks) : new ArrayList<>();
    }

    public List<InterviewStep> getSteps() {
        return steps != null ? new ArrayList<>(steps) : new ArrayList<>();
    }

    public void setSteps(final List<InterviewStep> steps) {
        this.steps = steps != null ? new ArrayList<>(steps) : new ArrayList<>();
    }

    // Helper methods

    /**
     * The mission's last day: the day it was ended, else its start plus its duration, else none (no start, or an
     * open-ended mission).
     */
    public LocalDate lastDay() {
        if (endedOn != null) {
            return endedOn;
        }
        return startDate != null && durationInMonths != null ? startDate.plusMonths(durationInMonths).minusDays(1) : null;
    }

    /**
     * Keeps what only one outcome says: why for a refused opportunity, the end of the mission for a won one; and who
     * refused, which the status tells: abandoned by the recruiter, withdrawn by the freelance (a refusal sent as abandoned
     * by the freelance, as before the two statuses, is withdrawn). Called once the status is set.
     */
    public void clearOtherOutcomes() {
        if (status == ProjectStatus.LOST && refusedBy == RefusedBy.FREELANCE) {
            status = ProjectStatus.WITHDRAWN;
        }
        if (status == ProjectStatus.LOST) {
            refusedBy = RefusedBy.RECRUITER;
        } else if (status == ProjectStatus.WITHDRAWN) {
            refusedBy = RefusedBy.FREELANCE;
        } else {
            refusedBy = null;
            lostReason = null;
        }
        if (status != ProjectStatus.WON) {
            endedOn = null;
            endReason = null;
        }
    }

    /** Where the mission is worked, as its cards and page show it: its place of work, else its client's city. */
    public String getPlace() {
        if (workAddress != null && !workAddress.isBlank()) {
            return workAddress.strip();
        }
        return client == null || client.getCity() == null || client.getCity().isBlank() ? null : client.getCity().strip();
    }

    public Integer getTotalRevenue() {
        if (pricingKind == OfferPricingKind.FORFAIT && fixedBudget != null) {
            return fixedBudget;
        }
        if (dailyRate != null && daysPerYear != null && durationInMonths != null) {
            return dailyRate * daysPerYear * durationInMonths / 12;
        }
        return null;
    }

    /**
     * What the mission is worth over its whole period: its daily rate times its working days, from its days per year
     * (218 when it states none), from its start to the day it ended when it was ended, else over its duration. Zero
     * without a daily rate or a period to count.
     */
    public double missionValue() {
        if (pricingKind == OfferPricingKind.FORFAIT && fixedBudget != null) {
            return fixedBudget;
        }
        if (dailyRate == null) {
            return 0;
        }
        int perYear = daysPerYear != null ? daysPerYear : DEFAULT_DAYS_PER_YEAR;
        if (startDate != null && endedOn != null) {
            return (double) dailyRate * perYear * (ChronoUnit.DAYS.between(startDate, endedOn) + 1) / DAYS_IN_A_YEAR;
        }
        return durationInMonths != null ? (double) dailyRate * perYear * durationInMonths / 12 : 0;
    }

    /**
     * The part of {@link #missionValue()} still to come from {@code today}, pro rata of the days left: all of it before
     * the mission starts (or without a start date), none after its last day.
     */
    public double missionValueFrom(LocalDate today) {
        double value = missionValue();
        LocalDate last = lastDay();
        if (value == 0 || startDate == null || last == null || !today.isAfter(startDate)) {
            return value;
        }
        if (today.isAfter(last)) {
            return 0;
        }
        return value * (ChronoUnit.DAYS.between(today, last) + 1) / (ChronoUnit.DAYS.between(startDate, last) + 1);
    }

    /** Intermediary/ESN margin per day (client rate minus the freelance rate), or null when the client rate is unknown. */
    public Integer getMargin() {
        if (clientDailyRate != null && dailyRate != null) {
            return clientDailyRate - dailyRate;
        }
        return null;
    }

    /** Margin as a percentage of the client rate, rounded to the nearest point, or null when the client rate is missing or zero. */
    public Integer getMarginPercentage() {
        Integer margin = getMargin();
        if (margin != null && clientDailyRate != null && clientDailyRate != 0) {
            return Math.round(margin * 100f / clientDailyRate);
        }
        return null;
    }
}
