package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.StepStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DashboardRemindersTest extends DashboardStatsTestSupport {

    @Test
    void upcomingInterviews_ShouldListThePlannedStepsOfTheComingWeekSoonestFirst() {
        LocalDateTime now = LocalDateTime.of(2026, 10, 26, 9, 0);
        Project mission = activeOpportunity(4L, ProjectStatus.INTERVIEW, now);
        mission.setRole("Java developer");
        InterviewStep later = step(1L, mission, "Client interview", StepStatus.PLANNED, now.plusDays(7));
        InterviewStep sooner = step(2L, mission, "Technical test", StepStatus.PLANNED, now.plusHours(2));
        InterviewStep past = step(3L, mission, "Call", StepStatus.PLANNED, now.minusMinutes(1));
        InterviewStep tooLate = step(4L, mission, "Final", StepStatus.PLANNED, now.plusDays(7).plusMinutes(1));
        InterviewStep unplanned = step(5L, mission, "To plan", StepStatus.TO_PLAN, now.plusDays(1));
        InterviewStep undated = step(6L, mission, "Undated", StepStatus.PLANNED, null);

        assertThat(DashboardReminders.buildUpcomingInterviews(List.of(later, sooner, past, tooLate, unplanned, undated), now))
            .extracting(DashboardStatsDto.UpcomingInterview::getStepId, DashboardStatsDto.UpcomingInterview::getTitle,
                DashboardStatsDto.UpcomingInterview::getRole, DashboardStatsDto.UpcomingInterview::getProjectId)
            .containsExactly(tuple(2L, "Technical test", "Java developer", 4L), tuple(1L, "Client interview", "Java developer", 4L));
    }

    private static InterviewStep step(Long id, Project project, String title, StepStatus status, LocalDateTime date) {
        InterviewStep step = new InterviewStep();
        step.setId(id);
        step.setProject(project);
        step.setTitle(title);
        step.setStatus(status);
        step.setDate(date);
        return step;
    }

    @Test
    void staleOpportunities_ShouldLeaveArchivedOnesOut() {
        LocalDateTime now = LocalDateTime.of(2026, 9, 27, 12, 0);
        Project idle = activeOpportunity(1L, ProjectStatus.CONTACT, now.minusDays(20));
        Project archived = activeOpportunity(2L, ProjectStatus.CONTACT, now.minusDays(20));
        archived.setArchivedAt(now.minusDays(1));

        assertThat(DashboardReminders.buildStaleOpportunities(List.of(idle, archived), now, 7))
            .extracting(stale -> stale.getProjectId()).containsExactly(1L);
    }

    @Test
    void staleOpportunities_ShouldUseTheConfiguredPeriodAtTheExactBoundary() {
        LocalDateTime now = LocalDateTime.of(2026, 9, 27, 12, 0);
        Project old = activeOpportunity(1L, ProjectStatus.CONTACT, now.minusDays(20));
        Project boundary = activeOpportunity(2L, ProjectStatus.INTERVIEW, now.minusDays(7));
        Project recent = activeOpportunity(3L, ProjectStatus.OFFER, now.minusDays(7).plusSeconds(1));
        Project won = activeOpportunity(4L, ProjectStatus.WON, now.minusDays(20));
        Project lost = activeOpportunity(5L, ProjectStatus.LOST, now.minusDays(20));

        assertThat(DashboardReminders.buildStaleOpportunities(List.of(recent, boundary, old, won, lost), now, 7))
            .extracting(DashboardStatsDto.StaleOpportunity::getProjectId)
            .containsExactly(1L, 2L);
    }

    @Test
    void getDashboardStats_ShouldUseTheWorkspacePreferenceForStaleOpportunities() {
        when(freelanceRepository.findInactivityDays(1L)).thenReturn(Optional.of(7));
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(
            activeOpportunity(1L, ProjectStatus.CONTACT, LocalDateTime.now().minusDays(10))));

        assertThat(dashboardStatsService.getDashboardStats(1L, null).getStaleOpportunities())
            .extracting(DashboardStatsDto.StaleOpportunity::getProjectId).containsExactly(1L);
    }

    @Test
    void getDashboardStats_ShouldListSignedMissionsEndingSoon() {
        // Given signed missions ending in ~1 month (within the 6-week window) and others outside it.
        LocalDate today = LocalDate.now();
        Project endingA = wonMission(1L, today.minusMonths(1), 2);   // ends ~+1 month
        Project endingB = wonMission(2L, today, 1);                  // ends ~+1 month
        Project farFuture = wonMission(3L, today, 6);                // ends ~+6 months, excluded
        Project alreadyEnded = wonMission(4L, today.minusMonths(6), 2); // ended in the past, excluded
        Project pending = wonMission(5L, today, 1);
        pending.setStatus(ProjectStatus.INTERVIEW);                   // not signed, excluded
        Project noDates = wonMission(6L, null, null);                 // missing dates, excluded
        Project endedFromItsPage = wonMission(7L, today, 1);          // ended by hand, excluded
        endedFromItsPage.setEndedOn(today);
        endedFromItsPage.setEndReason("The client cut the budget");

        when(projectRepository.findByFreelanceId(1L))
            .thenReturn(List.of(endingA, endingB, farFuture, alreadyEnded, pending, noDates, endedFromItsPage));

        // When
        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        // Then only the two soon-ending signed missions appear, soonest first, with their details.
        List<DashboardStatsDto.MissionEndingSoon> ending = stats.getMissionsEndingSoon();
        assertThat(ending).hasSize(2)
            .extracting(DashboardStatsDto.MissionEndingSoon::getProjectId)
            .containsExactlyInAnyOrder(1L, 2L);
        assertThat(ending).extracting(DashboardStatsDto.MissionEndingSoon::getDaysUntilEnd).isSorted();
        assertThat(ending).allSatisfy(m -> {
            assertThat(m.getDaysUntilEnd()).isBetween(0L, 42L);
            assertThat(m.getEndDate()).isNotNull();
            assertThat(m.getClientName()).isEqualTo("Test Company");
        });
    }

    @Test
    void getDashboardStats_ShouldListStaleActiveOpportunities() {
        // Given active opportunities with varying idle times plus closed/fresh ones to exclude.
        LocalDateTime now = LocalDateTime.now();
        Project veryStale = activeOpportunity(1L, ProjectStatus.CONTACT, now.minusDays(30));
        Project mildlyStale = activeOpportunity(2L, ProjectStatus.INTERVIEW, now.minusDays(15));
        Project fresh = activeOpportunity(3L, ProjectStatus.CONTACT, now.minusDays(3));   // too recent
        Project wonStale = activeOpportunity(4L, ProjectStatus.WON, now.minusDays(40));   // closed, excluded
        Project noActivity = activeOpportunity(5L, ProjectStatus.OFFER, null);            // no timestamp

        when(projectRepository.findByFreelanceId(1L))
            .thenReturn(List.of(veryStale, mildlyStale, fresh, wonStale, noActivity));

        // When
        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        // Then only stale active opportunities appear, most stale first, with their details.
        List<DashboardStatsDto.StaleOpportunity> stale = stats.getStaleOpportunities();
        assertThat(stale).extracting(DashboardStatsDto.StaleOpportunity::getProjectId)
            .containsExactly(1L, 2L);
        assertThat(stale.get(0).getDaysSinceActivity()).isGreaterThanOrEqualTo(stale.get(1).getDaysSinceActivity());
        assertThat(stale.get(0).getStatus()).isEqualTo("CONTACT");
        assertThat(stale.get(0).getClientName()).isEqualTo("Test Company");
    }

    @Test
    void getDashboardStats_ShouldSurfaceRenewalsWithinNoticePeriod() {
        LocalDate today = LocalDate.now();
        testProject.setStatus(ProjectStatus.WON);
        // Monthly renewals starting three months ago: the next one is always under a month out,
        // comfortably inside a 60-day notice window regardless of which day "today" is.
        testProject.setStartDate(today.minusMonths(3));
        testProject.setOrderRenewalInMonths(1);
        testFreelance.setNoticePeriodInDays(60);

        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(testProject));
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        assertThat(stats.getUpcomingRenewals()).hasSize(1);
        assertThat(stats.getUpcomingRenewals().getFirst().getProjectId()).isEqualTo(1L);
        assertThat(stats.getUpcomingRenewals().getFirst().getClientName()).isEqualTo("Test Company");
        assertThat(stats.getUpcomingRenewals().getFirst().getDaysUntilRenewal()).isBetween(0L, 60L);
        assertThat(stats.getUpcomingRenewals().getFirst().getRenewalDate()).isAfterOrEqualTo(today);
    }

    @Test
    void getDashboardStats_ShouldPointOutTheTrainingFundingRequestsDue() {
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of());
        assertThat(dashboardStatsService.getDashboardStats(1L, null).getTrainingFundingDue()).isEmpty();

        TrainingService trainings = org.mockito.Mockito.mock(TrainingService.class);
        List<DashboardStatsDto.TrainingFundingDue> due = List.of(new DashboardStatsDto.TrainingFundingDue(4L, "CKA", LocalDate.now()));
        when(trainings.fundingDue(1L)).thenReturn(due);
        dashboardStatsService.setTrainings(trainings);
        assertThat(dashboardStatsService.getDashboardStats(1L, null).getTrainingFundingDue()).isEqualTo(due);
    }

    @Test
    void getDashboardStats_ShouldGiveARenewalsRateAgainstTheMarketOfItsFirstSkill() {
        LocalDate today = LocalDate.now();
        testProject.setStatus(ProjectStatus.WON);
        testProject.setStartDate(today.minusMonths(3));
        testProject.setOrderRenewalInMonths(1);
        testProject.setTechStack(" Java , Kafka");
        testFreelance.setNoticePeriodInDays(60);
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(testProject));
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        // Without the feed's medians, the renewal comes without the market.
        assertThat(dashboardStatsService.getDashboardStats(1L, null).getUpcomingRenewals().getFirst().getMarket()).isNull();

        OfferRateBenchmarkService benchmarks = org.mockito.Mockito.mock(OfferRateBenchmarkService.class);
        dev.swirlit.indezy.dto.OfferRateMarketDto market = new dev.swirlit.indezy.dto.OfferRateMarketDto(-8, 650, 40, "Java", null);
        when(benchmarks.compare(600, 600, null, "Java")).thenReturn(market);
        dashboardStatsService.setBenchmarks(benchmarks);

        DashboardStatsDto.UpcomingRenewal renewal = dashboardStatsService.getDashboardStats(1L, null).getUpcomingRenewals().getFirst();
        assertThat(renewal.getDailyRate()).isEqualTo(600);
        assertThat(renewal.getMarket()).isEqualTo(market);
        testProject.setTechStack(" ");
        assertThat(dashboardStatsService.market(testProject)).isNull();
        testProject.setTechStack(null);
        assertThat(dashboardStatsService.market(testProject)).isNull();
        testProject.setDailyRate(null);
        assertThat(dashboardStatsService.market(testProject)).isNull();
    }

    @Test
    void getDashboardStats_ShouldNotSurfaceRenewalsBeyondNoticePeriod() {
        LocalDate today = LocalDate.now();
        testProject.setStatus(ProjectStatus.WON);
        // First renewal is three months out, well beyond a 30-day notice window.
        testProject.setStartDate(today);
        testProject.setOrderRenewalInMonths(3);
        testFreelance.setNoticePeriodInDays(30);

        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(testProject));
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        assertThat(stats.getUpcomingRenewals()).isEmpty();
    }

    @Test
    void getDashboardStats_ShouldSurfaceOnThisDayItemsFromPreviousYears() {
        LocalDateTime now = LocalDateTime.now();
        testProject.setCreatedAt(now.minusYears(1));

        Contact contact = new Contact();
        contact.setId(5L);
        contact.setFirstName("Marie");
        contact.setLastName("Dubois");
        contact.setClient(testClient);
        contact.setCreatedAt(now.minusYears(2));

        Project recent = new Project();
        recent.setId(9L);
        recent.setRole("Recent Role");
        recent.setCreatedAt(now.minusMonths(2));

        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(testProject, recent));
        when(contactRepository.findByFreelanceId(1L)).thenReturn(List.of(contact));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        // Two anniversaries (project 1y, contact 2y); the two-month-old project is excluded.
        assertThat(stats.getOnThisDay()).hasSize(2);
        assertThat(stats.getOnThisDay().getFirst().getType()).isEqualTo("PROJECT");
        assertThat(stats.getOnThisDay().getFirst().getId()).isEqualTo(1L);
        assertThat(stats.getOnThisDay().getFirst().getYearsAgo()).isEqualTo(1);
        assertThat(stats.getOnThisDay().get(1).getType()).isEqualTo("CONTACT");
        assertThat(stats.getOnThisDay().get(1).getLabel()).isEqualTo("Marie Dubois");
        assertThat(stats.getOnThisDay().get(1).getSubLabel()).isEqualTo("Test Company");
        assertThat(stats.getOnThisDay().get(1).getYearsAgo()).isEqualTo(2);
    }

    @Test
    void missionsEndingSoon_EndOnTheirLastDay() {
        Project mission = new Project();
        mission.setId(1L);
        mission.setStatus(ProjectStatus.WON);
        mission.setStartDate(LocalDate.of(2026, 1, 1));
        mission.setDurationInMonths(3);

        // Three months from 1 January end on 31 March, as the bench planner says, still listed on that day.
        assertThat(DashboardReminders.buildMissionsEndingSoon(List.of(mission), LocalDate.of(2026, 3, 1)))
            .extracting(DashboardStatsDto.MissionEndingSoon::getEndDate, DashboardStatsDto.MissionEndingSoon::getDaysUntilEnd)
            .containsExactly(tuple(LocalDate.of(2026, 3, 31), 30L));
        assertThat(DashboardReminders.buildBenchPlan(List.of(mission), LocalDate.of(2026, 3, 1)).getEndDate())
            .isEqualTo(LocalDate.of(2026, 3, 31));
        assertThat(DashboardReminders.buildMissionsEndingSoon(List.of(mission), LocalDate.of(2026, 3, 31))).hasSize(1);
        assertThat(DashboardReminders.buildMissionsEndingSoon(List.of(mission), LocalDate.of(2026, 4, 1))).isEmpty();
    }

    @Test
    void renewals_CountEachPeriodFromTheStartAndLeaveOutMissionsOverByThen() {
        Project monthEnd = new Project();
        monthEnd.setId(1L);
        monthEnd.setStatus(ProjectStatus.WON);
        monthEnd.setStartDate(LocalDate.of(2026, 1, 31));
        monthEnd.setOrderRenewalInMonths(1);
        Project ending = new Project();
        ending.setId(2L);
        ending.setStatus(ProjectStatus.WON);
        ending.setStartDate(LocalDate.of(2026, 1, 1));
        ending.setDurationInMonths(3);
        ending.setOrderRenewalInMonths(1);
        Project endedEarly = new Project();
        endedEarly.setId(3L);
        endedEarly.setStatus(ProjectStatus.WON);
        endedEarly.setStartDate(LocalDate.of(2026, 1, 1));
        endedEarly.setOrderRenewalInMonths(1);
        endedEarly.setEndedOn(LocalDate.of(2026, 3, 20));
        Project archived = new Project();
        archived.setId(4L);
        archived.setStatus(ProjectStatus.WON);
        archived.setStartDate(LocalDate.of(2026, 1, 1));
        archived.setOrderRenewalInMonths(1);
        archived.setArchivedAt(LocalDateTime.of(2026, 3, 1, 0, 0));
        List<Project> projects = List.of(monthEnd, ending, endedEarly, archived);

        // On 25 March: the month-end mission renews on the 31st (not the 28th, as February's renewal would give); the
        // others renew on 1 April, after the three-month mission ends (31 March) and after the one ended on the 20th.
        assertThat(DashboardReminders.buildUpcomingRenewals(projects, LocalDate.of(2026, 3, 25), 30))
            .extracting(DashboardStatsDto.UpcomingRenewal::getProjectId, DashboardStatsDto.UpcomingRenewal::getRenewalDate)
            .containsExactly(tuple(1L, LocalDate.of(2026, 3, 31)));
        // On 25 February: the three-month mission still renews on 1 March, before its end.
        assertThat(DashboardReminders.buildUpcomingRenewals(projects, LocalDate.of(2026, 2, 25), 10))
            .extracting(DashboardStatsDto.UpcomingRenewal::getProjectId, DashboardStatsDto.UpcomingRenewal::getRenewalDate)
            .containsExactly(tuple(1L, LocalDate.of(2026, 2, 28)), tuple(2L, LocalDate.of(2026, 3, 1)), tuple(3L, LocalDate.of(2026, 3, 1)));
    }

    @Test
    void onThisDay_FindsTheAnniversaryAcrossNewYear() {
        Project lastWinter = new Project();
        lastWinter.setId(1L);
        lastWinter.setRole("Java lead");
        lastWinter.setCreatedAt(LocalDateTime.of(2024, 12, 30, 9, 0));
        Project comingUp = new Project();
        comingUp.setId(2L);
        comingUp.setRole("Kafka");
        comingUp.setCreatedAt(LocalDateTime.of(2025, 1, 2, 9, 0));
        Project leapDay = new Project();
        leapDay.setId(3L);
        leapDay.setRole("Go");
        leapDay.setCreatedAt(LocalDateTime.of(2024, 2, 29, 9, 0));
        Project lastWeek = new Project();
        lastWeek.setId(4L);
        lastWeek.setRole("New");
        lastWeek.setCreatedAt(LocalDateTime.of(2025, 12, 30, 9, 0));
        List<Project> projects = List.of(lastWinter, comingUp, leapDay, lastWeek);

        // On 1 January 2026: a year after 30 December 2024, and a year before 2 January 2025's anniversary tomorrow.
        assertThat(DashboardReminders.buildOnThisDay(projects, List.of(), LocalDate.of(2026, 1, 1)))
            .extracting(DashboardStatsDto.OnThisDayItem::getId, DashboardStatsDto.OnThisDayItem::getYearsAgo)
            .containsExactlyInAnyOrder(tuple(1L, 1), tuple(2L, 1));
        // On 31 December 2025: 2 January 2025 comes round in two days, 30 December 2024 was yesterday.
        assertThat(DashboardReminders.buildOnThisDay(projects, List.of(), LocalDate.of(2025, 12, 31)))
            .extracting(DashboardStatsDto.OnThisDayItem::getId, DashboardStatsDto.OnThisDayItem::getYearsAgo)
            .containsExactlyInAnyOrder(tuple(1L, 1), tuple(2L, 1));
        // A 29 February comes round on the 28th in other years.
        assertThat(DashboardReminders.buildOnThisDay(projects, List.of(), LocalDate.of(2027, 3, 4)))
            .extracting(DashboardStatsDto.OnThisDayItem::getId, DashboardStatsDto.OnThisDayItem::getYearsAgo).isEmpty();
        assertThat(DashboardReminders.buildOnThisDay(projects, List.of(), LocalDate.of(2027, 3, 3)))
            .extracting(DashboardStatsDto.OnThisDayItem::getId, DashboardStatsDto.OnThisDayItem::getYearsAgo)
            .containsExactly(tuple(3L, 3));
    }

    @Test
    void getDashboardStats_ShouldNotSurfaceOnThisDayItemsOutsideTheWindow() {
        testProject.setCreatedAt(LocalDateTime.now().minusYears(1).minusDays(10));

        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(testProject));
        when(contactRepository.findByFreelanceId(1L)).thenReturn(List.of());

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        assertThat(stats.getOnThisDay()).isEmpty();
    }

    @Test
    void getDashboardStats_ShouldSurfaceContactsDormantForSixMonthsOrMore() {
        Contact dormant = new Contact();
        dormant.setId(3L);
        dormant.setFirstName("Old");
        dormant.setLastName("Contact");
        dormant.setClient(testClient);
        dormant.setUpdatedAt(LocalDateTime.now().minusMonths(8));

        Contact active = new Contact();
        active.setId(4L);
        active.setFirstName("Fresh");
        active.setLastName("Contact");
        active.setUpdatedAt(LocalDateTime.now().minusMonths(1));

        Contact refused = new Contact();
        refused.setId(5L);
        refused.setFirstName("Refused");
        refused.setDoNotContact(true);
        refused.setUpdatedAt(LocalDateTime.now().minusMonths(9));
        Contact erased = new Contact();
        erased.setId(6L);
        erased.setFirstName("Erased");
        erased.setAnonymizedAt(LocalDateTime.now().minusMonths(7));
        erased.setUpdatedAt(LocalDateTime.now().minusMonths(7));

        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of());
        when(contactRepository.findByFreelanceId(1L)).thenReturn(List.of(dormant, active, refused, erased));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        assertThat(stats.getDormantContacts()).hasSize(1);
        assertThat(stats.getDormantContacts().getFirst().getId()).isEqualTo(3L);
        assertThat(stats.getDormantContacts().getFirst().getName()).isEqualTo("Old Contact");
        assertThat(stats.getDormantContacts().getFirst().getClientName()).isEqualTo("Test Company");
        assertThat(stats.getDormantContacts().getFirst().getMonthsSinceActivity()).isGreaterThanOrEqualTo(6L);
    }

    @Test
    void getDashboardStats_ShouldCountARecentExchangeAsActivity() {
        Contact written = new Contact();
        written.setId(5L);
        written.setFirstName("Written");
        written.setUpdatedAt(LocalDateTime.now().minusMonths(9));
        Contact silent = new Contact();
        silent.setId(6L);
        silent.setFirstName("Silent");
        silent.setUpdatedAt(LocalDateTime.now().minusMonths(9));

        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of());
        when(contactRepository.findByFreelanceId(1L)).thenReturn(List.of(written, silent));
        when(contactInteractionService.lastContactedInWorkspace(1L)).thenReturn(Map.of(
            5L, LocalDate.now().minusDays(10), 6L, LocalDate.now().minusYears(2)));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        assertThat(stats.getDormantContacts()).extracting(DashboardStatsDto.DormantContact::getId).containsExactly(6L);
        assertThat(stats.getDormantContacts().getFirst().getMonthsSinceActivity()).isEqualTo(9L);
    }

    @Test
    void coversNullStatusNullClientsBenchPlanEdgeCasesAndDormantFallbacks() {
        LocalDate today = LocalDate.of(2026, 6, 15);
        LocalDateTime now = today.atTime(10, 0);

        // Stale opportunity with null status skipped; stale with null client keeps null clientName
        Project nullStatus = new Project();
        nullStatus.setId(10L);
        nullStatus.setStatus(null);
        nullStatus.setUpdatedAt(now.minusDays(30));
        Project noClient = new Project();
        noClient.setId(11L);
        noClient.setStatus(ProjectStatus.CONTACT);
        noClient.setUpdatedAt(now.minusDays(30));
        assertThat(DashboardReminders.buildStaleOpportunities(List.of(nullStatus, noClient), now, 7))
            .singleElement().satisfies(s -> assertThat(s.getClientName()).isNull());

        // BenchPlan: open-ended returns null; >12w returns null; 2 overlapping missions + archived/future/no-start/past + earlier createdAt
        Project openEnded = new Project();
        openEnded.setStatus(ProjectStatus.WON);
        openEnded.setStartDate(today.minusMonths(1));
        assertThat(DashboardReminders.buildBenchPlan(List.of(openEnded), today)).isNull();

        Project farWon = new Project();
        farWon.setStatus(ProjectStatus.WON);
        farWon.setStartDate(today.minusDays(5));
        farWon.setDurationInMonths(6);
        assertThat(DashboardReminders.buildBenchPlan(List.of(farWon), today)).isNull();

        Project archivedWon = new Project();
        archivedWon.setStatus(ProjectStatus.WON);
        archivedWon.setArchivedAt(now);
        Project noStartWon = new Project();
        noStartWon.setStatus(ProjectStatus.WON);
        Project futureWon = new Project();
        futureWon.setStatus(ProjectStatus.WON);
        futureWon.setStartDate(today.plusDays(5));
        Project pastWon = new Project();
        pastWon.setStatus(ProjectStatus.WON);
        pastWon.setStartDate(today.minusMonths(6));
        pastWon.setDurationInMonths(1);
        Project longer = new Project();
        longer.setId(21L);
        longer.setStatus(ProjectStatus.WON);
        longer.setStartDate(today.minusDays(10));
        longer.setDurationInMonths(2);
        Project shorter = new Project();
        shorter.setId(22L);
        shorter.setStatus(ProjectStatus.WON);
        shorter.setStartDate(today.minusDays(10));
        shorter.setDurationInMonths(1);
        Project oppRecent = new Project();
        oppRecent.setStatus(ProjectStatus.INTERVIEW);
        oppRecent.setCreatedAt(now.minusHours(1));
        Project oppOlder = new Project();
        oppOlder.setStatus(ProjectStatus.CONTACT);
        oppOlder.setCreatedAt(now.minusDays(10));
        Project oppNoDate = new Project();
        oppNoDate.setStatus(ProjectStatus.OFFER);
        Project oppArchived = new Project();
        oppArchived.setStatus(ProjectStatus.CONTACT);
        oppArchived.setArchivedAt(now);

        DashboardStatsDto.BenchPlan plan = DashboardReminders.buildBenchPlan(
            List.of(archivedWon, noStartWon, futureWon, pastWon, longer, shorter, oppRecent, oppOlder, oppNoDate, oppArchived), today);
        assertThat(plan).isNotNull();
        assertThat(plan.getProjectId()).isEqualTo(21L);

        // Renewals with null/zero orderRenewalInMonths & null startDate skipped
        Project noRenew = new Project();
        noRenew.setStatus(ProjectStatus.WON);
        noRenew.setStartDate(today);
        Project zeroRenew = new Project();
        zeroRenew.setStatus(ProjectStatus.WON);
        zeroRenew.setStartDate(today);
        zeroRenew.setOrderRenewalInMonths(0);
        Project noStartRenew = new Project();
        noStartRenew.setStatus(ProjectStatus.WON);
        noStartRenew.setOrderRenewalInMonths(1);
        assertThat(DashboardReminders.buildUpcomingRenewals(List.of(noRenew, zeroRenew, noStartRenew), today, 30)).isEmpty();

        // Upcoming interview with null client; dormant contacts with createdAt fallback, null dates + exchange, and all-null skipped
        InterviewStep noClientStep = step(99L, noClient, "Call", StepStatus.PLANNED, now.plusHours(1));
        assertThat(DashboardReminders.buildUpcomingInterviews(List.of(noClientStep), now))
            .singleElement().satisfies(ui -> assertThat(ui.getClientName()).isNull());

        Contact createdOnly = new Contact();
        createdOnly.setId(80L);
        createdOnly.setCreatedAt(now.minusMonths(8));
        Contact exchangeOnly = new Contact();
        exchangeOnly.setId(81L);
        Contact allNull = new Contact();
        allNull.setId(82L);
        assertThat(DashboardReminders.buildDormantContacts(
            List.of(createdOnly, exchangeOnly, allNull), Map.of(81L, today.minusMonths(7)), now))
            .extracting(DashboardStatsDto.DormantContact::getId)
            .containsExactlyInAnyOrder(80L, 81L);
    }
}
