package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DashboardStatsDto;
import org.springframework.beans.factory.annotation.Autowired;
import dev.swirlit.indezy.dto.OfferRateMarketDto;
import dev.swirlit.indezy.constants.UserPreferenceDefaults;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.ZoneId;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Orchestrates the aggregated dashboard statistics for a freelance: loads the data (projects,
 * contacts, interview steps, freelance settings) and delegates the per-metric computations to
 * {@link DashboardReminders} and {@link DashboardAnalytics}. Kept separate from {@link ProjectService} so the read-only
 * analytics concern stays cohesive and independent of project CRUD.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DashboardStatsService {

    /** The zone dates are told in: the workspace's days are French days, whatever the container's zone. */
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private final ProjectRepository projectRepository;
    private final FreelanceRepository freelanceRepository;
    private final ContactRepository contactRepository;
    private final InterviewStepRepository interviewStepRepository;
    private final ContactInteractionService contactInteractionService;
    private final InvoiceService invoiceService;
    private final PurchaseOrderService purchaseOrderService;
    private final ComplianceDocumentService complianceDocumentService;
    private final BilledDaysService billedDaysService;
    private OfferRateBenchmarkService benchmarks;
    private TrainingService trainings;
    private ContributionService contributionService;
    private TaxCalendarService taxCalendarService;
    private Clock clock = Clock.systemUTC();
    private dev.swirlit.indezy.repository.ContactInteractionRepository contactInteractionRepository;
    private dev.swirlit.indezy.repository.ProjectNoteRepository projectNoteRepository;

    @Autowired(required = false)
    void setClock(Clock clockBean) {
        if (clockBean != null) {
            this.clock = clockBean;
        }
    }

    @Autowired(required = false)
    void setTaxServices(ContributionService contributions, TaxCalendarService taxCalendar) {
        this.contributionService = contributions;
        this.taxCalendarService = taxCalendar;
    }

    @Autowired(required = false)
    void setHeatmapRepositories(dev.swirlit.indezy.repository.ContactInteractionRepository interactionsRepo,
                                dev.swirlit.indezy.repository.ProjectNoteRepository notesRepo) {
        this.contactInteractionRepository = interactionsRepo;
        this.projectNoteRepository = notesRepo;
    }

    /** Notice period applied when the freelance has not configured one. */
    private static final int DEFAULT_NOTICE_PERIOD_DAYS = 30;

    /**
     * Dashboard statistics of a workspace. With a season, every opportunity-based metric only
     * considers that season's opportunities (and their interview steps); contact reminders stay
     * workspace-wide.
     */
    @Transactional(readOnly = true)
    public DashboardStatsDto getDashboardStats(Long freelanceId, Long seasonId) {
        log.debug("Getting dashboard stats for freelance: {} (season: {})", freelanceId, seasonId);

        List<Project> projects = seasonId != null ?
            projectRepository.findByFreelanceIdAndSeasonId(freelanceId, seasonId) :
            projectRepository.findByFreelanceId(freelanceId);

        long totalProjects = projects.size();
        double averageDailyRate = projects.stream()
            .filter(DashboardStatsService::hasPositiveDailyRate)
            .mapToInt(Project::getDailyRate)
            .average()
            .orElse(0);
        long wonProjects = countWithStatus(projects, ProjectStatus.WON);
        OptionalDouble obtainedRate = projects.stream()
            .filter(p -> ProjectStatus.WON.equals(p.getStatus()) && hasPositiveDailyRate(p))
            .mapToInt(Project::getDailyRate)
            .average();
        long lostProjects = countWithStatus(projects, ProjectStatus.LOST) + countWithStatus(projects, ProjectStatus.WITHDRAWN);
        long activeProjects = totalProjects - wonProjects - lostProjects;

        Map<String, Long> projectsByStatus = countsByEnum(ProjectStatus.values(), projects, Project::getStatus);
        Map<String, Long> projectsByWorkMode = countsByEnum(WorkMode.values(), projects, Project::getWorkMode);

        // Lost-reason breakdown (only lost opportunities that carry a reason)
        Map<String, Long> lostReasonsBreakdown = new LinkedHashMap<>();
        for (LostReason reason : LostReason.values()) {
            lostReasonsBreakdown.put(reason.name(), 0L);
        }
        projects.stream()
            .filter(p -> p.getStatus() != null && p.getStatus().isRefused() && p.getLostReason() != null)
            .forEach(p -> lostReasonsBreakdown.merge(p.getLostReason().name(), 1L, Long::sum));

        List<DashboardStatsDto.DailyRateRange> dailyRateRanges = buildDailyRateRanges(projects);

        // Accepted missions only: what they are worth over their whole period, and what they still bring from today.
        // Today in France, as invoices and activity reports are dated, whatever the container's zone.
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        List<Project> missions = projects.stream().filter(p -> ProjectStatus.WON.equals(p.getStatus())).toList();
        double totalRevenue = missions.stream().mapToDouble(Project::missionValue).sum();
        double forecastRevenue = missions.stream().mapToDouble(p -> p.missionValueFrom(today)).sum();

        long[] bench = DashboardAnalytics.buildBenchStats(projects);

        // Notice period drives how early upcoming contract renewals are surfaced; reversion rate powers net target estimates
        Freelance workspaceFreelance = freelanceRepository.findById(freelanceId).orElse(null);
        int noticePeriodInDays = workspaceFreelance != null && workspaceFreelance.getNoticePeriodInDays() != null &&
            workspaceFreelance.getNoticePeriodInDays() > 0 ?
            workspaceFreelance.getNoticePeriodInDays() : DEFAULT_NOTICE_PERIOD_DAYS;
        Double reversionRate = workspaceFreelance != null ? workspaceFreelance.getReversionRate() : null;

        List<Contact> contacts = contactRepository.findByFreelanceId(freelanceId);
        int inactivityDays = freelanceRepository.findInactivityDays(freelanceId)
            .orElse(UserPreferenceDefaults.INACTIVITY_DAYS);
        int followUpDays = freelanceRepository.findFollowUpDays(freelanceId).orElse(UserPreferenceDefaults.FOLLOW_UP_DAYS);

        List<InterviewStep> validatedSteps = inSeason(
            interviewStepRepository.findByFreelanceIdAndStatus(freelanceId, StepStatus.VALIDATED), seasonId);
        Map<Long, LocalDateTime> signatures = DashboardAnalytics.signatureDates(validatedSteps);
        LocalDate heatmapFrom = today.minusDays(DashboardAnalytics.HEATMAP_WINDOW_DAYS + 6L);
        List<InterviewStep> heatmapSteps = inSeason(interviewStepRepository.findByFreelanceIdAndDateBetween(
            freelanceId,
            heatmapFrom.atStartOfDay(),
            today.plusDays(1).atStartOfDay()), seasonId);
        List<dev.swirlit.indezy.model.ContactInteraction> heatmapInteractions = contactInteractionRepository == null ? List.of() :
            contactInteractionRepository.findByContactFreelanceIdAndOccurredOnBetween(freelanceId, heatmapFrom, today).stream()
                .filter(i -> seasonId == null || (i.getProject() != null && i.getProject().getSeason() != null &&
                    seasonId.equals(i.getProject().getSeason().getId())))
                .toList();
        List<dev.swirlit.indezy.model.ProjectNote> heatmapNotes = projectNoteRepository == null ? List.of() :
            projectNoteRepository.findByFreelanceId(freelanceId).stream()
                .filter(n -> seasonId == null || (n.getProject() != null && n.getProject().getSeason() != null &&
                    seasonId.equals(n.getProject().getSeason().getId())))
                .toList();

        LocalDateTime now = LocalDateTime.now(clock.withZone(PARIS));
        List<InterviewStep> upcomingSteps = inSeason(interviewStepRepository.findByFreelanceIdAndDateBetween(
            freelanceId, now, now.plusDays(DashboardReminders.UPCOMING_INTERVIEW_DAYS)), seasonId);

        return DashboardStatsDto.builder()
            .totalProjects(totalProjects)
            .averageDailyRate(averageDailyRate)
            .targetDailyRate(freelanceRepository.findTargetDailyRate(freelanceId).orElse(null))
            .reversionRate(reversionRate)
            .billedDays(billedDaysService.ofYear(freelanceId, today))
            .averageObtainedDailyRate(obtainedRate.isPresent() ? obtainedRate.getAsDouble() : null)
            .totalEstimatedRevenue(totalRevenue)
            .forecastRevenue(forecastRevenue)
            .activeProjects(activeProjects)
            .wonProjects(wonProjects)
            .lostProjects(lostProjects)
            .totalBenchDays(bench[0])
            .benchPeriods(bench[1])
            .estimatedBenchCost(bench[0] * averageDailyRate)
            .projectsByStatus(projectsByStatus)
            .projectsByWorkMode(projectsByWorkMode)
            .lostReasonsBreakdown(lostReasonsBreakdown)
            .dailyRateRanges(dailyRateRanges)
            .sourceRoi(DashboardAnalytics.buildSourceRoiRanking(projects))
            .dailyRateEvolution(DashboardAnalytics.buildDailyRateEvolution(projects))
            .conversionFunnel(DashboardAnalytics.buildConversionFunnel(projects))
            .funnelBySource(DashboardAnalytics.buildFunnelBreakdown(projects,
                p -> p.getSource() != null ? p.getSource().getName() : null))
            .funnelByClientType(DashboardAnalytics.buildFunnelBreakdown(projects,
                p -> p.getMiddleman() != null ? "INTERMEDIARY" : "DIRECT"))
            .funnelByEsn(DashboardAnalytics.buildFunnelBreakdown(projects,
                p -> p.getMiddleman() != null ? p.getMiddleman().getCompanyName() : null))
            .missionsEndingSoon(DashboardReminders.buildMissionsEndingSoon(projects, today))
            .benchPlan(DashboardReminders.buildBenchPlan(projects, today))
            .staleOpportunities(DashboardReminders.buildStaleOpportunities(
                projects, now, inactivityDays))
            .upcomingRenewals(DashboardReminders.buildUpcomingRenewals(projects, today, noticePeriodInDays, this::market))
            .onThisDay(DashboardReminders.buildOnThisDay(projects, contacts, today))
            .dormantContacts(DashboardReminders.buildDormantContacts(contacts,
                contactInteractionService.lastContactedInWorkspace(freelanceId), now))
            .upcomingInterviews(DashboardReminders.buildUpcomingInterviews(upcomingSteps, now))
            .followUpsDue(contactInteractionService.followUpsDue(freelanceId, followUpDays, today))
            .statusSuggestions(contactInteractionService.statusSuggestions(freelanceId, today))
            .overdueInvoices(invoiceService.overdue(freelanceId))
            .purchaseOrderAlerts(purchaseOrderService.alerts(freelanceId))
            .expiringDocuments(complianceDocumentService.expiring(freelanceId))
            .trainingFundingDue(trainings == null ? List.of() : trainings.fundingDue(freelanceId))
            .expiringCertifications(trainings == null ? List.of() : trainings.expiringCertifications(freelanceId))
            .taxReminders(buildTaxReminders(freelanceId, today))
            .skillTrends(DashboardAnalytics.buildSkillTrends(projects))
            .processDurations(DashboardAnalytics.buildProcessDurations(projects, signatures))
            .trends(DashboardTrends.build(projects, heatmapSteps, signatures, today))
            .activityHeatmap(DashboardAnalytics.buildActivityHeatmap(projects, heatmapSteps, heatmapInteractions, heatmapNotes, today))
            .build();
    }

    private static long countWithStatus(List<Project> projects, ProjectStatus status) {
        return projects.stream().filter(p -> status.equals(p.getStatus())).count();
    }

    /** Counts per enum value (every value present, zero included), ignoring projects without one. */
    private static <E extends Enum<E>> Map<String, Long> countsByEnum(
            E[] values, List<Project> projects, Function<Project, E> classifier) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (E value : values) {
            counts.put(value.name(), 0L);
        }
        for (Project project : projects) {
            E value = classifier.apply(project);
            if (value != null) {
                counts.merge(value.name(), 1L, Long::sum);
            }
        }
        return counts;
    }

    /** Keeps the steps of the season's opportunities; all steps when no season is selected. */
    private static List<InterviewStep> inSeason(List<InterviewStep> steps, Long seasonId) {
        if (seasonId == null) {
            return steps;
        }
        return steps.stream()
            .filter(step -> step.getProject() != null && step.getProject().getSeason() != null &&
                seasonId.equals(step.getProject().getSeason().getId()))
            .toList();
    }

    private static boolean hasPositiveDailyRate(Project project) {
        return project.getPricingKind() != dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT &&
            project.getDailyRate() != null && project.getDailyRate() > 0;
    }

    /** Collects TO_DECLARE URSSAF periods and tax calendar deadlines falling within the next 30 days. */
    private List<DashboardStatsDto.TaxReminder> buildTaxReminders(Long freelanceId, LocalDate today) {
        java.util.ArrayList<DashboardStatsDto.TaxReminder> reminders = new java.util.ArrayList<>();
        if (contributionService != null) {
            List<Integer> years = today.getMonthValue() == 1 ? List.of(today.getYear() - 1, today.getYear()) : List.of(today.getYear());
            for (int year : years) {
                ContributionService.Estimate estimate = contributionService.estimate(freelanceId, year);
                for (ContributionService.Period period : estimate.periods()) {
                    if (period.state() == ContributionService.PeriodState.TO_DECLARE) {
                        String label = period.from().toString() + ".." + period.to().toString();
                        reminders.add(new DashboardStatsDto.TaxReminder("URSSAF", period.dueOn(), false, period.contributions(), label));
                    }
                }
            }
        }
        if (taxCalendarService != null) {
            LocalDate horizon = today.plusDays(30);
            for (TaxCalendarService.Deadline deadline : taxCalendarService.upcoming(freelanceId)) {
                if (!deadline.dueOn().isAfter(horizon)) {
                    String label = deadline.covers() == null ? null : deadline.covers().toString();
                    reminders.add(new DashboardStatsDto.TaxReminder(deadline.kind().name(), deadline.dueOn(), deadline.monthOnly(),
                        deadline.amount(), label));
                }
            }
        }
        reminders.sort(java.util.Comparator.comparing(DashboardStatsDto.TaxReminder::getDueOn));
        return reminders;
    }

    private List<DashboardStatsDto.DailyRateRange> buildDailyRateRanges(List<Project> projects) {
        Map<Integer, Long> counts = new TreeMap<>();
        for (Project project : projects) {
            if (hasPositiveDailyRate(project)) {
                counts.merge(project.getDailyRate(), 1L, Long::sum);
            }
        }
        return counts.entrySet().stream()
            .map(entry -> DashboardStatsDto.DailyRateRange.builder()
                .label(entry.getKey().toString())
                .count(entry.getValue())
                .build())
            .toList();
    }

    /** Optional: without the training record, no funding request is pointed out. */
    @Autowired(required = false)
    void setTrainings(TrainingService trainings) {
        this.trainings = trainings;
    }

    /** Optional: without the offer feed's medians, renewals come without the market. */
    @Autowired(required = false)
    void setBenchmarks(OfferRateBenchmarkService benchmarks) {
        this.benchmarks = benchmarks;
    }

    /** The mission's rate against the market median of its first skill, in all of France. */
    OfferRateMarketDto market(Project project) {
        if (benchmarks == null || project.getDailyRate() == null || project.getTechStack() == null) {
            return null;
        }
        String firstSkill = project.getTechStack().split(",")[0].strip();
        return firstSkill.isEmpty() ? null : benchmarks.compare(project.getDailyRate(), project.getDailyRate(), null, firstSkill);
    }
}
