package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.dto.PurchaseOrderDtos;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.PurchaseOrder;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.PurchaseOrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PurchaseOrderServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 10, 27);

    private final PurchaseOrderRepository orders = mock(PurchaseOrderRepository.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final ActivityReportRepository reports = mock(ActivityReportRepository.class);
    private final PurchaseOrderService service = new PurchaseOrderService(orders, projects, reports,
        Clock.fixed(TODAY.atTime(10, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC));
    private Project project;

    @BeforeEach
    void mission() {
        Freelance freelance = new Freelance();
        freelance.setId(7L);
        project = new Project();
        project.setId(2L);
        project.setRole("Architecte");
        project.setFreelance(freelance);
        project.setDailyRate(500);
        when(projects.findById(2L)).thenReturn(Optional.of(project));
        ActivityReport report = new ActivityReport();
        report.setProject(project);
        report.setDays(List.of(new ActivityDay(LocalDate.of(2026, 10, 5), ActivityDayType.ONSITE, false),
            new ActivityDay(LocalDate.of(2026, 10, 6), ActivityDayType.REMOTE, false),
            new ActivityDay(LocalDate.of(2026, 10, 7), ActivityDayType.ONSITE, false),
            new ActivityDay(LocalDate.of(2026, 10, 8), ActivityDayType.REMOTE, false)));
        when(reports.findByProjectIdOrderByReportYearDescReportMonthDesc(2L)).thenReturn(List.of(report));
        when(reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(7L)).thenReturn(List.of(report));
    }

    @Test
    void takesTheClosestOfBothCeilings() {
        // Four days of ten (40 %), but €2,000 of €2,100 (95 %), so 0.2 days left at €500.
        PurchaseOrder order = order(1L, LocalDate.of(2026, 10, 1), null, "10", "2100");
        when(orders.findByProjectIdOrderByIdAsc(2L)).thenReturn(List.of(order));

        PurchaseOrderDtos.Usage usage = service.list(7L, 2L).get(0).usage();

        assertThat(usage.share()).isEqualByComparingTo("0.9524");
        assertThat(usage.daysLeft()).isEqualByComparingTo("0.20");
        assertThat(usage.level()).isEqualTo(PurchaseOrderDtos.Level.NEAR);
    }

    @Test
    void cannotFollowEurosWithoutADailyRate() {
        project.setDailyRate(null);
        PurchaseOrder order = order(1L, LocalDate.of(2026, 10, 1), null, null, "1000");
        when(orders.findByProjectIdOrderByIdAsc(2L)).thenReturn(List.of(order));

        PurchaseOrderDtos.Usage usage = service.list(7L, 2L).get(0).usage();

        assertThat(usage.amount()).isNull();
        assertThat(usage.share()).isNull();
        assertThat(usage.daysLeft()).isNull();
        assertThat(usage.level()).isEqualTo(PurchaseOrderDtos.Level.OK);
    }

    @Test
    void alertsOnlyOnOrdersRunningToday() {
        // Exceeded orders stay alerted even past periodEnd; non-exceeded ended orders and future orders do not alert.
        PurchaseOrder full = order(1L, LocalDate.of(2026, 10, 1), null, "4", null);
        PurchaseOrder future = order(2L, TODAY.plusDays(1), null, "1", null);
        PurchaseOrder endedExceeded = order(3L, LocalDate.of(2026, 10, 1), TODAY.minusDays(1), "1", null);
        PurchaseOrder endsToday = order(4L, LocalDate.of(2026, 10, 1), TODAY, "3", null);
        PurchaseOrder endedNear = order(5L, LocalDate.of(2026, 10, 1), TODAY.minusDays(1), "4", null);
        when(orders.findByProjectFreelanceIdOrderByIdAsc(7L)).thenReturn(List.of(full, future, endedExceeded, endsToday, endedNear));

        List<DashboardStatsDto.PurchaseOrderAlert> alerts = service.alerts(7L);

        assertThat(alerts).extracting(DashboardStatsDto.PurchaseOrderAlert::getOrderId).containsExactly(3L, 4L, 1L);
        assertThat(alerts.get(0).isExceeded()).isTrue();
        assertThat(alerts.get(1).isExceeded()).isTrue();
        assertThat(alerts.get(2).isExceeded()).isFalse();
        assertThat(alerts.get(2).getPercentUsed()).isEqualTo(100);
    }

    @Test
    void refusesAnAmendmentEndingBeforeItsOrderStarts() {
        PurchaseOrder order = order(1L, LocalDate.of(2026, 10, 1), null, "4", null);
        PurchaseOrder amendment = order(5L, null, null, "1", null);
        amendment.setAmendsId(1L);
        when(orders.findByIdAndProjectFreelanceId(5L, 7L)).thenReturn(Optional.of(amendment));
        when(orders.findById(1L)).thenReturn(Optional.of(order));
        when(orders.save(any())).thenAnswer(call -> call.getArgument(0));

        assertThatThrownBy(() -> service.update(7L, 5L, new PurchaseOrderDtos.Write(null, "A", null, LocalDate.of(2026, 9, 30), null,
            null, null))).isInstanceOf(FieldRejectedException.class).hasMessage("The end comes before the start");
    }

    @Test
    void forfaitPoInvoicedUsageConvertsFxToEurosAndDoesNotDoubleSubtractCreditedInvoices() {
        project.setDailyRate(0);
        project.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        PurchaseOrder order = order(1L, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 31), null, "20000");
        when(orders.findByProjectIdOrderByIdAsc(2L)).thenReturn(List.of(order));

        dev.swirlit.indezy.repository.InvoiceRepository invoiceRepo = mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        dev.swirlit.indezy.model.Invoice usdPaid = new dev.swirlit.indezy.model.Invoice();
        usdPaid.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.PAID);
        usdPaid.setIssueDate(LocalDate.of(2026, 10, 15));
        usdPaid.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        usdPaid.setExchangeRate(new BigDecimal("0.90"));
        usdPaid.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Lot 1", BigDecimal.ONE, new BigDecimal("10000"), BigDecimal.ZERO)));

        dev.swirlit.indezy.model.Invoice credited = new dev.swirlit.indezy.model.Invoice();
        credited.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.CREDITED);
        credited.setIssueDate(LocalDate.of(2026, 10, 20));
        credited.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Lot 2", BigDecimal.ONE, new BigDecimal("5000"), BigDecimal.ZERO)));

        dev.swirlit.indezy.model.Invoice note = new dev.swirlit.indezy.model.Invoice();
        note.setKind(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE);
        note.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        note.setIssueDate(LocalDate.of(2026, 10, 22));
        note.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Lot 2", BigDecimal.ONE, new BigDecimal("5000"), BigDecimal.ZERO)));

        when(invoiceRepo.findByProjectId(2L)).thenReturn(List.of(usdPaid, credited, note));
        service.setInvoices(invoiceRepo);

        PurchaseOrderDtos.Usage usage = service.list(7L, 2L).getFirst().usage();
        // 10000 USD * 0.90 = 9000 EUR; credited (+5000) + credit note (-5000) = 0 -> net 9000 EUR
        assertThat(usage.amount()).isEqualByComparingTo("9000.00");
    }

    @Test
    void excludesRejectedActivityReportsFromPurchaseOrderUsage() {
        ActivityReport validated = new ActivityReport();
        validated.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.VALIDATED);
        validated.setDays(List.of(new ActivityDay(LocalDate.of(2026, 10, 5), ActivityDayType.ONSITE, false)));

        ActivityReport rejected = new ActivityReport();
        rejected.setStatus(dev.swirlit.indezy.model.enums.ActivityReportStatus.REJECTED);
        rejected.setDays(List.of(
            new ActivityDay(LocalDate.of(2026, 10, 6), ActivityDayType.ONSITE, false),
            new ActivityDay(LocalDate.of(2026, 10, 7), ActivityDayType.ONSITE, false),
            new ActivityDay(LocalDate.of(2026, 10, 8), ActivityDayType.ONSITE, false)));

        when(reports.findByProjectIdOrderByReportYearDescReportMonthDesc(2L)).thenReturn(List.of(validated, rejected));
        PurchaseOrder order = order(1L, LocalDate.of(2026, 10, 1), null, "10", null);
        when(orders.findByProjectIdOrderByIdAsc(2L)).thenReturn(List.of(order));

        PurchaseOrderDtos.Usage usage = service.list(7L, 2L).getFirst().usage();
        assertThat(usage.workedDays()).isEqualByComparingTo("1.00");
        assertThat(usage.amount()).isEqualByComparingTo("500.00");
        assertThat(usage.daysLeft()).isEqualByComparingTo("9.00");
        assertThat(usage.level()).isEqualTo(PurchaseOrderDtos.Level.OK);
    }

    @Test
    void coversCrudExportAmendmentsExpiringAlertsAndForfaitInvoiceEdgeCases() {
        // Empty list returns empty without querying reports
        when(orders.findByProjectIdOrderByIdAsc(2L)).thenReturn(List.of());
        assertThat(service.list(7L, 2L)).isEmpty();

        // Missing or wrong-workspace project throws 404
        when(projects.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.list(7L, 99L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.list(999L, 2L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        // Create order + validation errors (missing start, missing ceilings, end before start)
        assertThatThrownBy(() -> service.create(7L, 2L,
            new PurchaseOrderDtos.Write(null, "BC-1", null, null, new BigDecimal("10"), null, null)))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> service.create(7L, 2L,
            new PurchaseOrderDtos.Write(null, "BC-1", LocalDate.of(2026, 10, 1), null, null, null, null)))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> service.create(7L, 2L,
            new PurchaseOrderDtos.Write(null, "BC-1", LocalDate.of(2026, 10, 10), LocalDate.of(2026, 10, 1),
                new BigDecimal("5"), null, null)))
            .isInstanceOf(FieldRejectedException.class);

        PurchaseOrder savedOrder = order(10L, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 15), "10", null);
        savedOrder.setNotes("Initial");
        when(orders.save(any())).thenAnswer(inv -> {
            PurchaseOrder p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(p.isAmendment() ? 11L : 10L);
            }
            return p;
        });
        when(orders.findByProjectIdOrderByIdAsc(2L)).thenReturn(List.of(savedOrder));
        PurchaseOrderDtos.Order created = service.create(7L, 2L,
            new PurchaseOrderDtos.Write(null, " BC-10 ", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 15),
                new BigDecimal("10"), null, "  Initial  "));
        assertThat(created.id()).isEqualTo(10L);

        // Amendment creation: invalid amendsId (missing, wrong project, amending an amendment), empty amendment rejected, valid amendment succeeds
        when(orders.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(7L, 2L,
            new PurchaseOrderDtos.Write(99L, "AV-1", null, null, new BigDecimal("5"), null, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        PurchaseOrder existingAmend = order(12L, null, LocalDate.of(2026, 12, 1), "5", "2500");
        existingAmend.setAmendsId(10L);
        when(orders.findById(12L)).thenReturn(Optional.of(existingAmend));
        assertThatThrownBy(() -> service.create(7L, 2L,
            new PurchaseOrderDtos.Write(12L, "AV-2", null, null, new BigDecimal("2"), null, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        when(orders.findById(10L)).thenReturn(Optional.of(savedOrder));
        assertThatThrownBy(() -> service.create(7L, 2L,
            new PurchaseOrderDtos.Write(10L, "AV-EMPTY", null, null, null, null, "   ")))
            .isInstanceOf(FieldRejectedException.class);

        when(orders.findByProjectIdOrderByIdAsc(2L)).thenReturn(List.of(savedOrder, existingAmend));
        PurchaseOrderDtos.Order withAmend = service.create(7L, 2L,
            new PurchaseOrderDtos.Write(10L, "AV-1", null, LocalDate.of(2026, 12, 1), new BigDecimal("5"), new BigDecimal("2500"), "  "));
        assertThat(withAmend.amendments()).hasSize(1);
        assertThat(withAmend.usage().dayCeiling()).isEqualByComparingTo("15.00");

        // Update + delete (both order with amendments and amendment alone) + export
        when(orders.findByIdAndProjectFreelanceId(10L, 7L)).thenReturn(Optional.of(savedOrder));
        when(orders.saveAndFlush(any())).thenReturn(savedOrder);
        assertThat(service.update(7L, 10L,
            new PurchaseOrderDtos.Write(null, "BC-10R", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 20),
                new BigDecimal("12"), null, null)).id()).isEqualTo(10L);

        when(orders.findByIdAndProjectFreelanceId(404L, 7L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.delete(7L, 404L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        when(orders.findByAmendsId(10L)).thenReturn(List.of(existingAmend));
        service.delete(7L, 10L);
        when(orders.findByIdAndProjectFreelanceId(12L, 7L)).thenReturn(Optional.of(existingAmend));
        service.delete(7L, 12L);

        when(orders.findByProjectFreelanceIdOrderByIdAsc(7L)).thenReturn(List.of(savedOrder));
        assertThat(service.export(7L)).hasSize(1);
    }

    @Test
    void coversExpiringAlertsAndForfaitInvoiceEdgeCases() {
        // Expiring alert on active WON project (level OK, within 30 days) vs ended/archived project, plus null share (0%)
        project.setStatus(dev.swirlit.indezy.model.enums.ProjectStatus.WON);
        project.setEndedOn(null);
        project.setArchivedAt(null);
        PurchaseOrder expiringSoon = order(20L, LocalDate.of(2026, 10, 1), TODAY.plusDays(10), "50", null);
        PurchaseOrder farEnd = order(21L, LocalDate.of(2026, 10, 1), TODAY.plusDays(60), "50", null);
        when(orders.findByProjectFreelanceIdOrderByIdAsc(7L)).thenReturn(List.of(expiringSoon, farEnd));
        List<DashboardStatsDto.PurchaseOrderAlert> expiringAlerts = service.alerts(7L);
        assertThat(expiringAlerts).extracting(DashboardStatsDto.PurchaseOrderAlert::getOrderId).containsExactly(20L);
        assertThat(expiringAlerts.getFirst().getDaysUntilEnd()).isEqualTo(10L);

        // Zero ceilings and forfait invoice edge cases (empty invoices, DRAFT skipped, periodStart used, out-of-window & null ref skipped, negative clamped to 0)
        project.setDailyRate(null);
        project.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        dev.swirlit.indezy.repository.InvoiceRepository invRepo = mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        service.setInvoices(invRepo);
        PurchaseOrder forfaitPo = order(30L, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), "0", "1000");
        when(orders.findByProjectIdOrderByIdAsc(2L)).thenReturn(List.of(forfaitPo));
        when(invRepo.findByProjectId(2L)).thenReturn(List.of());
        assertThat(service.list(7L, 2L).getFirst().usage().amount()).isEqualByComparingTo("0.00");

        dev.swirlit.indezy.model.Invoice draft = new dev.swirlit.indezy.model.Invoice();
        draft.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.DRAFT);
        dev.swirlit.indezy.model.Invoice noDate = new dev.swirlit.indezy.model.Invoice();
        noDate.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        dev.swirlit.indezy.model.Invoice beforeStart = new dev.swirlit.indezy.model.Invoice();
        beforeStart.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        beforeStart.setPeriodStart(LocalDate.of(2026, 9, 1));
        dev.swirlit.indezy.model.Invoice afterEnd = new dev.swirlit.indezy.model.Invoice();
        afterEnd.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        afterEnd.setPeriodStart(LocalDate.of(2026, 11, 15));
        dev.swirlit.indezy.model.Invoice bigCredit = new dev.swirlit.indezy.model.Invoice();
        bigCredit.setKind(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE);
        bigCredit.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        bigCredit.setPeriodStart(LocalDate.of(2026, 10, 10));
        bigCredit.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Avoir", BigDecimal.ONE, new BigDecimal("500"), BigDecimal.ZERO)));
        when(invRepo.findByProjectId(2L)).thenReturn(List.of(draft, noDate, beforeStart, afterEnd, bigCredit));
        assertThat(service.list(7L, 2L).getFirst().usage().amount()).isEqualByComparingTo("0.00");
    }

    @Test
    void coversRemainingAlertTieBreakersAmendmentPathsZeroCeilingsAndNullFreelance() {
        // activeWon false variants (endedOn != null, archivedAt != null) & null-share expiring alert + daysUntilEnd null tie-breaker
        project.setStatus(dev.swirlit.indezy.model.enums.ProjectStatus.WON);
        project.setEndedOn(LocalDate.of(2026, 10, 20));
        PurchaseOrder expEnded = order(40L, LocalDate.of(2026, 10, 1), TODAY.plusDays(5), "50", null);
        when(orders.findByProjectFreelanceIdOrderByIdAsc(7L)).thenReturn(List.of(expEnded));
        assertThat(service.alerts(7L)).isEmpty();

        project.setEndedOn(null);
        project.setArchivedAt(java.time.LocalDateTime.of(2026, 10, 20, 10, 0));
        assertThat(service.alerts(7L)).isEmpty();

        // Expiring alert with null share (percent = 0) + alert tie-break between null periodEnd and non-null periodEnd
        project.setArchivedAt(null);
        project.setDailyRate(null);
        PurchaseOrder noShareExp = order(41L, LocalDate.of(2026, 10, 1), TODAY.plusDays(5), null, "5000");
        when(orders.findByProjectFreelanceIdOrderByIdAsc(7L)).thenReturn(List.of(noShareExp));
        List<DashboardStatsDto.PurchaseOrderAlert> zeroPct = service.alerts(7L);
        assertThat(zeroPct).singleElement().satisfies(a -> assertThat(a.getPercentUsed()).isZero());

        project.setDailyRate(500);
        PurchaseOrder openFull = order(42L, LocalDate.of(2026, 10, 1), null, "4", null);
        PurchaseOrder timedFull = order(43L, LocalDate.of(2026, 10, 1), TODAY.plusDays(10), "4", null);
        when(orders.findByProjectFreelanceIdOrderByIdAsc(7L)).thenReturn(List.of(openFull, timedFull));
        assertThat(service.alerts(7L)).extracting(DashboardStatsDto.PurchaseOrderAlert::getOrderId).containsExactly(43L, 42L);

        // Amendment with only periodEnd (dayCeiling & amountCeiling null) and missing parent order on update; order with amountCeiling only
        PurchaseOrder amendOnlyEnd = order(44L, null, TODAY.plusDays(30), null, null);
        amendOnlyEnd.setAmendsId(999L);
        when(orders.findByIdAndProjectFreelanceId(44L, 7L)).thenReturn(Optional.of(amendOnlyEnd));
        when(orders.findById(999L)).thenReturn(Optional.empty());
        when(orders.saveAndFlush(any())).thenReturn(amendOnlyEnd);
        when(orders.findByProjectIdOrderByIdAsc(2L)).thenReturn(List.of(order(999L, LocalDate.of(2026, 10, 1), null, "10", null), amendOnlyEnd));
        assertThat(service.update(7L, 44L, new PurchaseOrderDtos.Write(null, "AV-END", null, TODAY.plusDays(30), null, null, null)).id())
            .isEqualTo(999L);

        // view() with activity days outside [start, end], dayCeiling tighter than amountCeiling, zero amountCeiling, forfait without amountCeiling, FX fallback without rate
        ActivityReport rangeReport = new ActivityReport();
        rangeReport.setDays(List.of(
            new ActivityDay(LocalDate.of(2026, 9, 15), ActivityDayType.ONSITE, false),
            new ActivityDay(LocalDate.of(2026, 10, 5), ActivityDayType.ONSITE, false),
            new ActivityDay(LocalDate.of(2026, 11, 20), ActivityDayType.ONSITE, false)));
        when(reports.findByProjectIdOrderByReportYearDescReportMonthDesc(2L)).thenReturn(List.of(rangeReport));
        PurchaseOrder dayTighter = order(45L, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), "2", "10000");
        PurchaseOrder zeroAmt = order(46L, LocalDate.of(2026, 10, 1), null, "5", "0");
        when(orders.findByProjectIdOrderByIdAsc(2L)).thenReturn(List.of(dayTighter, zeroAmt));
        List<PurchaseOrderDtos.Order> views = service.list(7L, 2L);
        assertThat(views.get(0).usage().workedDays()).isEqualByComparingTo("1.00");
        assertThat(views.get(0).usage().daysLeft()).isEqualByComparingTo("1.00");
        assertThat(views.get(1).usage().share()).isEqualByComparingTo("0.4000");

        project.setDailyRate(0);
        project.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        dev.swirlit.indezy.repository.InvoiceRepository invRepo = mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        service.setInvoices(invRepo);
        dev.swirlit.indezy.model.Invoice usdNoRate = new dev.swirlit.indezy.model.Invoice();
        usdNoRate.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        usdNoRate.setIssueDate(LocalDate.of(2026, 10, 10));
        usdNoRate.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        usdNoRate.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Lot", BigDecimal.ONE, new BigDecimal("1000"), BigDecimal.ZERO)));
        when(invRepo.findByProjectId(2L)).thenReturn(List.of(usdNoRate));
        PurchaseOrder forfaitNoAmt = order(47L, LocalDate.of(2026, 10, 1), null, "5", null);
        PurchaseOrder forfaitOpenEnd = order(48L, LocalDate.of(2026, 10, 1), null, null, "5000");
        when(orders.findByProjectIdOrderByIdAsc(2L)).thenReturn(List.of(forfaitNoAmt, forfaitOpenEnd));
        List<PurchaseOrderDtos.Order> forfaitViews = service.list(7L, 2L);
        assertThat(forfaitViews.get(0).usage().amount()).isNull();
        assertThat(forfaitViews.get(1).usage().amount()).isEqualByComparingTo("1000.00");

        project.setFreelance(null);
        assertThatThrownBy(() -> service.list(7L, 2L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
    }

    @Test
    void coversExpiredPoAmountOnlyAmendmentExchangeRateAndNullInvoicesRepo() {
        project.setStatus(dev.swirlit.indezy.model.enums.ProjectStatus.WON);
        project.setEndedOn(null);
        project.setArchivedAt(null);
        PurchaseOrder expiredPo = order(49L, LocalDate.of(2026, 9, 1), TODAY.minusDays(1), "50", null);
        when(orders.findByProjectFreelanceIdOrderByIdAsc(7L)).thenReturn(List.of(expiredPo));
        assertThat(service.alerts(7L)).isEmpty();

        PurchaseOrder basePo = order(50L, LocalDate.of(2026, 10, 1), null, "10", null);
        when(orders.findById(50L)).thenReturn(Optional.of(basePo));
        when(orders.save(any())).thenAnswer(inv -> {
            PurchaseOrder saved = inv.getArgument(0);
            saved.setId(51L);
            return saved;
        });
        when(orders.findByProjectIdOrderByIdAsc(2L)).thenReturn(List.of(basePo));
        assertThat(service.create(7L, 2L,
            new PurchaseOrderDtos.Write(50L, "AV-AMT", null, null, null, new BigDecimal("2000"), null)).id())
            .isEqualTo(50L);

        project.setDailyRate(0);
        project.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        dev.swirlit.indezy.repository.InvoiceRepository invRepo = mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        service.setInvoices(invRepo);
        PurchaseOrder forfaitOpenEnd = order(48L, LocalDate.of(2026, 10, 1), null, null, "5000");
        dev.swirlit.indezy.model.Invoice usdZeroRate = new dev.swirlit.indezy.model.Invoice();
        usdZeroRate.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        usdZeroRate.setIssueDate(LocalDate.of(2026, 10, 10));
        usdZeroRate.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        usdZeroRate.setExchangeRate(BigDecimal.ZERO);
        usdZeroRate.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Lot", BigDecimal.ONE, new BigDecimal("100"), BigDecimal.ZERO)));
        dev.swirlit.indezy.model.Invoice usdPositiveRate = new dev.swirlit.indezy.model.Invoice();
        usdPositiveRate.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        usdPositiveRate.setIssueDate(LocalDate.of(2026, 10, 12));
        usdPositiveRate.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        usdPositiveRate.setExchangeRate(new BigDecimal("0.90"));
        usdPositiveRate.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Lot2", BigDecimal.ONE, new BigDecimal("100"), BigDecimal.ZERO)));
        when(invRepo.findByProjectId(2L)).thenReturn(List.of(usdZeroRate, usdPositiveRate));
        when(orders.findByProjectIdOrderByIdAsc(2L)).thenReturn(List.of(forfaitOpenEnd));
        assertThat(service.list(7L, 2L).getFirst().usage().amount()).isEqualByComparingTo("90.00");

        service.setInvoices(null);
        assertThat(service.list(7L, 2L).getFirst().usage().amount()).isEqualByComparingTo("0.00");
    }

    private PurchaseOrder order(Long id, LocalDate start, LocalDate end, String days, String amount) {
        PurchaseOrder order = new PurchaseOrder();
        order.setId(id);
        order.setProject(project);
        order.setNumber("BC-" + id);
        order.setPeriodStart(start);
        order.setPeriodEnd(end);
        order.setDayCeiling(days == null ? null : new BigDecimal(days));
        order.setAmountCeiling(amount == null ? null : new BigDecimal(amount));
        return order;
    }
}
