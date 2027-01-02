package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DashboardStatsDto {
    private long totalProjects;
    private double averageDailyRate;
    private Integer targetDailyRate;
    /** Saved reversion rate (%) from the freelance profile, used for net rate estimates. */
    private Double reversionRate;
    /** This year's billed days against the profile's target. */
    private BilledDays billedDays;
    /** Average recorded daily rate of accepted missions; null before any accepted rate is known. */
    private Double averageObtainedDailyRate;
    private double totalEstimatedRevenue;
    private double forecastRevenue;
    private long activeProjects;
    private long wonProjects;
    private long lostProjects;
    private long totalBenchDays;
    private long benchPeriods;
    private double estimatedBenchCost;
    private Map<String, Long> projectsByStatus;
    private Map<String, Long> projectsByWorkMode;
    private Map<String, Long> lostReasonsBreakdown;
    private List<DailyRateRange> dailyRateRanges;
    private List<SourceRoi> sourceRoi;
    private List<DailyRateEvolution> dailyRateEvolution;
    private List<ConversionFunnelStage> conversionFunnel;
    private List<FunnelBreakdown> funnelBySource;
    private List<FunnelBreakdown> funnelByClientType;
    private List<FunnelBreakdown> funnelByEsn;
    private List<MissionEndingSoon> missionsEndingSoon;
    /** This week's goal against the bench; null while no mission ends within 12 weeks. */
    private BenchPlan benchPlan;
    private List<StaleOpportunity> staleOpportunities;
    private List<UpcomingRenewal> upcomingRenewals;
    private List<OnThisDayItem> onThisDay;
    private List<DormantContact> dormantContacts;
    /** Contacts whose latest exchange is a message sent and unanswered for the follow-up period, longest waiting first. */
    private List<FollowUpDue> followUpsDue;
    /** Stages to update, read from what contacts recently said about open opportunities. */
    @Builder.Default
    private List<StatusSuggestion> statusSuggestions = new ArrayList<>();
    /** Issued invoices past their due date, the oldest due first. */
    private List<OverdueInvoice> overdueInvoices;
    /** The last 90 days against the 90 before: opportunities, interviews, missions won and their daily rate. */
    private List<Trend> trends;
    /** Compliance documents expired or expiring within 30 days, the soonest first. */
    private List<ExpiringDocument> expiringDocuments;
    /** Trainings whose funding is still to ask with its deadline within 14 days or past, the soonest first. */
    private List<TrainingFundingDue> trainingFundingDue;
    /** Certifications expired or expiring within 30 days, the soonest first. */
    @Builder.Default
    private List<ExpiringCertification> expiringCertifications = new ArrayList<>();
    /** Upcoming URSSAF declarations to declare and tax calendar deadlines within 30 days. */
    @Builder.Default
    private List<TaxReminder> taxReminders = new ArrayList<>();
    /** Booked recruiter calls in the next 7 days. */
    @Builder.Default
    private List<UpcomingBooking> upcomingBookings = new ArrayList<>();
    /** Sent quotes expiring within 14 days (or expired within the last 30 days). */
    @Builder.Default
    private List<ExpiringQuote> expiringQuotes = new ArrayList<>();
    /** Active missions with a missing or draft monthly activity report (CRA) for the previous month. */
    @Builder.Default
    private List<UnsubmittedReport> unsubmittedReports = new ArrayList<>();
    /** Received testimonials waiting for the freelancer's approval. */
    @Builder.Default
    private List<PendingTestimonial> pendingTestimonials = new ArrayList<>();
    /** Year-to-date actual invoiced revenue, unpaid balance and expenses. */
    private YtdFinancials ytdFinancials;
    /** Purchase orders running today with 80 % of a ceiling used or more, the most used first. */
    private List<PurchaseOrderAlert> purchaseOrderAlerts;
    /** Interview steps planned in the next seven days, soonest first. */
    private List<UpcomingInterview> upcomingInterviews;
    private List<SkillTrend> skillTrends;
    private List<ProcessDuration> processDurations;
    private List<ActivityDay> activityHeatmap;

    /** An upcoming URSSAF declaration (TO_DECLARE) or tax calendar deadline within 30 days. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TaxReminder {
        private String kind;
        private LocalDate dueOn;
        private boolean monthOnly;
        private BigDecimal amount;
        private String periodLabel;
    }

    /** One exact daily rate, in ascending numeric order; the label is its euro amount. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DailyRateRange {
        private String label;
        private long count;
    }

    /** Per-source ranking of how many opportunities turned into signed (WON) contracts. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SourceRoi {
        private String sourceName;
        private long totalProjects;
        private long wonProjects;
        private double conversionRate;
    }

    /** Average asked vs obtained daily rate per period (year), to show rate trends over time. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DailyRateEvolution {
        private String period;
        private double averageAskedRate;
        private double averageObtainedRate;
        private long projectCount;
    }

    /**
     * One stage of the pipeline conversion funnel. {@code count} is how many opportunities
     * reached at least this stage; {@code conversionRate} is that count as a percentage of the
     * first stage, so the drop between stages shows where opportunities die.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ConversionFunnelStage {
        private String stage;
        private long count;
        private double conversionRate;
    }

    /**
     * A conversion funnel for one slice of the pipeline (a single source, client type or ESN),
     * so drop-off can be compared across groups to see where opportunities die per dimension.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FunnelBreakdown {
        private String group;
        private List<ConversionFunnelStage> stages;
    }

    /**
     * A signed mission whose end date is approaching, so prospection can be restarted before the
     * bench. {@code daysUntilEnd} is the number of days from today to {@code endDate}.
     */
    /**
     * This week's goal against the bench (see docs/features.md#dashboard-and-analytics): the running mission ending soonest within
     * 12 weeks ({@code projectId} null between missions, {@code weeksLeft} 0), the opportunities under way and those at
     * the interview or offer stage, those added since Monday, the days since the latest was added (null without one),
     * and how many to add this week.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class BenchPlan {
        private Long projectId;
        private String role;
        private LocalDate endDate;
        private long weeksLeft;
        private long activeOpportunities;
        private long advancedOpportunities;
        private long addedThisWeek;
        private Long daysSinceLastAdded;
        private long weeklyGoal;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MissionEndingSoon {
        private Long projectId;
        private String role;
        @lombok.ToString.Exclude
        private String clientName;
        private LocalDate endDate;
        private long daysUntilEnd;
    }

    /**
     * A signed mission whose next order-renewal date falls within the freelance's notice period,
     * so the renewal can be confirmed or notice given in time. {@code daysUntilRenewal} is the
     * number of days from today to {@code renewalDate}.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UpcomingRenewal {
        private Long projectId;
        private String role;
        @lombok.ToString.Exclude
        private String clientName;
        private LocalDate renewalDate;
        private long daysUntilRenewal;
        /** The current period's daily rate. */
        private Integer dailyRate;
        /** That rate against the market median of the mission's first skill; null without a median. */
        private OfferRateMarketDto market;
    }

    /**
     * An opportunity or contact created around the same calendar date in a previous year,
     * surfaced as a re-engagement nudge. {@code type} is {@code "PROJECT"} or {@code "CONTACT"};
     * {@code yearsAgo} is the number of calendar years since it was created.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class OnThisDayItem {
        private String type;
        private Long id;
        private String label;
        private String subLabel;
        private LocalDate date;
        private int yearsAgo;
    }

    /**
     * A contact with no recorded activity for a while, surfaced as a nudge to reconnect.
     * {@code monthsSinceActivity} counts whole months since the contact was last updated.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DormantContact {
        private Long id;
        @lombok.ToString.Exclude
        private String name;
        @lombok.ToString.Exclude
        private String clientName;
        private long monthsSinceActivity;
    }

    /** A message sent to a contact that still waits for an answer, past the follow-up period. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class OverdueInvoice {
        private Long invoiceId;
        private String number;
        @lombok.ToString.Exclude
        private String clientName;
        private BigDecimal total;
        private LocalDate dueDate;
        private long daysLate;
        /** The day its client was last reminded of it from Indezy; null when never. */
        private LocalDate remindedOn;
    }

    /**
     * One metric over the last 90 days ({@code current}) and the 90 before ({@code previous}), with the change in
     * percent; either value is empty when there is none (no mission won, so no rate), and the change when there is
     * nothing to compare with.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Trend {
        private String metric;
        private Double current;
        private Double previous;
        private Integer change;
    }

    /** A compliance document to renew: days left before it expires, negative once expired. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ExpiringDocument {
        private Long documentId;
        private String type;
        private String label;
        private LocalDate expiresOn;
        private long daysLeft;
    }

    /** A purchase order close to its ceiling, over it, or expiring soon on an active mission. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PurchaseOrderAlert {
        private Long orderId;
        private Long projectId;
        private String projectRole;
        private String number;
        private int percentUsed;
        /** Days left before the ceiling, negative once over it; empty when it cannot be told in days. */
        private BigDecimal daysLeft;
        private boolean exceeded;
        /** Effective end date of the purchase order (including amendments), when set. */
        private LocalDate periodEnd;
        /** Days until periodEnd (null when open-ended). */
        private Long daysUntilEnd;

        public PurchaseOrderAlert(Long orderId, Long projectId, String projectRole, String number, int percentUsed,
                                  BigDecimal daysLeft, boolean exceeded) {
            this(orderId, projectId, projectRole, number, percentUsed, daysLeft, exceeded, null, null);
        }
    }

    /** A stage to update, from an exchange in which a contact turned an opportunity down or asked for an interview. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class StatusSuggestion {
        private Long projectId;
        private Long interactionId;
        private String role;
        @lombok.ToString.Exclude
        private String clientName;
        private ProjectStatus status;
        private ProjectStatus suggested;
        private String excerpt;
        private LocalDate occurredOn;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FollowUpDue {
        private Long contactId;
        @lombok.ToString.Exclude
        private String name;
        @lombok.ToString.Exclude
        private String clientName;
        private InteractionChannel channel;
        private LocalDate sentOn;
        private long daysWaiting;
        /** How many days the contact's company usually takes to answer, from at least two answers recorded; null otherwise. */
        private Integer usualAnswerDays;
        /** The opportunity the message waiting for an answer was about, to draft the follow-up from; null when none. */
        private Long projectId;
        /** Set when the contact answered "not now": the day they said to write back, come; then sentOn is that answer's day. */
        private LocalDate writeBackOn;
    }

    /**
     * A skill/technology extracted from opportunities' tech stacks, with how often it appears
     * and the average daily rate of the opportunities requiring it.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SkillTrend {
        private String skill;
        private long count;
        private double averageDailyRate;
    }

    /**
     * Average time, in days, from first contact (opportunity creation) to signature (the last
     * validated interview step) for won opportunities, grouped by the client or ESN dealt with.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ProcessDuration {
        private String group;
        private double averageDays;
        private long count;
    }

    /**
     * Prospection activity on a single day: opportunities created plus interview steps dated that
     * day, used to render an activity heatmap that highlights busy and quiet periods; with how many
     * of each, and the first few of them for the day's card.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ActivityDay {
        private LocalDate date;
        private int count;
        private int opportunities;
        private int interviews;
        private int interactions;
        private int notes;
        /** The first {@code ACTIVITY_ITEMS} of the day, opportunities first. */
        @Builder.Default
        private List<ActivityItem> items = new ArrayList<>();
    }

    /** One opportunity created or interview step held on a day of the heatmap, with the opportunity it belongs to. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ActivityItem {
        /** {@code OPPORTUNITY} or {@code INTERVIEW}. */
        private String kind;
        /** The opportunity's role, or the step's title. */
        private String label;
        private String client;
        private Long projectId;
    }

    /**
     * An active (in-pipeline) opportunity with no activity for a while, surfaced so it can be
     * followed up on or archived. {@code daysSinceActivity} counts days since the last update.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class StaleOpportunity {
        private Long projectId;
        private String role;
        @lombok.ToString.Exclude
        private String clientName;
        private String status;
        private long daysSinceActivity;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UpcomingInterview {
        private Long stepId;
        private Long projectId;
        private String title;
        private String role;
        @lombok.ToString.Exclude
        private String clientName;
        private LocalDateTime date;
    }

    /**
     * The days of this year's validated activity reports, the profile's target (null when none), the year at the
     * pace of its completed months (null in January or early February with no validated days yet), and the days
     * submitted awaiting client validation.
     */
    public record BilledDays(int year, double billed, Integer target, Integer projected, double submitted) {
        public BilledDays(int year, double billed, Integer target, Integer projected) {
            this(year, billed, target, projected, 0.0);
        }
    }

    /** A training's funding request to send: its title and the fund's deadline. */
    public record TrainingFundingDue(Long trainingId, String title, LocalDate deadline) {
    }

    /** A training certification expired or expiring within 30 days. */
    public record ExpiringCertification(Long trainingId, String title, String certification, LocalDate expiresOn, long daysLeft) {
    }

    /** A booked recruiter call scheduled in the next 7 days. */
    public record UpcomingBooking(Long bookingId, String name, String company, java.time.Instant startsAt, Long contactId, Long projectId) {
    }

    /** A sent quote approaching or just past its validity date. */
    public record ExpiringQuote(Long quoteId, String number, String clientName, BigDecimal total, LocalDate validUntil, long daysLeft) {
        @Override
        public String toString() {
            return "ExpiringQuote[quoteId=" + quoteId + ", daysLeft=" + daysLeft + "]";
        }
    }

    /** An active mission whose previous month's activity report is still missing or in draft. */
    public record UnsubmittedReport(Long projectId, String role, String clientName, int year, int month, boolean draft) {
        @Override
        public String toString() {
            return "UnsubmittedReport[projectId=" + projectId + ", year=" + year + ", month=" + month + ", draft=" + draft + "]";
        }
    }

    /** A received client/colleague testimonial waiting for approval. */
    public record PendingTestimonial(Long testimonialId, String authorName, String authorTitle, java.time.Instant receivedAt) {
        @Override
        public String toString() {
            return "PendingTestimonial[testimonialId=" + testimonialId + "]";
        }
    }

    /** Year-to-date actual invoiced revenue (net of credit notes), unpaid receivables, and expenses. */
    public record YtdFinancials(int year, BigDecimal invoicedHt, BigDecimal paidTtc, BigDecimal unpaidTtc,
                                BigDecimal creditNotesHt, BigDecimal expensesTtc) {
    }
}
