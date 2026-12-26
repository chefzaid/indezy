package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Season;
import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.WorkMode;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class DashboardStatsServiceTest extends DashboardStatsTestSupport {

    @Test
    void getDashboardStats_ShouldTellTodayInFranceWhateverTheContainersZone() {
        java.util.TimeZone container = java.util.TimeZone.getDefault();
        try {
            // Fourteen hours ahead of UTC: most of the day, its date differs from France's.
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Kiritimati"));
            when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of());

            dashboardStatsService.getDashboardStats(1L, null);

            org.mockito.Mockito.verify(billedDaysService).ofYear(1L, java.time.LocalDate.now(java.time.ZoneId.of("Europe/Paris")));
        } finally {
            java.util.TimeZone.setDefault(container);
        }
    }

    @Test
    void getDashboardStats_ShouldCompareTheProfileTargetWithOnlyAcceptedRates() {
        Project won = projectWithStatus(ProjectStatus.WON);
        won.setDailyRate(600);
        Project anotherWon = projectWithStatus(ProjectStatus.WON);
        anotherWon.setDailyRate(650);
        Project unknownRate = projectWithStatus(ProjectStatus.WON);
        testProject.setStatus(ProjectStatus.OFFER);
        testProject.setDailyRate(900);
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(won, anotherWon, unknownRate, testProject));
        when(freelanceRepository.findTargetDailyRate(1L)).thenReturn(Optional.of(700));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        assertThat(stats.getTargetDailyRate()).isEqualTo(700);
        assertThat(stats.getAverageObtainedDailyRate()).isEqualTo(625);
    }

    @Test
    void getDashboardStats_ShouldCountExactRatesInNumericOrder() {
        List<Project> projects = java.util.stream.Stream.of(650, 600, 1000, 550, 600, 0, null, -1)
            .map(rate -> {
                Project project = new Project();
                project.setDailyRate(rate);
                return project;
            }).toList();
        when(projectRepository.findByFreelanceId(1L)).thenReturn(projects);

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        assertThat(stats.getDailyRateRanges())
            .extracting(DashboardStatsDto.DailyRateRange::getLabel, DashboardStatsDto.DailyRateRange::getCount)
            .containsExactly(tuple("550", 1L), tuple("600", 2L), tuple("650", 1L), tuple("1000", 1L));
    }

    @Test
    void getDashboardStats_ShouldExcludeForfaitAndZeroRatesFromRateAverages() {
        Project regie = new Project();
        regie.setStatus(ProjectStatus.WON);
        regie.setDailyRate(700);
        Project forfait = new Project();
        forfait.setStatus(ProjectStatus.WON);
        forfait.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        forfait.setDailyRate(0);
        forfait.setFixedBudget(15_000);
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(regie, forfait));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        assertThat(stats.getAverageDailyRate()).isEqualTo(700.0);
        assertThat(stats.getAverageObtainedDailyRate()).isEqualTo(700.0);
        assertThat(stats.getDailyRateRanges())
            .extracting(DashboardStatsDto.DailyRateRange::getLabel, DashboardStatsDto.DailyRateRange::getCount)
            .containsExactly(tuple("700", 1L));
    }

    @Test
    void getDashboardStats_ShouldOmitUnknownRates() {
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(new Project()));

        assertThat(dashboardStatsService.getDashboardStats(1L, null).getDailyRateRanges()).isEmpty();
    }

    @Test
    void getDashboardStats_ShouldAggregateCountsRatesAndRanges() {
        // Given
        testProject.setStatus(ProjectStatus.WON);
        Project contact = new Project();
        contact.setStatus(ProjectStatus.CONTACT);
        contact.setWorkMode(WorkMode.HYBRID);
        contact.setDailyRate(600);
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(testProject, contact));

        // When
        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        // Then
        assertThat(stats.getTotalProjects()).isEqualTo(2L);
        assertThat(stats.getAverageDailyRate()).isEqualTo(600.0);
        assertThat(stats.getWonProjects()).isEqualTo(1L);
        assertThat(stats.getLostProjects()).isZero();
        assertThat(stats.getActiveProjects()).isEqualTo(1L);
        assertThat(stats.getProjectsByStatus().get("WON")).isEqualTo(1L);
        assertThat(stats.getProjectsByWorkMode().get("HYBRID")).isEqualTo(2L);
        // Both opportunities negotiated the same exact daily rate.
        assertThat(stats.getDailyRateRanges())
                .singleElement()
                .satisfies(r -> assertThat(r.getLabel()).isEqualTo("600"))
                .satisfies(r -> assertThat(r.getCount()).isEqualTo(2L));
    }

    @Test
    void getDashboardStats_ShouldBreakDownLostReasons() {
        // Given a lost project with a reason and a non-lost project
        Project lost = new Project();
        lost.setStatus(ProjectStatus.LOST);
        lost.setLostReason(LostReason.RATE_TOO_LOW);
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(testProject, lost));

        // When
        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        // Then only the lost project contributes to the breakdown
        assertThat(stats.getLostReasonsBreakdown())
                .containsEntry("RATE_TOO_LOW", 1L)
                .containsEntry("NO_RESPONSE", 0L);
    }

    @Test
    void getDashboardStats_ShouldCountOnlyAcceptedMissionsInBothRevenues() {
        // Given a signed contract not started yet (120,000), one half done (20 days, 10 left), and an interview-stage one.
        LocalDate today = LocalDate.now();
        Project won = new Project();
        won.setStatus(ProjectStatus.WON);
        won.setDailyRate(500);
        won.setDaysPerYear(240);
        won.setDurationInMonths(12);
        Project halfDone = new Project();
        halfDone.setStatus(ProjectStatus.WON);
        halfDone.setDailyRate(500);
        halfDone.setDaysPerYear(240);
        halfDone.setStartDate(today.minusDays(10));
        halfDone.setEndedOn(today.plusDays(9));
        Project interview = new Project();
        interview.setStatus(ProjectStatus.INTERVIEW);
        interview.setDailyRate(600);
        interview.setDaysPerYear(220);
        interview.setDurationInMonths(6);

        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(won, halfDone, interview));

        // When
        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        // Then the estimate is their whole value, the forecast what is left of it from today; the opportunity counts in neither.
        double halfDoneValue = 500 * 240 * 20 / 365.25;
        assertThat(stats.getTotalEstimatedRevenue()).isCloseTo(120000 + halfDoneValue, within(0.01));
        assertThat(stats.getForecastRevenue()).isCloseTo(120000 + halfDoneValue / 2, within(0.01));
    }

    @Test
    void getDashboardStats_ShouldLeaveRefusedOpportunitiesOutOfBothRevenues() {
        // Given a signed contract (120,000) and a lost opportunity that would have been worth 66,000.
        Project won = new Project();
        won.setStatus(ProjectStatus.WON);
        won.setDailyRate(500);
        won.setDaysPerYear(240);
        won.setDurationInMonths(12);
        Project lost = new Project();
        lost.setStatus(ProjectStatus.LOST);
        lost.setDailyRate(600);
        lost.setDaysPerYear(220);
        lost.setDurationInMonths(6);

        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(won, lost));

        // When
        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        // Then only the signed contract counts.
        assertThat(stats.getTotalEstimatedRevenue()).isEqualTo(120000.0);
        assertThat(stats.getForecastRevenue()).isEqualTo(120000.0);
    }

    @Test
    void getDashboardStats_ShouldBuildPipelineConversionFunnel() {
        // Given 6 live opportunities spread across stages and 1 lost (excluded).
        List<Project> projects = List.of(
            projectWithStatus(ProjectStatus.CONTACT),
            projectWithStatus(ProjectStatus.CONTACT),
            projectWithStatus(ProjectStatus.CONTACT),
            projectWithStatus(ProjectStatus.INTERVIEW),
            projectWithStatus(ProjectStatus.OFFER),
            projectWithStatus(ProjectStatus.WON),
            projectWithStatus(ProjectStatus.LOST)
        );
        when(projectRepository.findByFreelanceId(1L)).thenReturn(projects);

        // When
        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        // Then each stage counts opportunities at or beyond it; lost ones are not counted.
        List<DashboardStatsDto.ConversionFunnelStage> funnel = stats.getConversionFunnel();
        assertThat(funnel).hasSize(4);
        assertThat(funnel).extracting(DashboardStatsDto.ConversionFunnelStage::getStage)
            .containsExactly("CONTACT", "INTERVIEW", "OFFER", "WON");
        assertThat(funnel).extracting(DashboardStatsDto.ConversionFunnelStage::getCount)
            .containsExactly(6L, 3L, 2L, 1L);
        assertThat(funnel).extracting(DashboardStatsDto.ConversionFunnelStage::getConversionRate)
            .containsExactly(100.0, 50.0, 33.3, 16.7);
    }

    @Test
    void getDashboardStats_WithSeason_ShouldOnlyCountThatSeasonsOpportunitiesAndSteps() {
        Season autumn = new Season();
        autumn.setId(9L);
        Project won = projectWithStatus(ProjectStatus.WON);
        won.setSeason(autumn);
        won.setDailyRate(700);
        Project contact = projectWithStatus(ProjectStatus.CONTACT);
        contact.setSeason(autumn);
        contact.setDailyRate(500);
        Project otherSeason = projectWithStatus(ProjectStatus.LOST);

        InterviewStep inSeason = new InterviewStep();
        inSeason.setProject(won);
        inSeason.setDate(LocalDateTime.now().minusDays(2));
        InterviewStep outOfSeason = new InterviewStep();
        outOfSeason.setProject(otherSeason);
        outOfSeason.setDate(LocalDateTime.now().minusDays(3));

        when(projectRepository.findByFreelanceIdAndSeasonId(1L, 9L)).thenReturn(List.of(won, contact));
        when(interviewStepRepository.findByFreelanceIdAndDateBetween(eq(1L), any(), any()))
            .thenReturn(List.of(inSeason, outOfSeason));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, 9L);

        assertThat(stats.getTotalProjects()).isEqualTo(2L);
        assertThat(stats.getWonProjects()).isEqualTo(1L);
        assertThat(stats.getLostProjects()).isZero();
        assertThat(stats.getActiveProjects()).isEqualTo(1L);
        assertThat(stats.getAverageDailyRate()).isEqualTo(600.0);
        assertThat(stats.getProjectsByStatus()).containsEntry("WON", 1L).containsEntry("CONTACT", 1L);
        assertThat(stats.getDailyRateRanges())
            .extracting(DashboardStatsDto.DailyRateRange::getLabel, DashboardStatsDto.DailyRateRange::getCount)
            .containsExactly(tuple("500", 1L), tuple("700", 1L));
        // Only the season's step (plus the creation days of its opportunities) feeds the heatmap.
        assertThat(stats.getAverageObtainedDailyRate()).isEqualTo(700);
        assertThat(stats.getActivityHeatmap())
            .extracting(DashboardStatsDto.ActivityDay::getDate)
            .contains(LocalDate.now().minusDays(2))
            .doesNotContain(LocalDate.now().minusDays(3));
        verify(projectRepository, never()).findByFreelanceId(any());
    }

    @Test
    void getDashboardStats_WithNoData_ShouldReturnZeroDefaults() {
        // Given
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of());

        // When
        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        // Then
        assertThat(stats.getTotalProjects()).isZero();
        assertThat(stats.getDailyRateRanges()).isEmpty();
        assertThat(stats.getAverageDailyRate()).isZero();
        assertThat(stats.getTargetDailyRate()).isNull();
        assertThat(stats.getAverageObtainedDailyRate()).isNull();
        assertThat(stats.getTotalEstimatedRevenue()).isZero();
        assertThat(stats.getForecastRevenue()).isZero();
        assertThat(stats.getTotalBenchDays()).isZero();
        assertThat(stats.getBenchPeriods()).isZero();
        assertThat(stats.getEstimatedBenchCost()).isZero();
        assertThat(stats.getWonProjects()).isZero();
        assertThat(stats.getLostProjects()).isZero();
        assertThat(stats.getActiveProjects()).isZero();
        assertThat(stats.getConversionFunnel())
            .hasSize(4)
            .allSatisfy(stage -> {
                assertThat(stage.getCount()).isZero();
                assertThat(stage.getConversionRate()).isZero();
            });
    }

    @Test
    void getDashboardStats_ShouldIgnoreRenewalsForNonWonProjects() {
        LocalDate today = LocalDate.now();
        testProject.setStatus(ProjectStatus.INTERVIEW);
        testProject.setStartDate(today.minusMonths(6));
        testProject.setOrderRenewalInMonths(3);
        testFreelance.setNoticePeriodInDays(30);

        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(testProject));
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);

        assertThat(stats.getUpcomingRenewals()).isEmpty();
    }

    @Test
    void getDashboardStats_YtdFinancialsExcludeCreditedFromUnpaidAndCountPartialFxPayments() {
        var invoiceRepo = mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        var expenseRepo = mock(dev.swirlit.indezy.repository.ExpenseRepository.class);
        dashboardStatsService.setExtendedDashboardRepositories(null, null, null, null, invoiceRepo, expenseRepo, null);
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of());
        when(expenseRepo.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of());

        int year = LocalDate.now(java.time.ZoneId.of("Europe/Paris")).getYear();
        LocalDate issueDate = LocalDate.of(year, 2, 10);

        // Credited invoice (1000 EUR) + its credit note (1000 EUR) -> net invoicedHt=0, unpaidTtc=0!
        dev.swirlit.indezy.model.Invoice credited = new dev.swirlit.indezy.model.Invoice();
        credited.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.CREDITED);
        credited.setIssueDate(issueDate);
        credited.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Cancelled", java.math.BigDecimal.ONE,
            new java.math.BigDecimal("1000"), java.math.BigDecimal.ZERO)));

        dev.swirlit.indezy.model.Invoice note = new dev.swirlit.indezy.model.Invoice();
        note.setKind(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE);
        note.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        note.setIssueDate(issueDate);
        note.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Cancelled", java.math.BigDecimal.ONE,
            new java.math.BigDecimal("1000"), java.math.BigDecimal.ZERO)));

        // Partially paid USD invoice: 1000 USD @ 0.90 = 900 EUR total; 400 USD paid = 360 EUR paid, 540 EUR unpaid.
        dev.swirlit.indezy.model.Invoice partialUsd = new dev.swirlit.indezy.model.Invoice();
        partialUsd.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        partialUsd.setIssueDate(issueDate);
        partialUsd.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        partialUsd.setExchangeRate(new java.math.BigDecimal("0.90"));
        partialUsd.setPaidAmount(new java.math.BigDecimal("400"));
        partialUsd.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Consulting", java.math.BigDecimal.ONE,
            new java.math.BigDecimal("1000"), java.math.BigDecimal.ZERO)));

        when(invoiceRepo.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(credited, note, partialUsd));

        DashboardStatsDto.YtdFinancials ytd = dashboardStatsService.getDashboardStats(1L, null).getYtdFinancials();
        assertThat(ytd.invoicedHt()).isEqualByComparingTo("900.00");
        assertThat(ytd.paidTtc()).isEqualByComparingTo("360.00");
        assertThat(ytd.unpaidTtc()).isEqualByComparingTo("540.00");
        assertThat(ytd.creditNotesHt()).isEqualByComparingTo("1000.00");
    }

    @Test
    void getDashboardStats_YtdFinancialsNetPartialCreditNotesOnPaidAndIssuedInvoices() {
        var invoiceRepo = mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        var expenseRepo = mock(dev.swirlit.indezy.repository.ExpenseRepository.class);
        dashboardStatsService.setExtendedDashboardRepositories(null, null, null, null, invoiceRepo, expenseRepo, null);
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of());
        when(expenseRepo.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of());

        int year = LocalDate.now(java.time.ZoneId.of("Europe/Paris")).getYear();
        LocalDate issueDate = LocalDate.of(year, 3, 1);

        // 1. ISSUED invoice (1000 HT + 20% VAT = 1200 TTC) with partial credit note (400 HT + 20% VAT = 480 TTC)
        //    => remaining unpaidTtc must be 720 (not 1200).
        dev.swirlit.indezy.model.Invoice open = new dev.swirlit.indezy.model.Invoice();
        open.setId(50L);
        open.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        open.setIssueDate(issueDate);
        open.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Mission", java.math.BigDecimal.ONE,
            new java.math.BigDecimal("1000"), new java.math.BigDecimal("20"))));
        dev.swirlit.indezy.model.Invoice openNote = new dev.swirlit.indezy.model.Invoice();
        openNote.setId(51L);
        openNote.setKind(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE);
        openNote.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        openNote.setCreditedInvoiceId(50L);
        openNote.setIssueDate(issueDate.plusDays(2));
        openNote.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Partial", java.math.BigDecimal.ONE,
            new java.math.BigDecimal("400"), new java.math.BigDecimal("20"))));

        // 2. PAID invoice (1000 HT + 0% VAT) with partial credit note (200 HT) => paidTtc must be 800 (not 1000).
        dev.swirlit.indezy.model.Invoice paid = new dev.swirlit.indezy.model.Invoice();
        paid.setId(60L);
        paid.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.PAID);
        paid.setIssueDate(issueDate);
        paid.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Mission 2", java.math.BigDecimal.ONE,
            new java.math.BigDecimal("1000"), java.math.BigDecimal.ZERO)));
        dev.swirlit.indezy.model.Invoice paidNote = new dev.swirlit.indezy.model.Invoice();
        paidNote.setId(61L);
        paidNote.setKind(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE);
        paidNote.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        paidNote.setCreditedInvoiceId(60L);
        paidNote.setIssueDate(issueDate.plusDays(3));
        paidNote.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Rebate", java.math.BigDecimal.ONE,
            new java.math.BigDecimal("200"), java.math.BigDecimal.ZERO)));

        when(invoiceRepo.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(open, openNote, paid, paidNote));

        DashboardStatsDto.YtdFinancials ytd = dashboardStatsService.getDashboardStats(1L, null).getYtdFinancials();
        assertThat(ytd.invoicedHt()).isEqualByComparingTo("1400.00");
        assertThat(ytd.paidTtc()).isEqualByComparingTo("800.00");
        assertThat(ytd.unpaidTtc()).isEqualByComparingTo("720.00");
        assertThat(ytd.creditNotesHt()).isEqualByComparingTo("600.00");
    }

    @Test
    void getDashboardStats_IncludesRejectedAndMissingPreviousMonthReportsAndFiltersOthers() {
        dashboardStatsService.setClock(null);
        dashboardStatsService.setClock(java.time.Clock.fixed(java.time.Instant.parse("2026-01-15T10:00:00Z"), java.time.ZoneOffset.UTC));
        var reportRepo = mock(dev.swirlit.indezy.repository.ActivityReportRepository.class);
        dashboardStatsService.setExtendedDashboardRepositories(null, null, reportRepo, null, null, null, null);

        dev.swirlit.indezy.model.Client acme = new dev.swirlit.indezy.model.Client();
        acme.setId(10L);
        acme.setCompanyName("Acme");
        Project pMissing = wonMission(1L, "Missing", LocalDate.of(2025, 10, 1), null);
        pMissing.setClient(acme);
        Project pRejected = wonMission(2L, "Rejected", LocalDate.of(2025, 11, 1), null);
        Project pValidated = wonMission(3L, "Validated", LocalDate.of(2025, 11, 1), null);
        Project pArchived = wonMission(4L, "Arch", LocalDate.of(2025, 11, 1), null);
        pArchived.setArchivedAt(LocalDateTime.of(2025, 12, 1, 0, 0));
        Project pFuture = wonMission(5L, "Future", LocalDate.of(2026, 2, 1), null);
        Project pEnded = wonMission(6L, "Ended", LocalDate.of(2025, 1, 1), LocalDate.of(2025, 11, 30));
        Project pForfait = wonMission(7L, "Forfait", LocalDate.of(2025, 11, 1), null);
        pForfait.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        when(projectRepository.findByFreelanceId(1L))
            .thenReturn(List.of(pMissing, pRejected, pValidated, pArchived, pFuture, pEnded, pForfait));

        dev.swirlit.indezy.model.ActivityReport rej = new dev.swirlit.indezy.model.ActivityReport();
        rej.setProject(pRejected);
        rej.setReportYear(2025);
        rej.setReportMonth(12);
        rej.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.REJECTED);
        dev.swirlit.indezy.model.ActivityReport val = new dev.swirlit.indezy.model.ActivityReport();
        val.setProject(pValidated);
        val.setReportYear(2025);
        val.setReportMonth(12);
        val.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.VALIDATED);
        when(reportRepo.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of(rej, val));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);
        assertThat(stats.getUnsubmittedReports()).extracting(DashboardStatsDto.UnsubmittedReport::projectId,
                DashboardStatsDto.UnsubmittedReport::draft)
            .containsExactlyInAnyOrder(tuple(1L, false), tuple(2L, true));
    }

    @Test
    void getDashboardStats_CoversBookingsQuotesTestimonialsAndTaxes() {
        dashboardStatsService.setClock(java.time.Clock.fixed(java.time.Instant.parse("2026-01-15T10:00:00Z"), java.time.ZoneOffset.UTC));
        var bookingRepo = mock(dev.swirlit.indezy.repository.BookingRepository.class);
        var quoteRepo = mock(dev.swirlit.indezy.repository.QuoteRepository.class);
        var testimonialRepo = mock(dev.swirlit.indezy.repository.TestimonialRepository.class);
        var invoiceRepo = mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        var expenseRepo = mock(dev.swirlit.indezy.repository.ExpenseRepository.class);
        var clientRepo = mock(dev.swirlit.indezy.repository.ClientRepository.class);
        var contribService = mock(ContributionService.class);
        var taxCalService = mock(TaxCalendarService.class);
        var trainingService = mock(TrainingService.class);
        dashboardStatsService.setExtendedDashboardRepositories(bookingRepo, quoteRepo, null, testimonialRepo,
            invoiceRepo, expenseRepo, clientRepo);
        dashboardStatsService.setTaxServices(contribService, taxCalService);
        dashboardStatsService.setTrainings(trainingService);
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of());

        when(contribService.estimate(eq(1L), anyInt())).thenReturn(new ContributionService.Estimate(
            2025, 2025, dev.swirlit.indezy.model.enums.LegalForm.MICRO_ENTREPRISE,
            dev.swirlit.indezy.model.enums.MicroActivity.BNC_SSI, false,
            dev.swirlit.indezy.model.enums.DeclarationFrequency.QUARTERLY,
            new java.math.BigDecimal("24"), true, new java.math.BigDecimal("10000"), new java.math.BigDecimal("2400"),
            List.of(new ContributionService.Period(LocalDate.of(2025, 10, 1), LocalDate.of(2025, 12, 31),
                new java.math.BigDecimal("10000"), new java.math.BigDecimal("2400"),
                LocalDate.of(2026, 1, 31), ContributionService.PeriodState.TO_DECLARE)),
            null, null, List.of(), List.of(), null, null));
        when(taxCalService.upcoming(1L)).thenReturn(List.of(
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.VAT_RETURN, LocalDate.of(2026, 1, 20), false,
                new java.math.BigDecimal("800"), java.time.YearMonth.of(2025, 12), null),
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.CFE, LocalDate.of(2026, 12, 15), true,
                new java.math.BigDecimal("600"), null, null)));

        dev.swirlit.indezy.model.Booking bOk = new dev.swirlit.indezy.model.Booking();
        bOk.setId(1L);
        bOk.setStartsAt(java.time.Instant.parse("2026-01-18T10:00:00Z"));
        dev.swirlit.indezy.model.Booking bCancelled = new dev.swirlit.indezy.model.Booking();
        bCancelled.setId(2L);
        bCancelled.setStartsAt(java.time.Instant.parse("2026-01-18T11:00:00Z"));
        bCancelled.setCancelledAt(java.time.Instant.parse("2026-01-14T10:00:00Z"));
        dev.swirlit.indezy.model.Booking bFar = new dev.swirlit.indezy.model.Booking();
        bFar.setId(3L);
        bFar.setStartsAt(java.time.Instant.parse("2026-03-01T10:00:00Z"));
        when(bookingRepo.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(eq(1L), any()))
            .thenReturn(List.of(bOk, bCancelled, bFar));

        dev.swirlit.indezy.model.Client acme = new dev.swirlit.indezy.model.Client();
        acme.setId(10L);
        acme.setCompanyName("Acme");
        when(clientRepo.findByFreelanceId(1L)).thenReturn(List.of(acme));
        dev.swirlit.indezy.model.Quote q1 = new dev.swirlit.indezy.model.Quote();
        q1.setId(10L);
        q1.setStatus(dev.swirlit.indezy.model.enums.QuoteStatus.SENT);
        q1.setValidUntil(LocalDate.of(2026, 1, 20));
        dev.swirlit.indezy.model.InvoiceBuyer buyer = new dev.swirlit.indezy.model.InvoiceBuyer();
        buyer.setName("Frozen Co");
        q1.setBuyer(buyer);
        q1.setLines(List.of());
        dev.swirlit.indezy.model.Quote q2 = new dev.swirlit.indezy.model.Quote();
        q2.setId(11L);
        q2.setStatus(dev.swirlit.indezy.model.enums.QuoteStatus.SENT);
        q2.setClientId(10L);
        q2.setValidUntil(LocalDate.of(2026, 1, 10));
        q2.setLines(List.of());
        when(quoteRepo.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(q1, q2));

        dev.swirlit.indezy.model.Testimonial t = new dev.swirlit.indezy.model.Testimonial();
        t.setId(7L);
        when(testimonialRepo.findByFreelanceIdAndStatusOrderByReceivedAtDesc(1L, dev.swirlit.indezy.model.enums.TestimonialStatus.RECEIVED))
            .thenReturn(List.of(t));
        dev.swirlit.indezy.model.Invoice usdNoRate = new dev.swirlit.indezy.model.Invoice();
        usdNoRate.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        usdNoRate.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        usdNoRate.setIssueDate(LocalDate.of(2026, 1, 10));
        usdNoRate.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Srv", java.math.BigDecimal.ONE,
            new java.math.BigDecimal("500"), java.math.BigDecimal.ZERO)));
        when(invoiceRepo.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(usdNoRate));
        dev.swirlit.indezy.model.Expense exp2026 = new dev.swirlit.indezy.model.Expense();
        exp2026.setSpentOn(LocalDate.of(2026, 1, 8));
        exp2026.setAmount(new java.math.BigDecimal("120.50"));
        when(expenseRepo.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of(exp2026));
        when(trainingService.fundingDue(1L)).thenReturn(List.of());
        when(trainingService.expiringCertifications(1L)).thenReturn(List.of());

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);
        assertThat(stats.getUpcomingBookings()).extracting(DashboardStatsDto.UpcomingBooking::bookingId).containsExactly(1L);
        assertThat(stats.getExpiringQuotes()).extracting(DashboardStatsDto.ExpiringQuote::quoteId, DashboardStatsDto.ExpiringQuote::clientName)
            .containsExactly(tuple(11L, "Acme"), tuple(10L, "Frozen Co"));
        assertThat(stats.getPendingTestimonials()).hasSize(1);
        assertThat(stats.getTaxReminders()).hasSize(3);
        assertThat(stats.getYtdFinancials().expensesTtc()).isEqualByComparingTo("120.50");
        assertThat(stats.getYtdFinancials().invoicedHt()).isEqualByComparingTo("500.00");
    }

    @Test
    void getDashboardStats_CoversHeatmapSeasonFilterAndMarketBenchmark() {
        var interactionRepo = mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        var noteRepo = mock(dev.swirlit.indezy.repository.ProjectNoteRepository.class);
        var benchmarkService = mock(OfferRateBenchmarkService.class);
        dashboardStatsService.setHeatmapRepositories(interactionRepo, noteRepo);
        dashboardStatsService.setBenchmarks(benchmarkService);

        Season s1 = new Season();
        s1.setId(5L);
        Project p = wonMission(1L, "Lead", LocalDate.of(2025, 10, 1), null);
        p.setSeason(s1);
        p.setDailyRate(650);
        p.setTechStack("Java, Spring");
        when(projectRepository.findByFreelanceIdAndSeasonId(1L, 5L)).thenReturn(List.of(p));
        dev.swirlit.indezy.model.ContactInteraction ci = new dev.swirlit.indezy.model.ContactInteraction();
        ci.setProject(p);
        ci.setOccurredOn(LocalDate.now());
        when(interactionRepo.findByContactFreelanceIdAndOccurredOnBetween(eq(1L), any(), any())).thenReturn(List.of(ci));
        dev.swirlit.indezy.model.ProjectNote pn = new dev.swirlit.indezy.model.ProjectNote();
        pn.setProject(p);
        pn.setCreatedAt(LocalDateTime.now());
        when(noteRepo.findByFreelanceId(1L)).thenReturn(List.of(pn));

        dashboardStatsService.getDashboardStats(1L, 5L);
        assertThat(dashboardStatsService.market(p)).isNull();
        verify(benchmarkService).compare(650, 650, null, "Java");
        Project blankStack = wonMission(2L, "Blank", LocalDate.of(2025, 10, 1), null);
        blankStack.setDailyRate(600);
        blankStack.setTechStack(" , ");
        assertThat(dashboardStatsService.market(blankStack)).isNull();
    }

    @Test
    void getDashboardStats_CoversRemainingEdgeBranchesAcrossTaxesQuotesReportsFinancialsAndMarket() {
        dashboardStatsService.setClock(java.time.Clock.fixed(java.time.Instant.parse("2026-06-15T10:00:00Z"), java.time.ZoneOffset.UTC));
        var bookingRepo = mock(dev.swirlit.indezy.repository.BookingRepository.class);
        var quoteRepo = mock(dev.swirlit.indezy.repository.QuoteRepository.class);
        var reportRepo = mock(dev.swirlit.indezy.repository.ActivityReportRepository.class);
        var clientRepo = mock(dev.swirlit.indezy.repository.ClientRepository.class);
        var interactionRepo = mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        var noteRepo = mock(dev.swirlit.indezy.repository.ProjectNoteRepository.class);
        var contribService = mock(ContributionService.class);
        var taxCalService = mock(TaxCalendarService.class);
        dashboardStatsService.setExtendedDashboardRepositories(bookingRepo, quoteRepo, reportRepo, null,
            null, null, clientRepo);
        dashboardStatsService.setHeatmapRepositories(interactionRepo, noteRepo);
        dashboardStatsService.setTaxServices(contribService, taxCalService);

        // Notice period <= 0 falls back to default; projects with null status/workMode, source, middleman, WITHDRAWN without reason
        testFreelance.setNoticePeriodInDays(0);
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        dev.swirlit.indezy.model.Source src = new dev.swirlit.indezy.model.Source();
        src.setName("LinkedIn");
        dev.swirlit.indezy.model.Client esn = new dev.swirlit.indezy.model.Client();
        esn.setId(null);
        esn.setCompanyName("ESN X");
        Project pWithdrawn = new Project();
        pWithdrawn.setStatus(ProjectStatus.WITHDRAWN);
        pWithdrawn.setSource(src);
        pWithdrawn.setMiddleman(esn);
        Project pNullStatus = new Project();
        pNullStatus.setStatus(null);
        pNullStatus.setWorkMode(null);
        Project pNoStart = wonMission(9L, "NoStart", null, null);
        Project pSubmitted = wonMission(10L, "Sub", LocalDate.of(2026, 4, 1), null);
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of(pWithdrawn, pNullStatus, pNoStart, pSubmitted));

        // Unsubmitted reports: null project, wrong year/month, and SUBMITTED (non-editable)
        dev.swirlit.indezy.model.ActivityReport rNull = new dev.swirlit.indezy.model.ActivityReport();
        dev.swirlit.indezy.model.ActivityReport rOld = new dev.swirlit.indezy.model.ActivityReport();
        rOld.setProject(pSubmitted);
        rOld.setReportYear(2025);
        rOld.setReportMonth(5);
        dev.swirlit.indezy.model.ActivityReport rWrongM = new dev.swirlit.indezy.model.ActivityReport();
        rWrongM.setProject(pSubmitted);
        rWrongM.setReportYear(2026);
        rWrongM.setReportMonth(4);
        dev.swirlit.indezy.model.ActivityReport rSub = new dev.swirlit.indezy.model.ActivityReport();
        rSub.setProject(pSubmitted);
        rSub.setReportYear(2026);
        rSub.setReportMonth(5);
        rSub.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.SUBMITTED);
        when(reportRepo.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of(rNull, rOld, rWrongM, rSub));

        // June tax reminders (single year), non-TO_DECLARE skipped, deadline with covers == null within 30d
        when(contribService.estimate(1L, 2026)).thenReturn(new ContributionService.Estimate(
            2026, 2026, dev.swirlit.indezy.model.enums.LegalForm.MICRO_ENTREPRISE,
            dev.swirlit.indezy.model.enums.MicroActivity.BNC_SSI, false,
            dev.swirlit.indezy.model.enums.DeclarationFrequency.QUARTERLY,
            new java.math.BigDecimal("24"), true, java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO,
            List.of(new ContributionService.Period(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 6, 30),
                java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO, LocalDate.of(2026, 7, 31),
                ContributionService.PeriodState.RUNNING)),
            null, null, List.of(), List.of(), null, null));
        when(taxCalService.upcoming(1L)).thenReturn(List.of(
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.CFE, LocalDate.of(2026, 6, 25), true,
                new java.math.BigDecimal("400"), null, null)));

        // Booking with null startsAt skipped; quotes: DRAFT, null validUntil, too far, too old, buyer with null name
        dev.swirlit.indezy.model.Booking bNull = new dev.swirlit.indezy.model.Booking();
        when(bookingRepo.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(eq(1L), any())).thenReturn(List.of(bNull));
        when(clientRepo.findByFreelanceId(1L)).thenReturn(List.of(esn));
        dev.swirlit.indezy.model.Quote qDraft = new dev.swirlit.indezy.model.Quote();
        qDraft.setStatus(dev.swirlit.indezy.model.enums.QuoteStatus.DRAFT);
        dev.swirlit.indezy.model.Quote qNoDate = new dev.swirlit.indezy.model.Quote();
        qNoDate.setStatus(dev.swirlit.indezy.model.enums.QuoteStatus.SENT);
        dev.swirlit.indezy.model.Quote qOld = new dev.swirlit.indezy.model.Quote();
        qOld.setStatus(dev.swirlit.indezy.model.enums.QuoteStatus.SENT);
        qOld.setValidUntil(LocalDate.of(2026, 4, 1));
        dev.swirlit.indezy.model.Quote qFar = new dev.swirlit.indezy.model.Quote();
        qFar.setStatus(dev.swirlit.indezy.model.enums.QuoteStatus.SENT);
        qFar.setValidUntil(LocalDate.of(2026, 9, 1));
        dev.swirlit.indezy.model.Quote qNullBuyerName = new dev.swirlit.indezy.model.Quote();
        qNullBuyerName.setId(99L);
        qNullBuyerName.setStatus(dev.swirlit.indezy.model.enums.QuoteStatus.SENT);
        qNullBuyerName.setValidUntil(LocalDate.of(2026, 6, 20));
        qNullBuyerName.setBuyer(new dev.swirlit.indezy.model.InvoiceBuyer());
        qNullBuyerName.setLines(List.of());
        when(quoteRepo.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(qDraft, qNoDate, qOld, qFar, qNullBuyerName));
        when(interactionRepo.findByContactFreelanceIdAndOccurredOnBetween(eq(1L), any(), any())).thenReturn(List.of());
        when(noteRepo.findByFreelanceId(1L)).thenReturn(List.of());

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);
        assertThat(stats.getUnsubmittedReports()).isEmpty();
        assertThat(stats.getUpcomingBookings()).isEmpty();
        assertThat(stats.getExpiringQuotes()).hasSize(1);
        assertThat(stats.getTaxReminders()).hasSize(1);

        // market() edge branches: null benchmarks, null techStack, non-positive rate
        assertThat(dashboardStatsService.market(pNoStart)).isNull();
        dashboardStatsService.setBenchmarks(mock(OfferRateBenchmarkService.class));
        assertThat(dashboardStatsService.market(pNoStart)).isNull();
        pNoStart.setDailyRate(600);
        assertThat(dashboardStatsService.market(pNoStart)).isNull();
    }

    @Test
    void getDashboardStats_CoversYtdFinancialsInvoiceAndExpenseEdgeFilters() {
        dashboardStatsService.setClock(java.time.Clock.fixed(java.time.Instant.parse("2026-06-15T10:00:00Z"), java.time.ZoneOffset.UTC));
        var invoiceRepo = mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        var expenseRepo = mock(dev.swirlit.indezy.repository.ExpenseRepository.class);
        dashboardStatsService.setExtendedDashboardRepositories(null, null, null, null, invoiceRepo, expenseRepo, null);
        when(projectRepository.findByFreelanceId(1L)).thenReturn(List.of());

        // Invoices: DRAFT, null issueDate, prior year, EUR ISSUED with paidAmount, DRAFT credit note, USD credit note without rate
        dev.swirlit.indezy.model.Invoice iDraft = new dev.swirlit.indezy.model.Invoice();
        iDraft.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.DRAFT);
        iDraft.setKind(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE);
        iDraft.setCreditedInvoiceId(1L);
        dev.swirlit.indezy.model.Invoice iNoDate = new dev.swirlit.indezy.model.Invoice();
        iNoDate.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        dev.swirlit.indezy.model.Invoice iOldYear = new dev.swirlit.indezy.model.Invoice();
        iOldYear.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.PAID);
        iOldYear.setIssueDate(LocalDate.of(2025, 12, 1));
        dev.swirlit.indezy.model.Invoice iUsdCn = new dev.swirlit.indezy.model.Invoice();
        iUsdCn.setKind(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE);
        iUsdCn.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        iUsdCn.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        iUsdCn.setCreditedInvoiceId(500L);
        iUsdCn.setIssueDate(LocalDate.of(2026, 5, 1));
        iUsdCn.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("CN", java.math.BigDecimal.ONE,
            new java.math.BigDecimal("100"), java.math.BigDecimal.ZERO)));
        dev.swirlit.indezy.model.Invoice iEurPartial = new dev.swirlit.indezy.model.Invoice();
        iEurPartial.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        iEurPartial.setIssueDate(LocalDate.of(2026, 5, 2));
        iEurPartial.setPaidAmount(new java.math.BigDecimal("200"));
        iEurPartial.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Work", java.math.BigDecimal.ONE,
            new java.math.BigDecimal("500"), java.math.BigDecimal.ZERO)));
        when(invoiceRepo.findByFreelanceIdOrderByCreatedAtDesc(1L))
            .thenReturn(List.of(iDraft, iNoDate, iOldYear, iUsdCn, iEurPartial));

        // Expenses: null spentOn, prior year, null amount
        dev.swirlit.indezy.model.Expense eNullDate = new dev.swirlit.indezy.model.Expense();
        dev.swirlit.indezy.model.Expense eOld = new dev.swirlit.indezy.model.Expense();
        eOld.setSpentOn(LocalDate.of(2025, 1, 1));
        eOld.setAmount(java.math.BigDecimal.TEN);
        dev.swirlit.indezy.model.Expense eNullAmt = new dev.swirlit.indezy.model.Expense();
        eNullAmt.setSpentOn(LocalDate.of(2026, 2, 1));
        when(expenseRepo.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of(eNullDate, eOld, eNullAmt));

        DashboardStatsDto stats = dashboardStatsService.getDashboardStats(1L, null);
        assertThat(stats.getYtdFinancials().paidTtc()).isEqualByComparingTo("200.00");
        assertThat(stats.getYtdFinancials().expensesTtc()).isEqualByComparingTo("0");
    }

    @Test
    void getDashboardStats_CoversSeasonFiltersOnHeatmapAndStepsAndPartialExtendedRepos() {
        dashboardStatsService.setClock(java.time.Clock.fixed(java.time.Instant.parse("2026-06-15T10:00:00Z"), java.time.ZoneOffset.UTC));
        var interactionRepo = mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        var noteRepo = mock(dev.swirlit.indezy.repository.ProjectNoteRepository.class);
        var quoteRepo = mock(dev.swirlit.indezy.repository.QuoteRepository.class);
        var invoiceRepo = mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        var expenseRepo = mock(dev.swirlit.indezy.repository.ExpenseRepository.class);
        dashboardStatsService.setHeatmapRepositories(interactionRepo, noteRepo);

        dev.swirlit.indezy.model.Season s1 = new dev.swirlit.indezy.model.Season();
        s1.setId(5L);
        dev.swirlit.indezy.model.Season s2 = new dev.swirlit.indezy.model.Season();
        s2.setId(6L);
        Project pMatch = new Project();
        pMatch.setSeason(s1);
        Project pOther = new Project();
        pOther.setSeason(s2);
        Project pNoSeason = new Project();

        // Interactions, notes, and interview steps spanning null project, null season, matching season, and other season
        dev.swirlit.indezy.model.ContactInteraction iNullP = new dev.swirlit.indezy.model.ContactInteraction();
        iNullP.setOccurredOn(LocalDate.of(2026, 6, 10));
        dev.swirlit.indezy.model.ContactInteraction iNoS = new dev.swirlit.indezy.model.ContactInteraction();
        iNoS.setProject(pNoSeason);
        iNoS.setOccurredOn(LocalDate.of(2026, 6, 10));
        dev.swirlit.indezy.model.ContactInteraction iMatch = new dev.swirlit.indezy.model.ContactInteraction();
        iMatch.setProject(pMatch);
        iMatch.setOccurredOn(LocalDate.of(2026, 6, 10));
        dev.swirlit.indezy.model.ContactInteraction iOther = new dev.swirlit.indezy.model.ContactInteraction();
        iOther.setProject(pOther);
        iOther.setOccurredOn(LocalDate.of(2026, 6, 10));
        when(interactionRepo.findByContactFreelanceIdAndOccurredOnBetween(eq(1L), any(), any()))
            .thenReturn(List.of(iNullP, iNoS, iMatch, iOther));

        dev.swirlit.indezy.model.ProjectNote nNullP = new dev.swirlit.indezy.model.ProjectNote();
        nNullP.setCreatedAt(LocalDateTime.of(2026, 6, 10, 9, 0));
        dev.swirlit.indezy.model.ProjectNote nNoS = new dev.swirlit.indezy.model.ProjectNote();
        nNoS.setProject(pNoSeason);
        nNoS.setCreatedAt(LocalDateTime.of(2026, 6, 10, 9, 0));
        dev.swirlit.indezy.model.ProjectNote nMatch = new dev.swirlit.indezy.model.ProjectNote();
        nMatch.setProject(pMatch);
        nMatch.setCreatedAt(LocalDateTime.of(2026, 6, 10, 9, 0));
        dev.swirlit.indezy.model.ProjectNote nOther = new dev.swirlit.indezy.model.ProjectNote();
        nOther.setProject(pOther);
        nOther.setCreatedAt(LocalDateTime.of(2026, 6, 10, 9, 0));
        when(noteRepo.findByFreelanceId(1L)).thenReturn(List.of(nNullP, nNoS, nMatch, nOther));

        InterviewStep stNullP = new InterviewStep();
        stNullP.setDate(LocalDateTime.of(2026, 6, 16, 10, 0));
        InterviewStep stNoS = new InterviewStep();
        stNoS.setProject(pNoSeason);
        stNoS.setDate(LocalDateTime.of(2026, 6, 16, 10, 0));
        InterviewStep stMatch = new InterviewStep();
        stMatch.setProject(pMatch);
        stMatch.setDate(LocalDateTime.of(2026, 6, 16, 10, 0));
        InterviewStep stOther = new InterviewStep();
        stOther.setProject(pOther);
        stOther.setDate(LocalDateTime.of(2026, 6, 16, 10, 0));
        when(interviewStepRepository.findByFreelanceIdAndStatus(1L, dev.swirlit.indezy.model.enums.StepStatus.VALIDATED))
            .thenReturn(List.of(stNullP, stNoS, stMatch, stOther));
        when(interviewStepRepository.findByFreelanceIdAndDateBetween(eq(1L), any(), any()))
            .thenReturn(List.of(stNullP, stNoS, stMatch, stOther));
        when(projectRepository.findByFreelanceIdAndSeasonId(1L, 5L)).thenReturn(List.of());

        // Quote repo wired with null clientRepo + only expenseRepo wired (invoiceRepo null)
        when(quoteRepo.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of());
        when(expenseRepo.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of());
        dashboardStatsService.setExtendedDashboardRepositories(null, quoteRepo, null, null, null, expenseRepo, null);
        DashboardStatsDto stats1 = dashboardStatsService.getDashboardStats(1L, 5L);
        assertThat(stats1.getYtdFinancials()).isNotNull();

        // Only invoiceRepo wired (expenseRepo null)
        when(invoiceRepo.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of());
        dashboardStatsService.setExtendedDashboardRepositories(null, null, null, null, invoiceRepo, null, null);
        DashboardStatsDto stats2 = dashboardStatsService.getDashboardStats(1L, 5L);
        assertThat(stats2.getYtdFinancials()).isNotNull();
    }

    private static Project wonMission(Long id, String role, LocalDate start, LocalDate end) {
        Project p = new Project();
        p.setId(id);
        p.setRole(role);
        p.setStatus(ProjectStatus.WON);
        p.setStartDate(start);
        p.setEndedOn(end);
        return p;
    }
}
