package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.YearlyReviewDto;
import dev.swirlit.indezy.dto.YearlyReviewDto.Mission;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class YearlyReviewServiceTest {

    @Test
    void estimatesTheDaysOfTheMissionsWonThatTheYearCovers() {
        Project spring = mission(1L, "Java", LocalDate.of(2025, 9, 1), 6, 600, 218);
        Project summer = mission(2L, "Kafka", LocalDate.of(2026, 7, 1), null, 700, null);
        Project before = mission(3L, "Old", LocalDate.of(2024, 1, 1), 12, 500, 218);
        Project lost = mission(4L, "Lost", LocalDate.of(2026, 1, 1), 6, 900, 218);
        lost.setStatus(ProjectStatus.LOST);

        List<Mission> missions = YearlyReviewService.missions(List.of(summer, before, lost, spring), List.of(), 2026);

        assertThat(missions).extracting(Mission::role, Mission::end, Mission::days, Mission::reported, Mission::revenue)
            .containsExactly(
                // 1 January to 28 February: 59 days of 365, of 218 working days a year.
                tuple("Java", LocalDate.of(2026, 2, 28), 35.0, false, 21_000L),
                // Open-ended from 1 July: 184 days, at the 218 days a year assumed when none is stated.
                tuple("Kafka", null, 110.0, false, 77_000L));
    }

    @Test
    void takesTheDaysFromValidatedActivityReportsWhenAllCoveredMonthsAreReported() {
        Project kafka = mission(2L, "Kafka", LocalDate.of(2026, 7, 1), 2, 700, null);
        ActivityReport july = report(kafka, 2026, 7, 15, ActivityReportStatus.VALIDATED);
        ActivityReport august = report(kafka, 2026, 8, 3, ActivityReportStatus.VALIDATED);
        ActivityReport lastYear = report(kafka, 2025, 12, 20, ActivityReportStatus.VALIDATED);

        List<Mission> missions = YearlyReviewService.missions(List.of(kafka), List.of(july, august, lastYear), 2026);

        assertThat(missions).extracting(Mission::days, Mission::reported, Mission::revenue).containsExactly(tuple(18.0, true, 12_600L));
    }

    @Test
    void ignoresUnvalidatedReportsAndCombinesPartialValidatedReportsWithEstimates() {
        Project yearLong = mission(10L, "Platform", LocalDate.of(2026, 1, 1), 12, 600, 218);
        ActivityReport janValidated = report(yearLong, 2026, 1, 20, ActivityReportStatus.VALIDATED);
        ActivityReport febDraft = report(yearLong, 2026, 2, 5, ActivityReportStatus.DRAFT);
        ActivityReport marRejected = report(yearLong, 2026, 3, 2, ActivityReportStatus.REJECTED);

        List<Mission> missions = YearlyReviewService.missions(List.of(yearLong), List.of(janValidated, febDraft, marRejected), 2026);

        assertThat(missions).hasSize(1);
        // January validated (20d) + Feb–Dec estimated (~199.5d), never collapsed to 20d, and marked partial (reported=false)
        assertThat(missions.getFirst().days()).isGreaterThan(200.0);
        assertThat(missions.getFirst().reported()).isFalse();
    }

    @Test
    void includesWonMissionWithoutStartDateWhenValidatedReportsExistInYear() {
        Project undated = mission(11L, "Advisory", null, null, 800, null);
        ActivityReport march = report(undated, 2026, 3, 10, ActivityReportStatus.VALIDATED);

        List<Mission> missions = YearlyReviewService.missions(List.of(undated), List.of(march), 2026);

        assertThat(missions).extracting(Mission::role, Mission::start, Mission::end, Mission::days, Mission::reported, Mission::revenue)
            .containsExactly(tuple("Advisory", LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), 10.0, true, 8_000L));
    }

    @Test
    void addsUpTheYearAndItsAverageRateOverThePaidDays() {
        YearlyReviewDto.Totals totals = YearlyReviewService.totals(List.of(
            new Mission(1L, "A", null, 600, LocalDate.of(2026, 1, 1), null, 10, true, 6_000L),
            new Mission(2L, "B", null, 800, LocalDate.of(2026, 1, 1), null, 30, true, 24_000L),
            new Mission(3L, "C", null, null, LocalDate.of(2026, 1, 1), null, 5, false, null)));

        assertThat(totals).isEqualTo(new YearlyReviewDto.Totals(30_000, 45, 750, 3));
        assertThat(YearlyReviewService.totals(List.of()).averageDailyRate()).isNull();
    }

    @Test
    void countsTheOpportunitiesOpenedHowTheyEndedAndWhyTheyWereLost() {
        Project won = mission(1L, "A", LocalDate.of(2026, 1, 1), 6, 600, null);
        Project rate = lostFor(LostReason.RATE_TOO_LOW);
        Project rateAgain = lostFor(LostReason.RATE_TOO_LOW);
        Project filled = lostFor(LostReason.POSITION_FILLED);
        Project open = new Project();
        open.setStatus(ProjectStatus.INTERVIEW);

        YearlyReviewDto.Pipeline pipeline = YearlyReviewService.pipeline(List.of(won, rate, rateAgain, filled, open));

        assertThat(pipeline.opened()).isEqualTo(5);
        assertThat(pipeline.won()).isEqualTo(1);
        assertThat(pipeline.lost()).isEqualTo(3);
        assertThat(pipeline.conversionRate()).isEqualTo(25);
        assertThat(pipeline.lostReasons()).extracting(YearlyReviewDto.ReasonCount::reason, YearlyReviewDto.ReasonCount::count)
            .containsExactly(tuple(LostReason.RATE_TOO_LOW, 2), tuple(LostReason.POSITION_FILLED, 1));
        assertThat(YearlyReviewService.pipeline(List.of(open)).conversionRate()).isNull();
    }

    private static Project mission(Long id, String role, LocalDate start, Integer months, Integer rate, Integer daysPerYear) {
        Project project = new Project();
        project.setId(id);
        project.setRole(role);
        project.setStatus(ProjectStatus.WON);
        project.setStartDate(start);
        project.setDurationInMonths(months);
        project.setDailyRate(rate);
        project.setDaysPerYear(daysPerYear);
        Client client = new Client();
        client.setCompanyName("Acme");
        project.setClient(client);
        return project;
    }

    private static Project lostFor(LostReason reason) {
        Project project = new Project();
        project.setStatus(ProjectStatus.LOST);
        project.setLostReason(reason);
        return project;
    }

    private static ActivityReport report(Project project, int year, int month, int workedDays, ActivityReportStatus status) {
        ActivityReport report = new ActivityReport();
        report.setProject(project);
        report.setReportYear(year);
        report.setReportMonth(month);
        report.setStatus(status);
        report.setDays(java.util.stream.IntStream.rangeClosed(1, workedDays)
            .mapToObj(day -> new ActivityDay(LocalDate.of(year, month, day), ActivityDayType.ONSITE, false)).toList());
        return report;
    }

    @Test
    void computesForfaitMissionRevenueFromInvoicedHtOrFixedBudgetInsteadOfZero() {
        Project forfaitBudget = mission(10L, "Audit Architecture", LocalDate.of(2026, 3, 1), 2, 0, 218);
        forfaitBudget.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        forfaitBudget.setFixedBudget(15_000);

        Project forfaitInvoiced = mission(11L, "Refonte API", LocalDate.of(2026, 6, 1), 3, 0, 218);
        forfaitInvoiced.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        forfaitInvoiced.setFixedBudget(20_000);

        // Fully credited forfait in the year (net invoiced 0 or negative) must NOT fall back to phantom fixedBudget
        Project forfaitCredited = mission(12L, "Credited Forfait", LocalDate.of(2026, 8, 1), 2, 0, 218);
        forfaitCredited.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        forfaitCredited.setFixedBudget(25_000);

        var list = YearlyReviewService.missions(List.of(forfaitBudget, forfaitInvoiced, forfaitCredited), List.of(), 2026,
            java.util.Map.of(
                11L, new java.math.BigDecimal("18500.00"),
                12L, new java.math.BigDecimal("-500.00")));

        assertThat(list).extracting(dev.swirlit.indezy.dto.YearlyReviewDto.Mission::projectId,
                dev.swirlit.indezy.dto.YearlyReviewDto.Mission::revenue)
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple(10L, 15_000L),
                org.assertj.core.groups.Tuple.tuple(11L, 18_500L),
                org.assertj.core.groups.Tuple.tuple(12L, 0L));
    }

    private static dev.swirlit.indezy.model.Invoice sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind kind,
                                                                  dev.swirlit.indezy.model.enums.InvoiceStatus status,
                                                                  LocalDate date, int qty, String price) {
        dev.swirlit.indezy.model.Invoice inv = new dev.swirlit.indezy.model.Invoice();
        inv.setProjectId(10L);
        inv.setKind(kind);
        inv.setStatus(status);
        inv.setIssueDate(date);
        dev.swirlit.indezy.model.InvoiceLine line = new dev.swirlit.indezy.model.InvoiceLine();
        line.setQuantity(java.math.BigDecimal.valueOf(qty));
        line.setUnitPrice(new java.math.BigDecimal(price));
        line.setVatRate(new java.math.BigDecimal("20"));
        inv.setLines(List.of(line));
        return inv;
    }

    @Test
    void reviewAndRenderPdfBuildFullFinancialsNetworkAndSkills() {
        var projects = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ProjectRepository.class);
        var reports = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ActivityReportRepository.class);
        var clients = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ClientRepository.class);
        var contacts = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactRepository.class);
        var interactions = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        var freelances = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.FreelanceRepository.class);
        var pdfRenderer = org.mockito.Mockito.mock(dev.swirlit.indezy.pdf.YearlyReviewPdfRenderer.class);
        var invoices = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        var expenses = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ExpenseRepository.class);
        var quotes = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.QuoteRepository.class);
        var trainings = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.TrainingRepository.class);
        var testimonials = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.TestimonialRepository.class);

        var clock = java.time.Clock.fixed(java.time.Instant.parse("2026-12-20T10:00:00Z"), java.time.ZoneOffset.UTC);
        YearlyReviewService svc = new YearlyReviewService(projects, reports, clients, contacts, interactions,
            freelances, pdfRenderer, clock, Transactions.inline());
        svc.setExtendedRepositories(invoices, expenses, quotes, trainings, testimonials);

        Project p = mission(10L, "Refonte", LocalDate.of(2026, 2, 1), 6, 0, 218);
        p.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        p.setTechStack("Java, Angular");
        p.setCreatedAt(java.time.LocalDateTime.of(2026, 1, 15, 9, 0));

        Client direct = new Client();
        direct.setIsFinal(true);
        direct.setCreatedAt(java.time.LocalDateTime.of(2026, 2, 1, 9, 0));
        Client esn = new Client();
        esn.setIsFinal(false);
        esn.setCreatedAt(java.time.LocalDateTime.of(2026, 3, 1, 9, 0));
        dev.swirlit.indezy.model.Contact contact = new dev.swirlit.indezy.model.Contact();
        contact.setCreatedAt(java.time.LocalDateTime.of(2026, 4, 1, 9, 0));

        dev.swirlit.indezy.model.Freelance fl = new dev.swirlit.indezy.model.Freelance();
        fl.setFirstName("Zaid");
        fl.setLastName("Dev");

        var paidInv = sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind.INVOICE,
            dev.swirlit.indezy.model.enums.InvoiceStatus.PAID, LocalDate.of(2026, 4, 1), 10, "1000");
        paidInv.setId(100L);
        var credit = sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE,
            dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED, LocalDate.of(2026, 5, 1), 1, "1000");
        credit.setCreditedInvoiceId(100L);

        dev.swirlit.indezy.model.Expense exp = new dev.swirlit.indezy.model.Expense();
        exp.setSpentOn(LocalDate.of(2026, 3, 10));
        exp.setAmount(new java.math.BigDecimal("600"));
        exp.setVat(new java.math.BigDecimal("100"));

        dev.swirlit.indezy.model.Quote qAcc = new dev.swirlit.indezy.model.Quote();
        qAcc.setStatus(dev.swirlit.indezy.model.enums.QuoteStatus.ACCEPTED);
        qAcc.setIssueDate(LocalDate.of(2026, 2, 1));
        dev.swirlit.indezy.model.Quote qRef = new dev.swirlit.indezy.model.Quote();
        qRef.setStatus(dev.swirlit.indezy.model.enums.QuoteStatus.REFUSED);
        qRef.setCreatedAt(java.time.LocalDateTime.of(2026, 3, 1, 9, 0));

        dev.swirlit.indezy.model.Training tr = new dev.swirlit.indezy.model.Training();
        tr.setStartsOn(LocalDate.of(2026, 5, 1));
        tr.setHours(21);
        tr.setCertifiedOn(LocalDate.of(2026, 6, 1));
        tr.setCertification("CKA");

        dev.swirlit.indezy.model.Testimonial test = new dev.swirlit.indezy.model.Testimonial();
        test.setReceivedAt(java.time.Instant.parse("2026-07-01T10:00:00Z"));
        test.setStatus(dev.swirlit.indezy.model.enums.TestimonialStatus.APPROVED);

        org.mockito.Mockito.when(projects.findByFreelanceId(1L)).thenReturn(List.of(p));
        org.mockito.Mockito.when(reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(clients.findByFreelanceId(1L)).thenReturn(List.of(direct, esn));
        org.mockito.Mockito.when(contacts.findByFreelanceId(1L)).thenReturn(List.of(contact));
        org.mockito.Mockito.when(interactions.countByContactFreelanceIdAndOccurredOnBetween(
            org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(4L);
        org.mockito.Mockito.when(freelances.findById(1L)).thenReturn(java.util.Optional.of(fl));
        org.mockito.Mockito.when(freelances.findBilledDaysTarget(1L)).thenReturn(java.util.Optional.of(210));
        org.mockito.Mockito.when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(paidInv, credit));
        org.mockito.Mockito.when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of(exp));
        org.mockito.Mockito.when(quotes.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(qAcc, qRef));
        org.mockito.Mockito.when(trainings.findByFreelanceIdOrderByStartsOnDescIdDesc(1L)).thenReturn(List.of(tr));
        org.mockito.Mockito.when(testimonials.findByFreelanceIdOrderByIdDesc(1L)).thenReturn(List.of(test));
        org.mockito.Mockito.when(pdfRenderer.render(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any())).thenReturn(new byte[]{1, 2});

        YearlyReviewDto dto = svc.review(1L, 2026);
        assertThat(dto.financials().invoicedHt()).isEqualByComparingTo("9000.00");
        assertThat(dto.financials().paidTtc()).isEqualByComparingTo("10800.00");
        assertThat(dto.financials().forfaitInvoicedHt()).isEqualByComparingTo("9000.00");
        assertThat(dto.financials().expensesHt()).isEqualByComparingTo("500.00");
        assertThat(dto.financials().quoteConversionRate()).isEqualTo(50);
        assertThat(dto.financials().certificationsEarned()).isEqualTo(1);
        assertThat(dto.financials().testimonialsApproved()).isEqualTo(1);

        assertThat(svc.renderPdf(1L, 2026, dev.swirlit.indezy.model.enums.DocumentLanguage.EN).fileName())
            .isEqualTo("indezy-year-in-review-2026.pdf");
        assertThat(svc.renderPdf(1L, 2026, dev.swirlit.indezy.model.enums.DocumentLanguage.FR).fileName())
            .isEqualTo("indezy-bilan-2026.pdf");
    }

    @Test
    void handlesValidatedReportsOutsidePlannedDatesWithoutNegativeDays() {
        // Mission ended in 2025 but received a validated overrun CRA in Jan 2026
        Project priorYear = mission(20L, "Legacy", LocalDate.of(2025, 1, 1), 11, 600, 218);
        ActivityReport janOverrun = report(priorYear, 2026, 1, 5, ActivityReportStatus.VALIDATED);

        // Mission scheduled for 2027 but received a validated prep CRA in Dec 2026
        Project nextYear = mission(21L, "Upcoming", LocalDate.of(2027, 6, 1), 6, 700, 218);
        ActivityReport decPrep = report(nextYear, 2026, 12, 4, ActivityReportStatus.VALIDATED);

        // Mission scheduled Mar-Apr 2026 with an extra validated CRA in May 2026
        Project extended = mission(22L, "Extended", LocalDate.of(2026, 3, 1), 2, 500, 218);
        ActivityReport mar = report(extended, 2026, 3, 20, ActivityReportStatus.VALIDATED);
        ActivityReport apr = report(extended, 2026, 4, 18, ActivityReportStatus.VALIDATED);
        ActivityReport may = report(extended, 2026, 5, 6, ActivityReportStatus.VALIDATED);

        List<Mission> missions = YearlyReviewService.missions(
            List.of(priorYear, nextYear, extended), List.of(janOverrun, decPrep, mar, apr, may), 2026);

        assertThat(missions).extracting(Mission::role, Mission::days, Mission::reported, Mission::revenue)
            .containsExactly(
                tuple("Legacy", 5.0, true, 3_000L),
                tuple("Extended", 44.0, true, 22_000L),
                tuple("Upcoming", 4.0, true, 2_800L));
    }

    @Test
    void returnsNullFinancialsWhenExtendedRepositoriesAreAbsent() {
        var projects = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ProjectRepository.class);
        var reports = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ActivityReportRepository.class);
        var clients = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ClientRepository.class);
        var contacts = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactRepository.class);
        var interactions = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        var freelances = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.FreelanceRepository.class);
        var pdfRenderer = org.mockito.Mockito.mock(dev.swirlit.indezy.pdf.YearlyReviewPdfRenderer.class);
        var clock = java.time.Clock.fixed(java.time.Instant.parse("2026-12-20T10:00:00Z"), java.time.ZoneOffset.UTC);

        YearlyReviewService bare = new YearlyReviewService(projects, reports, clients, contacts, interactions,
            freelances, pdfRenderer, clock, Transactions.inline());
        org.mockito.Mockito.when(projects.findByFreelanceId(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(clients.findByFreelanceId(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(contacts.findByFreelanceId(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(freelances.findById(1L)).thenReturn(java.util.Optional.empty());
        org.mockito.Mockito.when(freelances.findBilledDaysTarget(1L)).thenReturn(java.util.Optional.empty());

        YearlyReviewDto bareDto = bare.review(1L, 2026);
        assertThat(bareDto.name()).isEmpty();
        assertThat(bareDto.financials()).isNull();
    }

    @Test
    void handlesFxPartialPaymentsUndecidedQuotesAndEdgeCases() {
        var projects = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ProjectRepository.class);
        var reports = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ActivityReportRepository.class);
        var clients = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ClientRepository.class);
        var contacts = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactRepository.class);
        var interactions = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        var freelances = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.FreelanceRepository.class);
        var pdfRenderer = org.mockito.Mockito.mock(dev.swirlit.indezy.pdf.YearlyReviewPdfRenderer.class);
        var invoices = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        var expenses = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ExpenseRepository.class);
        var quotes = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.QuoteRepository.class);
        var trainings = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.TrainingRepository.class);
        var testimonials = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.TestimonialRepository.class);
        var clock = java.time.Clock.fixed(java.time.Instant.parse("2026-12-20T10:00:00Z"), java.time.ZoneOffset.UTC);

        YearlyReviewService svc = new YearlyReviewService(projects, reports, clients, contacts, interactions,
            freelances, pdfRenderer, clock, Transactions.inline());
        svc.setExtendedRepositories(invoices, expenses, quotes, trainings, testimonials);

        Project forfaitZero = mission(30L, "ZeroBudget", LocalDate.of(2026, 4, 1), 2, 0, 218);
        forfaitZero.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        forfaitZero.setFixedBudget(0);
        forfaitZero.setClient(null);
        Project regieZero = mission(31L, "ProBono", LocalDate.of(2026, 5, 1), 1, 0, 218);
        Project nullStatus = new Project();
        nullStatus.setStatus(null);
        org.mockito.Mockito.when(projects.findByFreelanceId(1L)).thenReturn(List.of(forfaitZero, regieZero, nullStatus));
        org.mockito.Mockito.when(reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of(
            report(forfaitZero, 2026, 3, 2, ActivityReportStatus.VALIDATED),
            report(forfaitZero, 2026, 4, 10, ActivityReportStatus.VALIDATED)));
        org.mockito.Mockito.when(clients.findByFreelanceId(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(contacts.findByFreelanceId(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(freelances.findById(1L)).thenReturn(java.util.Optional.empty());
        org.mockito.Mockito.when(freelances.findBilledDaysTarget(1L)).thenReturn(java.util.Optional.empty());

        var invPartialUsd = sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind.INVOICE,
            dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED, LocalDate.of(2026, 6, 1), 1, "1000");
        invPartialUsd.setId(200L);
        invPartialUsd.setProjectId(31L);
        invPartialUsd.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        invPartialUsd.setExchangeRate(new java.math.BigDecimal("0.90"));
        invPartialUsd.setPaidAmount(new java.math.BigDecimal("500"));
        var invUsdNoRate = sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind.INVOICE,
            dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED, LocalDate.of(2026, 7, 1), 1, "200");
        invUsdNoRate.setProjectId(null);
        invUsdNoRate.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        invUsdNoRate.setPaidAmount(new java.math.BigDecimal("50"));
        var invCreditNonForfait = sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE,
            dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED, LocalDate.of(2026, 8, 1), 1, "100");
        invCreditNonForfait.setProjectId(31L);
        invCreditNonForfait.setCreditedInvoiceId(200L);
        invCreditNonForfait.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        org.mockito.Mockito.when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(
            sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind.INVOICE,
                dev.swirlit.indezy.model.enums.InvoiceStatus.DRAFT, LocalDate.of(2026, 2, 1), 1, "500"),
            sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind.INVOICE,
                dev.swirlit.indezy.model.enums.InvoiceStatus.PAID, LocalDate.of(2025, 12, 1), 1, "500"),
            invPartialUsd, invUsdNoRate, invCreditNonForfait));
        org.mockito.Mockito.when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of(
            expense(LocalDate.of(2026, 3, 1), "100"), expense(LocalDate.of(2025, 3, 1), "500"),
            expense(LocalDate.of(2026, 4, 1), null)));
        org.mockito.Mockito.when(quotes.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(
            quote(dev.swirlit.indezy.model.enums.QuoteStatus.DRAFT, LocalDate.of(2026, 1, 10)),
            quote(dev.swirlit.indezy.model.enums.QuoteStatus.SENT, LocalDate.of(2026, 2, 10)),
            new dev.swirlit.indezy.model.Quote()));
        org.mockito.Mockito.when(trainings.findByFreelanceIdOrderByStartsOnDescIdDesc(1L)).thenReturn(List.of(
            training(LocalDate.of(2026, 1, 15), LocalDate.of(2026, 2, 1), "  "),
            training(LocalDate.of(2025, 11, 1), LocalDate.of(2026, 1, 10), "AWS")));
        dev.swirlit.indezy.model.Testimonial tPending = new dev.swirlit.indezy.model.Testimonial();
        tPending.setReceivedAt(java.time.Instant.parse("2026-05-01T10:00:00Z"));
        tPending.setStatus(dev.swirlit.indezy.model.enums.TestimonialStatus.RECEIVED);
        org.mockito.Mockito.when(testimonials.findByFreelanceIdOrderByIdDesc(1L))
            .thenReturn(List.of(tPending, new dev.swirlit.indezy.model.Testimonial()));

        YearlyReviewDto dto = svc.review(1L, 2026);
        assertThat(dto.financials().quotesSent()).isEqualTo(1);
        assertThat(dto.financials().quoteConversionRate()).isNull();
        assertThat(dto.financials().trainingsCount()).isEqualTo(1);
        assertThat(dto.financials().trainingHours()).isZero();
        assertThat(dto.financials().certificationsEarned()).isEqualTo(1);
        assertThat(dto.financials().testimonialsReceived()).isEqualTo(1);
        assertThat(dto.financials().testimonialsApproved()).isZero();
        assertThat(dto.financials().expensesHt()).isEqualByComparingTo("100.00");
        assertThat(dto.financials().paidTtc()).isEqualByComparingTo("500.00");
        assertThat(dto.missions()).extracting(Mission::revenue).containsOnly((Long) null);
    }

    private static dev.swirlit.indezy.model.Expense expense(LocalDate spentOn, String amount) {
        dev.swirlit.indezy.model.Expense e = new dev.swirlit.indezy.model.Expense();
        e.setSpentOn(spentOn);
        e.setAmount(amount == null ? null : new java.math.BigDecimal(amount));
        return e;
    }

    private static dev.swirlit.indezy.model.Quote quote(dev.swirlit.indezy.model.enums.QuoteStatus status, LocalDate issueDate) {
        dev.swirlit.indezy.model.Quote q = new dev.swirlit.indezy.model.Quote();
        q.setStatus(status);
        q.setIssueDate(issueDate);
        return q;
    }

    private static dev.swirlit.indezy.model.Training training(LocalDate startsOn, LocalDate certifiedOn, String cert) {
        dev.swirlit.indezy.model.Training t = new dev.swirlit.indezy.model.Training();
        t.setStartsOn(startsOn);
        t.setCertifiedOn(certifiedOn);
        t.setCertification(cert);
        return t;
    }

    @Test
    void coversNullExtendedSubReposNullDatesMissingClientAndUnreasonedLosses() {
        var projects = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ProjectRepository.class);
        var reports = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ActivityReportRepository.class);
        var clients = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ClientRepository.class);
        var contacts = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactRepository.class);
        var interactions = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        var freelances = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.FreelanceRepository.class);
        var pdfRenderer = org.mockito.Mockito.mock(dev.swirlit.indezy.pdf.YearlyReviewPdfRenderer.class);
        var invoices = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        var expenses = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ExpenseRepository.class);
        var quotes = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.QuoteRepository.class);
        var trainings = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.TrainingRepository.class);
        var testimonials = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.TestimonialRepository.class);
        var clock = java.time.Clock.fixed(java.time.Instant.parse("2026-12-20T10:00:00Z"), java.time.ZoneOffset.UTC);

        // Only invoices wired -> other 4 null branches exercised
        YearlyReviewService onlyInv = new YearlyReviewService(projects, reports, clients, contacts, interactions,
            freelances, pdfRenderer, clock, Transactions.inline());
        onlyInv.setExtendedRepositories(invoices, null, null, null, null);
        org.mockito.Mockito.when(projects.findByFreelanceId(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(clients.findByFreelanceId(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(contacts.findByFreelanceId(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(freelances.findById(1L)).thenReturn(java.util.Optional.empty());
        org.mockito.Mockito.when(freelances.findBilledDaysTarget(1L)).thenReturn(java.util.Optional.empty());
        org.mockito.Mockito.when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of());
        assertThat(onlyInv.review(1L, 2026).financials().invoicedHt()).isEqualByComparingTo("0");

        // All repos wired with null dates, wrong years, EUR partial paid, null paidAmount, CREDITED invoice, null cert, lost without reason
        YearlyReviewService svc = new YearlyReviewService(projects, reports, clients, contacts, interactions,
            freelances, pdfRenderer, clock, Transactions.inline());
        svc.setExtendedRepositories(invoices, expenses, quotes, trainings, testimonials);

        Project forfaitNullBudget = mission(40L, "NullBudget", LocalDate.of(2026, 2, 1), 2, null, null);
        forfaitNullBudget.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        forfaitNullBudget.setFixedBudget(null);
        forfaitNullBudget.setCreatedAt(java.time.LocalDateTime.of(2025, 12, 1, 9, 0));
        Project regieNullRate = mission(41L, "NullRate", LocalDate.of(2026, 3, 1), 2, null, null);
        Project lostNoReason = new Project();
        lostNoReason.setStatus(ProjectStatus.LOST);
        lostNoReason.setCreatedAt(java.time.LocalDateTime.of(2026, 4, 1, 9, 0));
        ActivityReport orphanRep = new ActivityReport();
        orphanRep.setReportYear(2026);
        orphanRep.setReportMonth(3);
        orphanRep.setStatus(ActivityReportStatus.VALIDATED);
        orphanRep.setProject(null);
        org.mockito.Mockito.when(projects.findByFreelanceId(1L)).thenReturn(List.of(forfaitNullBudget, regieNullRate, lostNoReason));
        org.mockito.Mockito.when(reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of(orphanRep));

        var eurPartial = sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind.INVOICE,
            dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED, LocalDate.of(2026, 5, 1), 1, "1000");
        eurPartial.setId(null);
        eurPartial.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.EUR);
        eurPartial.setPaidAmount(new java.math.BigDecimal("300"));
        var unpaidIssued = sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind.INVOICE,
            dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED, LocalDate.of(2026, 6, 1), 1, "200");
        unpaidIssued.setPaidAmount(java.math.BigDecimal.ZERO);
        var noDateInv = sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind.INVOICE,
            dev.swirlit.indezy.model.enums.InvoiceStatus.PAID, null, 1, "100");
        var creditedInv = sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind.INVOICE,
            dev.swirlit.indezy.model.enums.InvoiceStatus.CREDITED, LocalDate.of(2026, 7, 1), 1, "100");
        var draftCredit = sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE,
            dev.swirlit.indezy.model.enums.InvoiceStatus.DRAFT, LocalDate.of(2026, 7, 2), 1, "100");
        draftCredit.setCreditedInvoiceId(500L);
        org.mockito.Mockito.when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L))
            .thenReturn(List.of(eurPartial, unpaidIssued, noDateInv, creditedInv, draftCredit));

        org.mockito.Mockito.when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L))
            .thenReturn(List.of(expense(null, "50")));
        dev.swirlit.indezy.model.Quote oldQuote = new dev.swirlit.indezy.model.Quote();
        oldQuote.setStatus(dev.swirlit.indezy.model.enums.QuoteStatus.SENT);
        oldQuote.setCreatedAt(java.time.LocalDateTime.of(2025, 6, 1, 9, 0));
        org.mockito.Mockito.when(quotes.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(oldQuote));
        org.mockito.Mockito.when(trainings.findByFreelanceIdOrderByStartsOnDescIdDesc(1L)).thenReturn(List.of(
            training(null, LocalDate.of(2025, 1, 1), "Old"),
            training(null, LocalDate.of(2026, 1, 1), null)));
        dev.swirlit.indezy.model.Testimonial oldTest = new dev.swirlit.indezy.model.Testimonial();
        oldTest.setReceivedAt(java.time.Instant.parse("2025-05-01T10:00:00Z"));
        org.mockito.Mockito.when(testimonials.findByFreelanceIdOrderByIdDesc(1L)).thenReturn(List.of(oldTest));

        YearlyReviewDto dto = svc.review(1L, 2026);
        assertThat(dto.financials().paidTtc()).isEqualByComparingTo("300.00");
        assertThat(dto.financials().certificationsEarned()).isZero();
        assertThat(dto.financials().testimonialsReceived()).isZero();
        assertThat(dto.pipeline().lost()).isEqualTo(1);
        assertThat(dto.pipeline().lostReasons()).isEmpty();
    }

    @Test
    void coversSingleExtendedSubReposNullCreditTargetNullPaidExpenseVatMidMonthSegmentsAndNullStatusInYear() {
        var projects = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ProjectRepository.class);
        var reports = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ActivityReportRepository.class);
        var clients = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ClientRepository.class);
        var contacts = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactRepository.class);
        var interactions = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        var freelances = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.FreelanceRepository.class);
        var pdfRenderer = org.mockito.Mockito.mock(dev.swirlit.indezy.pdf.YearlyReviewPdfRenderer.class);
        var invoices = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        var expenses = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ExpenseRepository.class);
        var quotes = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.QuoteRepository.class);
        var trainings = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.TrainingRepository.class);
        var testimonials = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.TestimonialRepository.class);
        var clock = java.time.Clock.fixed(java.time.Instant.parse("2026-12-20T10:00:00Z"), java.time.ZoneOffset.UTC);

        org.mockito.Mockito.when(projects.findByFreelanceId(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(clients.findByFreelanceId(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(contacts.findByFreelanceId(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(freelances.findById(1L)).thenReturn(java.util.Optional.empty());
        org.mockito.Mockito.when(freelances.findBilledDaysTarget(1L)).thenReturn(java.util.Optional.empty());
        org.mockito.Mockito.when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(quotes.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(trainings.findByFreelanceIdOrderByStartsOnDescIdDesc(1L)).thenReturn(List.of());
        org.mockito.Mockito.when(testimonials.findByFreelanceIdOrderByIdDesc(1L)).thenReturn(List.of());

        // Each individual extended repo wired alone with invoices==null covers all L117 & L127 branches
        YearlyReviewService svc = new YearlyReviewService(projects, reports, clients, contacts, interactions,
            freelances, pdfRenderer, clock, Transactions.inline());
        svc.setExtendedRepositories(null, expenses, null, null, null);
        assertThat(svc.review(1L, 2026).financials()).isNotNull();
        svc.setExtendedRepositories(null, null, quotes, null, null);
        assertThat(svc.review(1L, 2026).financials()).isNotNull();
        svc.setExtendedRepositories(null, null, null, trainings, null);
        assertThat(svc.review(1L, 2026).financials()).isNotNull();
        svc.setExtendedRepositories(null, null, null, null, testimonials);
        assertThat(svc.review(1L, 2026).financials()).isNotNull();

        // Full review with:
        // - credit note having creditedInvoiceId == null; issued invoice with paidAmount == null; expense with non-null VAT
        // - mid-month start & end mission (2026-03-15 .. 2026-05-10) with report only for April -> hits segStart/segEnd & end inside year
        // - multi-year mission ending 2027-06-30 with report for January -> hits end.isAfter(last)
        // - open-ended mission (durationMonths == null, endedOn == null) with report for February -> hits end == null
        // - in-year project with null status -> hits pipeline() status != null false
        svc.setExtendedRepositories(invoices, expenses, quotes, trainings, testimonials);
        Project midMonth = mission(60L, "MidMonth", LocalDate.of(2026, 3, 15), null, 600, 218);
        midMonth.setEndedOn(LocalDate.of(2026, 5, 10));
        Project multiYear = mission(61L, "MultiYear", LocalDate.of(2026, 1, 1), 18, 650, 218);
        Project openEnded = mission(62L, "OpenEnded", LocalDate.of(2026, 2, 1), null, 620, 218);
        Project inYearNullStatus = new Project();
        inYearNullStatus.setStatus(null);
        inYearNullStatus.setCreatedAt(java.time.LocalDateTime.of(2026, 6, 1, 10, 0));
        org.mockito.Mockito.when(projects.findByFreelanceId(1L)).thenReturn(List.of(midMonth, multiYear, openEnded, inYearNullStatus));
        org.mockito.Mockito.when(reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of(
            report(midMonth, 2026, 4, 20, ActivityReportStatus.VALIDATED),
            report(multiYear, 2026, 1, 21, ActivityReportStatus.VALIDATED),
            report(openEnded, 2026, 2, 18, ActivityReportStatus.VALIDATED)));

        var cnNoTarget = sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE,
            dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED, LocalDate.of(2026, 5, 1), 1, "50");
        cnNoTarget.setCreditedInvoiceId(null);
        var issuedNullPaid = sampleInvoice(dev.swirlit.indezy.model.enums.InvoiceKind.INVOICE,
            dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED, LocalDate.of(2026, 5, 2), 1, "300");
        issuedNullPaid.setPaidAmount(null);
        org.mockito.Mockito.when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(cnNoTarget, issuedNullPaid));

        var expWithVat = expense(LocalDate.of(2026, 4, 1), "120");
        expWithVat.setVat(new java.math.BigDecimal("20"));
        org.mockito.Mockito.when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of(expWithVat));

        YearlyReviewDto res = svc.review(1L, 2026);
        assertThat(res.financials().expensesHt()).isEqualByComparingTo("100");
        assertThat(res.missions()).hasSize(3);
        assertThat(res.pipeline().lost()).isZero();
    }
}
