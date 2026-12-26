package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.StepStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DashboardAnalyticsTest extends DashboardStatsTestSupport {

    @Test
    void getDashboardStats_ShouldRankSourcesBySignedContracts() {
        // Given LinkedIn with 1 won out of 2, and Malt with 1 won out of 1.
        Source linkedin = new Source();
        linkedin.setId(10L);
        linkedin.setName("LinkedIn");
        Source malt = new Source();
        malt.setId(11L);
        malt.setName("Malt");

        Project linkedinWon = new Project();
        linkedinWon.setSource(linkedin);
        linkedinWon.setStatus(ProjectStatus.WON);
        Project linkedinLost = new Project();
        linkedinLost.setSource(linkedin);
        linkedinLost.setStatus(ProjectStatus.LOST);
        Project maltWon = new Project();
        maltWon.setSource(malt);
        maltWon.setStatus(ProjectStatus.WON);

        when(projectRepository.findByFreelanceId(1L))
                .thenReturn(List.of(linkedinWon, linkedinLost, maltWon));

        // When
        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        // Then both have one signed contract, but Malt's higher conversion rate ranks it first.
        List<DashboardStatsDto.SourceRoi> roi = stats.getSourceRoi();
        assertThat(roi).hasSize(2);
        assertThat(roi.get(0).getSourceName()).isEqualTo("Malt");
        assertThat(roi.get(0).getWonProjects()).isEqualTo(1L);
        assertThat(roi.get(0).getTotalProjects()).isEqualTo(1L);
        assertThat(roi.get(0).getConversionRate()).isEqualTo(100.0);
        assertThat(roi.get(1).getSourceName()).isEqualTo("LinkedIn");
        assertThat(roi.get(1).getTotalProjects()).isEqualTo(2L);
        assertThat(roi.get(1).getConversionRate()).isEqualTo(50.0);
    }

    @Test
    void getDashboardStats_ShouldBuildDailyRateEvolutionByYear() {
        // Given two 2024 projects (asked 600/700, obtained 620/680) and one 2025 project.
        Project p2024a = new Project();
        p2024a.setStartDate(LocalDate.of(2024, 3, 1));
        p2024a.setAskedDailyRate(600);
        p2024a.setDailyRate(620);
        Project p2024b = new Project();
        p2024b.setStartDate(LocalDate.of(2024, 9, 1));
        p2024b.setAskedDailyRate(700);
        p2024b.setDailyRate(680);
        Project p2025 = new Project();
        p2025.setStartDate(LocalDate.of(2025, 1, 1));
        p2025.setDailyRate(750);

        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(p2024a, p2024b, p2025));

        // When
        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        // Then years are ordered ascending with averaged rates; 2025 has no asked rate.
        List<DashboardStatsDto.DailyRateEvolution> evolution = stats.getDailyRateEvolution();
        assertThat(evolution).hasSize(2);
        assertThat(evolution.get(0).getPeriod()).isEqualTo("2024");
        assertThat(evolution.get(0).getAverageAskedRate()).isEqualTo(650.0);
        assertThat(evolution.get(0).getAverageObtainedRate()).isEqualTo(650.0);
        assertThat(evolution.get(0).getProjectCount()).isEqualTo(2L);
        assertThat(evolution.get(1).getPeriod()).isEqualTo("2025");
        assertThat(evolution.get(1).getAverageAskedRate()).isZero();
        assertThat(evolution.get(1).getAverageObtainedRate()).isEqualTo(750.0);
    }

    @Test
    void getDashboardStats_ShouldComputeBenchTimeBetweenSignedMissions() {
        // Given two signed missions: Jan-Apr 2024 (3 months) then Jun 2024 (1 month).
        // Bench = 2024-04-01 -> 2024-06-01 = 61 days. A third, overlapping mission adds none.
        Project first = new Project();
        first.setStatus(ProjectStatus.WON);
        first.setStartDate(LocalDate.of(2024, 1, 1));
        first.setDurationInMonths(3);
        Project second = new Project();
        second.setStatus(ProjectStatus.WON);
        second.setStartDate(LocalDate.of(2024, 6, 1));
        second.setDurationInMonths(1);
        Project overlapping = new Project();
        overlapping.setStatus(ProjectStatus.WON);
        overlapping.setStartDate(LocalDate.of(2024, 6, 15));
        overlapping.setDurationInMonths(2);
        // A non-signed project is ignored even though it has dates.
        Project pending = new Project();
        pending.setStatus(ProjectStatus.INTERVIEW);
        pending.setStartDate(LocalDate.of(2025, 1, 1));
        pending.setDurationInMonths(6);

        List.of(first, second, overlapping, pending).forEach(p -> p.setDailyRate(500));
        when(projectRepository.findByFreelanceId(1L))
                .thenReturn(List.of(first, second, overlapping, pending));

        // When
        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        // Then a single 61-day bench period, costed at the average daily rate.
        assertThat(stats.getTotalBenchDays()).isEqualTo(61L);
        assertThat(stats.getBenchPeriods()).isEqualTo(1L);
        assertThat(stats.getEstimatedBenchCost()).isEqualTo(61 * 500.0);
    }

    @Test
    void getDashboardStats_ShouldBreakDownFunnelBySourceClientTypeAndEsn() {
        // Given sources, an ESN, and four opportunities mixing direct and intermediated deals.
        Source linkedin = new Source();
        linkedin.setName("LinkedIn");
        Source malt = new Source();
        malt.setName("Malt");
        Client esn = new Client();
        esn.setCompanyName("AcmeESN");
        esn.setIsFinal(false);

        Project linkedinWon = new Project();          // direct, LinkedIn, won
        linkedinWon.setSource(linkedin);
        linkedinWon.setStatus(ProjectStatus.WON);
        Project linkedinApplied = new Project();        // direct, LinkedIn, applied
        linkedinApplied.setSource(linkedin);
        linkedinApplied.setStatus(ProjectStatus.CONTACT);
        Project maltViaEsn = new Project();             // intermediated, Malt, interview
        maltViaEsn.setSource(malt);
        maltViaEsn.setMiddleman(esn);
        maltViaEsn.setStatus(ProjectStatus.INTERVIEW);
        Project esnWonNoSource = new Project();          // intermediated, no source, won
        esnWonNoSource.setMiddleman(esn);
        esnWonNoSource.setStatus(ProjectStatus.WON);

        when(projectRepository.findByFreelanceId(1L))
            .thenReturn(List.of(linkedinWon, linkedinApplied, maltViaEsn, esnWonNoSource));

        // When
        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        // Then by source: groups ordered by name; the source-less project is skipped.
        assertThat(stats.getFunnelBySource())
            .extracting(DashboardStatsDto.FunnelBreakdown::getGroup)
            .containsExactly("LinkedIn", "Malt");
        assertThat(stats.getFunnelBySource().get(0).getStages())
            .extracting(DashboardStatsDto.ConversionFunnelStage::getCount)
            .containsExactly(2L, 1L, 1L, 1L);

        // And by client type: DIRECT (no ESN) vs INTERMEDIARY (through an ESN).
        assertThat(stats.getFunnelByClientType())
            .extracting(DashboardStatsDto.FunnelBreakdown::getGroup)
            .containsExactly("DIRECT", "INTERMEDIARY");
        assertThat(stats.getFunnelByClientType().get(1).getStages())
            .extracting(DashboardStatsDto.ConversionFunnelStage::getCount)
            .containsExactly(2L, 2L, 1L, 1L);

        // And by ESN: only intermediated opportunities are grouped under the ESN name.
        assertThat(stats.getFunnelByEsn())
            .extracting(DashboardStatsDto.FunnelBreakdown::getGroup)
            .containsExactly("AcmeESN");
        assertThat(stats.getFunnelByEsn().get(0).getStages())
            .extracting(DashboardStatsDto.ConversionFunnelStage::getCount)
            .containsExactly(2L, 2L, 1L, 1L);
    }

    @Test
    void getDashboardStats_ShouldRankSkillTrendsByFrequencyWithAverageRate() {
        Project p1 = new Project();
        p1.setId(1L);
        p1.setTechStack("Java, Spring Boot, PostgreSQL");
        p1.setDailyRate(600);
        Project p2 = new Project();
        p2.setId(2L);
        p2.setTechStack("java, Angular");
        p2.setDailyRate(800);
        Project p3 = new Project();
        p3.setId(3L);
        p3.setTechStack("Angular, TypeScript");
        p3.setDailyRate(500);

        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(p1, p2, p3));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        DashboardStatsDto.SkillTrend java = stats.getSkillTrends().stream()
            .filter(t -> t.getSkill().equalsIgnoreCase("java")).findFirst().orElseThrow();
        assertThat(java.getSkill()).isEqualTo("Java");
        assertThat(java.getCount()).isEqualTo(2);
        assertThat(java.getAverageDailyRate()).isEqualTo(700.0);

        DashboardStatsDto.SkillTrend angular = stats.getSkillTrends().stream()
            .filter(t -> t.getSkill().equalsIgnoreCase("angular")).findFirst().orElseThrow();
        assertThat(angular.getCount()).isEqualTo(2);
        assertThat(angular.getAverageDailyRate()).isEqualTo(650.0);

        // The two-occurrence skills rank above the single-occurrence ones.
        assertThat(stats.getSkillTrends().getFirst().getCount()).isEqualTo(2);
    }

    @Test
    void getDashboardStats_ShouldCountTheSpellingsOfASkillAsOne() {
        Project p1 = new Project();
        p1.setTechStack("JS, Postgres");
        p1.setDailyRate(600);
        Project p2 = new Project();
        p2.setTechStack("javascript, PostgreSQL, Spring-Boot");
        p2.setDailyRate(700);
        Project p3 = new Project();
        p3.setTechStack("SpringBoot");

        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(p1, p2, p3));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        assertThat(stats.getSkillTrends()).extracting(DashboardStatsDto.SkillTrend::getSkill, DashboardStatsDto.SkillTrend::getCount)
            .containsExactlyInAnyOrder(tuple("JavaScript", 2L), tuple("PostgreSQL", 2L), tuple("Spring Boot", 2L));
    }

    @Test
    void getDashboardStats_ShouldAverageProcessDurationByCounterparty() {
        dev.swirlit.indezy.model.Client middleman = new dev.swirlit.indezy.model.Client();
        middleman.setId(9L);
        middleman.setCompanyName("ESN One");

        Project won = new Project();
        won.setId(50L);
        won.setStatus(ProjectStatus.WON);
        won.setClient(testClient);
        won.setMiddleman(middleman);
        won.setCreatedAt(LocalDateTime.now().minusDays(20));

        InterviewStep validated = new InterviewStep();
        validated.setStatus(StepStatus.VALIDATED);
        validated.setDate(LocalDateTime.now().minusDays(5));
        validated.setProject(won);

        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(won));
        when(interviewStepRepository.findByFreelanceIdAndStatus(1L, StepStatus.VALIDATED))
            .thenReturn(List.of(validated));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        // Signed 15 days after first contact, grouped under the ESN.
        assertThat(stats.getProcessDurations()).hasSize(1);
        assertThat(stats.getProcessDurations().getFirst().getGroup()).isEqualTo("ESN One");
        assertThat(stats.getProcessDurations().getFirst().getCount()).isEqualTo(1);
        assertThat(stats.getProcessDurations().getFirst().getAverageDays()).isEqualTo(15.0);
    }

    @Test
    void leavesOutWhatCannotBeCountedTheUndatedStepsTheUnnamedGroupsBlankSkillsAndSources() {
        Client direct = new Client();
        direct.setCompanyName("Banque Directe");
        Project signed = wonOn(1L, direct);
        Project anonymous = wonOn(2L, null);
        Project backdated = wonOn(3L, direct);
        InterviewStep undated = new InterviewStep();
        undated.setProject(signed);
        InterviewStep first = step(signed, 10);
        InterviewStep latest = step(signed, 20);

        var signatures = DashboardAnalytics.signatureDates(List.of(undated, first, latest, step(anonymous, 5), step(backdated, -3)));

        // The latest validated step signs; an undated one is not a date.
        assertThat(signatures.get(1L)).isEqualTo(signed.getCreatedAt().plusDays(20));
        // Grouped by the client without an ESN; neither a counterparty unknown nor a signature before the first contact counts.
        assertThat(DashboardAnalytics.buildProcessDurations(List.of(signed, anonymous, backdated), signatures))
            .extracting(DashboardStatsDto.ProcessDuration::getGroup, DashboardStatsDto.ProcessDuration::getAverageDays)
            .containsExactly(tuple("Banque Directe", 20.0));

        Project blank = new Project();
        blank.setTechStack("  ");
        Project gaps = new Project();
        gaps.setTechStack("Java, , Kafka,");
        assertThat(DashboardAnalytics.buildSkillTrends(List.of(blank, new Project(), gaps)))
            .extracting(DashboardStatsDto.SkillTrend::getSkill).containsExactlyInAnyOrder("Java", "Kafka");

        Project unnamed = new Project();
        unnamed.setSource(new Source());
        assertThat(DashboardAnalytics.buildSourceRoiRanking(List.of(unnamed, new Project()))).isEmpty();
    }

    private static Project wonOn(Long id, Client client) {
        Project project = new Project();
        project.setId(id);
        project.setStatus(ProjectStatus.WON);
        project.setClient(client);
        project.setCreatedAt(LocalDateTime.of(2026, 3, 1, 9, 0));
        return project;
    }

    private static InterviewStep step(Project project, int daysAfter) {
        InterviewStep step = new InterviewStep();
        step.setProject(project);
        step.setStatus(StepStatus.VALIDATED);
        step.setDate(project.getCreatedAt().plusDays(daysAfter));
        return step;
    }

    @Test
    void getDashboardStats_ShouldCountDailyProspectionActivity() {
        LocalDateTime now = LocalDateTime.now();
        testProject.setCreatedAt(now);

        InterviewStep step = new InterviewStep();
        step.setStatus(StepStatus.PLANNED);
        step.setDate(now);

        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(testProject));
        when(interviewStepRepository.findByFreelanceIdAndDateBetween(any(), any(), any()))
            .thenReturn(List.of(step));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        LocalDate today = LocalDate.now();
        DashboardStatsDto.ActivityDay todaysActivity = stats.getActivityHeatmap().stream()
            .filter(day -> day.getDate().equals(today)).findFirst().orElseThrow();
        // One opportunity created + one interview step dated today.
        assertThat(todaysActivity.getCount()).isEqualTo(2);
        assertThat(todaysActivity.getOpportunities()).isOne();
        assertThat(todaysActivity.getInterviews()).isOne();
        assertThat(todaysActivity.getItems()).extracting(DashboardStatsDto.ActivityItem::getKind).containsExactly("OPPORTUNITY", "INTERVIEW");
        assertThat(todaysActivity.getItems().getFirst().getLabel()).isEqualTo(testProject.getRole());
        assertThat(todaysActivity.getItems().getFirst().getProjectId()).isEqualTo(testProject.getId());
    }

    @Test
    void buildActivityHeatmap_ShouldListTheFirstFiveOfABusyDayAndCountTheRest() {
        LocalDate today = LocalDate.of(2026, 11, 17);
        Client client = new Client();
        client.setCompanyName("Banque Martin");
        List<Project> created = new java.util.ArrayList<>();
        for (int i = 0; i < 7; i++) {
            Project project = new Project();
            project.setId((long) i);
            project.setRole("Lead " + i);
            project.setClient(i == 0 ? client : null);
            project.setCreatedAt(today.atTime(9, i));
            created.add(project);
        }
        Project old = new Project();
        old.setRole("Trop ancien");
        old.setCreatedAt(today.minusDays(400).atStartOfDay());
        created.add(old);
        InterviewStep orphan = new InterviewStep();
        orphan.setTitle("Appel");
        orphan.setDate(today.minusDays(1).atTime(10, 0));

        List<DashboardStatsDto.ActivityDay> days = DashboardAnalytics.buildActivityHeatmap(created, List.of(orphan), today);

        assertThat(days).extracting(DashboardStatsDto.ActivityDay::getDate).containsExactly(today.minusDays(1), today);
        DashboardStatsDto.ActivityDay busy = days.get(1);
        assertThat(busy.getCount()).isEqualTo(7);
        assertThat(busy.getItems()).hasSize(DashboardAnalytics.ACTIVITY_ITEMS);
        assertThat(busy.getItems().getFirst().getClient()).isEqualTo("Banque Martin");
        assertThat(busy.getItems().get(1).getClient()).isNull();
        assertThat(days.getFirst().getItems().getFirst().getProjectId()).isNull();
    }

    @Test
    void buildActivityHeatmapCoversInteractionsNotesBoundsTruncationAndSignatureMergeOrder() {
        LocalDate today = LocalDate.of(2026, 11, 17);

        Project nullDateProj = new Project();
        Project futureProj = new Project();
        futureProj.setCreatedAt(today.plusDays(1).atStartOfDay());

        InterviewStep nullStep = new InterviewStep();
        InterviewStep oldStep = new InterviewStep();
        oldStep.setDate(today.minusDays(400).atStartOfDay());
        InterviewStep futureStep = new InterviewStep();
        futureStep.setDate(today.plusDays(2).atStartOfDay());

        dev.swirlit.indezy.model.ContactInteraction nullCi = new dev.swirlit.indezy.model.ContactInteraction();
        dev.swirlit.indezy.model.ContactInteraction oldCi = new dev.swirlit.indezy.model.ContactInteraction();
        oldCi.setOccurredOn(today.minusDays(400));
        dev.swirlit.indezy.model.ContactInteraction futureCi = new dev.swirlit.indezy.model.ContactInteraction();
        futureCi.setOccurredOn(today.plusDays(1));
        dev.swirlit.indezy.model.ContactInteraction longCi = new dev.swirlit.indezy.model.ContactInteraction();
        longCi.setOccurredOn(today);
        longCi.setSummary("S".repeat(70));
        dev.swirlit.indezy.model.ContactInteraction blankCi = new dev.swirlit.indezy.model.ContactInteraction();
        blankCi.setOccurredOn(today);
        blankCi.setSummary("   ");
        blankCi.setChannel(dev.swirlit.indezy.model.enums.InteractionChannel.PHONE);
        dev.swirlit.indezy.model.ContactInteraction noChannelCi = new dev.swirlit.indezy.model.ContactInteraction();
        noChannelCi.setOccurredOn(today);
        noChannelCi.setSummary(null);

        dev.swirlit.indezy.model.ProjectNote nullNote = new dev.swirlit.indezy.model.ProjectNote();
        dev.swirlit.indezy.model.ProjectNote oldNote = new dev.swirlit.indezy.model.ProjectNote();
        oldNote.setCreatedAt(today.minusDays(400).atStartOfDay());
        dev.swirlit.indezy.model.ProjectNote futureNote = new dev.swirlit.indezy.model.ProjectNote();
        futureNote.setCreatedAt(today.plusDays(1).atStartOfDay());
        dev.swirlit.indezy.model.ProjectNote longNote = new dev.swirlit.indezy.model.ProjectNote();
        longNote.setCreatedAt(today.minusDays(1).atTime(9, 0));
        longNote.setContent("N".repeat(70));
        dev.swirlit.indezy.model.ProjectNote nullContentNote = new dev.swirlit.indezy.model.ProjectNote();
        nullContentNote.setCreatedAt(today.minusDays(1).atTime(10, 0));
        nullContentNote.setContent(null);
        dev.swirlit.indezy.model.ProjectNote shortNote = new dev.swirlit.indezy.model.ProjectNote();
        shortNote.setCreatedAt(today.minusDays(1).atTime(11, 0));
        shortNote.setContent("Short\nnote");

        List<DashboardStatsDto.ActivityDay> days = DashboardAnalytics.buildActivityHeatmap(
            List.of(nullDateProj, futureProj),
            List.of(nullStep, oldStep, futureStep),
            List.of(nullCi, oldCi, futureCi, longCi, blankCi, noChannelCi),
            List.of(nullNote, oldNote, futureNote, longNote, nullContentNote, shortNote),
            today);
        assertThat(days).hasSize(2);
        assertThat(days.get(0).getNotes()).isEqualTo(3);
        assertThat(days.get(0).getItems().get(0).getLabel()).endsWith("...").hasSize(60);
        assertThat(days.get(0).getItems().get(1).getLabel()).isNull();
        assertThat(days.get(0).getItems().get(2).getLabel()).isEqualTo("Short note");
        assertThat(days.get(1).getInteractions()).isEqualTo(3);
        assertThat(days.get(1).getItems().get(0).getLabel()).endsWith("...").hasSize(60);
        assertThat(days.get(1).getItems().get(1).getLabel()).isEqualTo("PHONE");
        assertThat(days.get(1).getItems().get(2).getLabel()).isNull();

        // signatureDates merge keeps earlier-seen later date when a later-listed step is older
        Project p = wonOn(9L, null);
        var sigs = DashboardAnalytics.signatureDates(List.of(step(p, 20), step(p, 5)));
        assertThat(sigs.get(9L)).isEqualTo(p.getCreatedAt().plusDays(20));
    }
}
