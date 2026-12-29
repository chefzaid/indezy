package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CashflowDtos.CashflowForecast;
import dev.swirlit.indezy.dto.CashflowDtos.SimulationRequest;
import dev.swirlit.indezy.dto.CashflowDtos.SimulationResponse;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.PurchaseOrder;
import dev.swirlit.indezy.model.RecurringExpense;
import dev.swirlit.indezy.model.enums.DeclarationFrequency;
import dev.swirlit.indezy.model.enums.ExpenseFrequency;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.LegalForm;
import dev.swirlit.indezy.model.enums.MicroActivity;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.PurchaseOrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CashflowForecastServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-04-10T10:00:00Z"), ZoneId.of("Europe/Paris"));

    @Mock
    private FreelanceRepository freelances;
    @Mock
    private InvoiceRepository invoices;
    @Mock
    private ProjectRepository projects;
    @Mock
    private PurchaseOrderRepository purchaseOrders;
    @Mock
    private ExpenseRepository expenses;
    @Mock
    private InvoicePaymentDelays paymentDelays;
    @Mock
    private TaxCalendarService taxCalendar;
    @Mock
    private ContributionService contributions;
    @Mock
    private RecurringExpenseService recurringExpenseService;

    private CashflowForecastService service;

    @BeforeEach
    void setUp() {
        service = new CashflowForecastService(freelances, invoices, projects, purchaseOrders, expenses,
            paymentDelays, taxCalendar, contributions, FIXED_CLOCK);
        lenient().when(paymentDelays.byClient(1L)).thenReturn(List.of());
        lenient().when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of());
        lenient().when(projects.findByFreelanceId(1L)).thenReturn(List.of());
        lenient().when(purchaseOrders.findByProjectFreelanceIdOrderByIdAsc(1L)).thenReturn(List.of());
        lenient().when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of());
        lenient().when(taxCalendar.upcoming(1L)).thenReturn(List.of());
        lenient().when(contributions.estimate(eq(1L), anyInt())).thenReturn(new ContributionService.Estimate(
            2026, 2026, LegalForm.SASU, MicroActivity.BNC_SSI, false, DeclarationFrequency.QUARTERLY,
            new BigDecimal("25.0"), true, new BigDecimal("100000"), new BigDecimal("20000"),
            List.of(), null, null, List.of(), List.of(), null, null));
    }

    private Freelance freelanceWith(LegalForm form, Boolean vatExempt, Double vatRate, Double ownContribRate) {
        Freelance f = new Freelance();
        f.setId(1L);
        BillingIdentity b = new BillingIdentity();
        b.setLegalForm(form);
        b.setVatExempt(vatExempt);
        b.setVatRate(vatRate);
        b.setOwnContributionRate(ownContribRate);
        f.setBilling(b);
        return f;
    }

    private Invoice invoice(long id, InvoiceStatus status, InvoiceKind kind, Long clientId, Long projectId,
                            BigDecimal qty, BigDecimal price) {
        Invoice inv = new Invoice();
        inv.setId(id);
        inv.setNumber("F2026-" + id);
        inv.setStatus(status);
        inv.setKind(kind);
        inv.setClientId(clientId);
        inv.setProjectId(projectId);
        InvoiceBuyer buyer = new InvoiceBuyer();
        buyer.setName("Client " + clientId);
        inv.setBuyer(buyer);
        InvoiceLine line = new InvoiceLine();
        line.setDescription("Prestation");
        line.setQuantity(qty);
        line.setUnitPrice(price);
        line.setVatRate(new BigDecimal("20"));
        inv.setLines(List.of(line));
        return inv;
    }

    private Project wonMission(long id, long clientId, int rate, LocalDate endedOn) {
        Client c = new Client();
        c.setId(clientId);
        c.setCompanyName("Client " + clientId);
        Project p = new Project();
        p.setId(id);
        p.setClient(c);
        p.setRole("Architecte Java");
        p.setStatus(ProjectStatus.WON);
        p.setPricingKind(OfferPricingKind.REGIE);
        p.setDailyRate(rate);
        p.setEndedOn(endedOn);
        return p;
    }

    @Test
    void forecastCoversInvoicesMissionsPoCeilingsTaxesRecurringExpensesAndReserve() {
        when(freelances.findById(1L)).thenReturn(Optional.of(freelanceWith(LegalForm.SASU, false, 20.0, null)));
        when(paymentDelays.byClient(1L)).thenReturn(List.of(new InvoiceDtos.PaymentDelay(10L, 3, 45L, 5L)));

        // Overdue issued invoice, partially paid FX invoice, credit note, fully paid invoice, draft invoice
        Invoice overdue = invoice(1L, InvoiceStatus.ISSUED, InvoiceKind.INVOICE, 10L, 100L,
            new BigDecimal("10"), new BigDecimal("700"));
        overdue.setIssueDate(LocalDate.of(2026, 2, 1));
        overdue.setDueDate(LocalDate.of(2026, 3, 1));

        Invoice partialFx = invoice(2L, InvoiceStatus.ISSUED, InvoiceKind.INVOICE, 11L, 100L,
            new BigDecimal("5"), new BigDecimal("1000"));
        partialFx.setIssueDate(LocalDate.of(2026, 4, 5));
        partialFx.setDueDate(LocalDate.of(2026, 5, 15));
        partialFx.setPaidAmount(new BigDecimal("1000"));
        partialFx.setExchangeRate(new BigDecimal("0.9"));

        Invoice creditNote = invoice(3L, InvoiceStatus.ISSUED, InvoiceKind.CREDIT_NOTE, 11L, 100L,
            BigDecimal.ONE, new BigDecimal("500"));
        creditNote.setIssueDate(LocalDate.of(2026, 4, 1));

        Invoice fullyPaid = invoice(4L, InvoiceStatus.ISSUED, InvoiceKind.INVOICE, 11L, null,
            BigDecimal.ONE, new BigDecimal("100"));
        fullyPaid.getLines().getFirst().setVatRate(BigDecimal.ZERO);
        fullyPaid.setPaidAmount(new BigDecimal("100"));

        Invoice draft = invoice(5L, InvoiceStatus.DRAFT, InvoiceKind.INVOICE, 11L, 100L,
            BigDecimal.ONE, new BigDecimal("999"));
        draft.getLines().getFirst().setVatRate(BigDecimal.ZERO);
        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L))
            .thenReturn(List.of(overdue, partialFx, creditNote, fullyPaid, draft));

        Project active = wonMission(100L, 10L, 700, LocalDate.of(2026, 6, 15));
        Project forfait = wonMission(101L, 10L, 700, null);
        forfait.setPricingKind(OfferPricingKind.FORFAIT);
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(active, forfait));

        // Purchase order using dayCeiling * dailyRate
        PurchaseOrder po = new PurchaseOrder();
        po.setProject(active);
        po.setDayCeiling(new BigDecimal("35"));
        when(purchaseOrders.findByProjectFreelanceIdOrderByIdAsc(1L)).thenReturn(List.of(po));

        // Tax calendar: past (ignored), VAT within 90d, CFE with null amount (fallback 600), zero amount (ignored)
        when(taxCalendar.upcoming(1L)).thenReturn(List.of(
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.VAT_RETURN, LocalDate.of(2026, 3, 15), false,
                new BigDecimal("1000"), YearMonth.of(2026, 2), null),
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.VAT_PERIOD_RETURN, LocalDate.of(2026, 5, 20), false,
                new BigDecimal("1800"), YearMonth.of(2026, 4), null),
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.CFE, LocalDate.of(2026, 12, 15), false,
                null, null, null),
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.INCOME_TAX_INSTALMENT, LocalDate.of(2026, 6, 15), false,
                BigDecimal.ZERO, null, null)
        ));

        // Recent expenses (for VAT deductible) + recurring expenses (MONTHLY, QUARTERLY, ANNUAL)
        Expense exp = new Expense();
        exp.setSpentOn(LocalDate.of(2026, 3, 20));
        exp.setAmount(new BigDecimal("300"));
        exp.setVat(new BigDecimal("50"));
        when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of(exp));

        service.setRecurringExpenseService(recurringExpenseService);
        RecurringExpense rMon = new RecurringExpense();
        rMon.setLabel("Comptable");
        rMon.setFrequency(ExpenseFrequency.MONTHLY);
        rMon.setAmountTtc(new BigDecimal("180"));
        rMon.setDayOfMonth(31);
        RecurringExpense rQtr = new RecurringExpense();
        rQtr.setLabel("Assurance");
        rQtr.setFrequency(ExpenseFrequency.QUARTERLY);
        rQtr.setAmountTtc(new BigDecimal("240"));
        rQtr.setDayOfMonth(5);
        RecurringExpense rAnn = new RecurringExpense();
        rAnn.setLabel("Domaine");
        rAnn.setFrequency(ExpenseFrequency.ANNUAL);
        rAnn.setAmountTtc(new BigDecimal("60"));
        rAnn.setDayOfMonth(15);
        when(recurringExpenseService.activeForCashflow(1L)).thenReturn(List.of(rMon, rQtr, rAnn));

        // ContributionService with PAST + CURRENT periods
        when(contributions.estimate(eq(1L), anyInt())).thenReturn(new ContributionService.Estimate(
            2026, 2026, LegalForm.SASU, MicroActivity.BNC_SSI, false, DeclarationFrequency.QUARTERLY,
            new BigDecimal("28.0"), true, new BigDecimal("80000"), new BigDecimal("22400"),
            List.of(
                new ContributionService.Period(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 3, 31),
                    new BigDecimal("20000"), new BigDecimal("5000"), LocalDate.of(2026, 4, 30), ContributionService.PeriodState.PAST),
                new ContributionService.Period(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 6, 30),
                    new BigDecimal("20000"), new BigDecimal("5600"), LocalDate.of(2026, 7, 31), ContributionService.PeriodState.RUNNING)),
            null, null, List.of(), List.of(), null, null));

        CashflowForecast forecast = service.forecast(1L, 12, new BigDecimal("15000"));

        assertThat(forecast.months()).isEqualTo(12);
        assertThat(forecast.legalForm()).isEqualTo("SASU");
        assertThat(forecast.vatExempt()).isFalse();
        assertThat(forecast.timeline()).hasSize(12);
        assertThat(forecast.taxReserve().vatCollectedPending()).isPositive();
        assertThat(forecast.taxReserve().vatDeductiblePending()).isEqualByComparingTo("50.00");
        assertThat(forecast.taxReserve().accruedContributions()).isEqualByComparingTo("5600.00");
        assertThat(forecast.taxReserve().upcomingTaxes90d()).isEqualByComparingTo("1800.00");
        assertThat(forecast.timeline().getFirst().invoicesIn()).isPositive();
    }

    @Test
    void simulateCoversBenchVacationRateOverrideDrawsPlannedExpenseRunwayDepletionAndLegalForms() {
        when(freelances.findById(1L)).thenReturn(Optional.of(freelanceWith(LegalForm.MICRO_ENTREPRISE, true, null, null)));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(wonMission(100L, 10L, 600, null)));
        Expense recent = new Expense();
        recent.setSpentOn(LocalDate.of(2026, 3, 15));
        recent.setAmount(new BigDecimal("600"));
        when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of(recent));

        // VAT deadline ignored when vatExempt == true
        when(taxCalendar.upcoming(1L)).thenReturn(List.of(
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.VAT_INSTALMENT, LocalDate.of(2026, 5, 15), false,
                new BigDecimal("500"), YearMonth.of(2026, 5), null)));

        SimulationRequest req = new SimulationRequest(
            new BigDecimal("2000"), 6, new BigDecimal("750"), 2, 4, 2,
            new BigDecimal("8000"), "2026-05", new BigDecimal("4000"));
        SimulationResponse sim = service.simulate(1L, req);

        assertThat(sim.baseline().months()).isEqualTo(6);
        assertThat(sim.simulated().minProjectedBalance()).isNegative();
        assertThat(sim.simulated().runwayMonths()).isLessThan(6);

        // Null request + PORTAGE + EURL + ownContributionRate + unknown legalForm fallback
        SimulationResponse defSim = service.simulate(1L, null);
        assertThat(defSim.baseline().months()).isEqualTo(12);

        when(freelances.findById(1L)).thenReturn(Optional.of(freelanceWith(LegalForm.PORTAGE, false, 20.0, null)));
        CashflowForecast portage = service.forecast(1L, 2, null);
        assertThat(portage.months()).isEqualTo(3);
        assertThat(portage.vatExempt()).isTrue();
        assertThat(portage.taxReserve().accruedContributions()).isEqualByComparingTo("0.00");

        when(freelances.findById(1L)).thenReturn(Optional.of(freelanceWith(LegalForm.EURL, false, 20.0, 35.0)));
        CashflowForecast eurlOwn = service.forecast(1L, 30, new BigDecimal("-100"));
        assertThat(eurlOwn.months()).isEqualTo(24);
        assertThat(eurlOwn.startingBalance()).isEqualByComparingTo("0.00");

        when(freelances.findById(1L)).thenReturn(Optional.of(freelanceWith(LegalForm.EI, true, null, null)));
        assertThat(service.forecast(1L, 4, BigDecimal.TEN).legalForm()).isEqualTo("EI");

        when(freelances.findById(1L)).thenReturn(Optional.empty());
        assertThat(service.forecast(1L, 4, BigDecimal.TEN).legalForm()).isNull();
    }

    @Test
    void poRemainingBudgetDoesNotDoubleSubtractCreditedInvoiceAndCreditNote() {
        when(freelances.findById(1L)).thenReturn(Optional.of(freelanceWith(LegalForm.SASU, true, 0.0, null)));
        Project active = wonMission(100L, 10L, 1000, LocalDate.of(2026, 5, 31));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(active));

        // PO ceiling 15,000 EUR; 1 paid invoice (10,000) + 1 credited invoice (10,000) + 1 credit note (-10,000) => 5,000 remaining!
        PurchaseOrder po = new PurchaseOrder();
        po.setProject(active);
        po.setAmountCeiling(new BigDecimal("15000"));
        when(purchaseOrders.findByProjectFreelanceIdOrderByIdAsc(1L)).thenReturn(List.of(po));

        Invoice paid = invoice(1L, InvoiceStatus.PAID, InvoiceKind.INVOICE, 10L, 100L, BigDecimal.ONE, new BigDecimal("10000"));
        paid.getLines().getFirst().setVatRate(BigDecimal.ZERO);
        Invoice credited = invoice(2L, InvoiceStatus.CREDITED, InvoiceKind.INVOICE, 10L, 100L, BigDecimal.ONE, new BigDecimal("10000"));
        credited.getLines().getFirst().setVatRate(BigDecimal.ZERO);
        Invoice note = invoice(3L, InvoiceStatus.ISSUED, InvoiceKind.CREDIT_NOTE, 10L, 100L, BigDecimal.ONE, new BigDecimal("10000"));
        note.getLines().getFirst().setVatRate(BigDecimal.ZERO);
        note.setIssueDate(LocalDate.of(2026, 4, 1));
        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(paid, credited, note));

        CashflowForecast forecast = service.forecast(1L, 4, BigDecimal.ZERO);
        BigDecimal totalMissionBilling = forecast.timeline().stream()
            .map(m -> m.projectedBillingIn())
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        // Remaining PO ceiling is strictly 5,000 EUR (not 15,000 EUR from double-subtracting the credit note).
        assertThat(totalMissionBilling).isEqualByComparingTo("5000.00");
    }

    @Test
    void skipsSettledCreditNotesNetsPartialCreditNotesRespectsFutureStartDateMiddlemanDelayAndAnnualRecurrence() {
        when(freelances.findById(1L)).thenReturn(Optional.of(freelanceWith(LegalForm.SASU, false, 20.0, null)));

        // 1. Historical CREDITED invoice + its ISSUED credit note: neither should create negative cashflow!
        Invoice cancelled = invoice(10L, InvoiceStatus.CREDITED, InvoiceKind.INVOICE, 10L, null, BigDecimal.ONE, new BigDecimal("5000"));
        cancelled.setIssueDate(LocalDate.of(2025, 11, 1));
        Invoice cancellingNote = invoice(11L, InvoiceStatus.ISSUED, InvoiceKind.CREDIT_NOTE, 10L, null, BigDecimal.ONE, new BigDecimal("5000"));
        cancellingNote.setCreditedInvoiceId(10L);
        cancellingNote.setIssueDate(LocalDate.of(2025, 11, 15));

        // 2. ISSUED invoice (1000 HT + 200 VAT = 1200 TTC) with partial credit note (400 HT + 80 VAT = 480 TTC):
        //    net expected cashflow = 720 TTC, net pending VAT = 120 EUR (no separate negative line!).
        Invoice open = invoice(12L, InvoiceStatus.ISSUED, InvoiceKind.INVOICE, 10L, null, BigDecimal.ONE, new BigDecimal("1000"));
        open.setIssueDate(LocalDate.of(2026, 4, 1));
        open.setDueDate(LocalDate.of(2026, 4, 25));
        Invoice partialNote = invoice(13L, InvoiceStatus.ISSUED, InvoiceKind.CREDIT_NOTE, 10L, null, BigDecimal.ONE, new BigDecimal("400"));
        partialNote.setCreditedInvoiceId(12L);
        partialNote.setIssueDate(LocalDate.of(2026, 4, 5));

        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(cancelled, cancellingNote, open, partialNote));

        // 3. Future WON mission starting July 2026 with ESN middleman (60-day payment delay -> July billing arrives in Sept):
        Project future = wonMission(200L, 10L, 500, LocalDate.of(2026, 7, 31));
        future.setStartDate(LocalDate.of(2026, 7, 1));
        Client esn = new Client();
        esn.setId(99L);
        esn.setCompanyName("ESN Partner");
        future.setMiddleman(esn);
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(future));
        when(paymentDelays.byClient(1L)).thenReturn(List.of(new InvoiceDtos.PaymentDelay(99L, 4, 60L, 0L)));

        // 4. Annual recurring expense in a 24-month forecast must fire in month 0 (2026-04) AND month 12 (2027-04).
        service.setRecurringExpenseService(recurringExpenseService);
        RecurringExpense annual = new RecurringExpense();
        annual.setLabel("Assurance RC Pro");
        annual.setFrequency(ExpenseFrequency.ANNUAL);
        annual.setAmountTtc(new BigDecimal("300.00"));
        annual.setDayOfMonth(15);
        when(recurringExpenseService.activeForCashflow(1L)).thenReturn(List.of(annual));

        CashflowForecast forecast = service.forecast(1L, 24, new BigDecimal("10000"));

        // Month 0 (2026-04): strictly +720.00 from open invoice netted by partialNote (historical -6000 credit note ignored!)
        assertThat(forecast.timeline().get(0).invoicesIn()).isEqualByComparingTo("720.00");
        assertThat(forecast.taxReserve().vatCollectedPending()).isEqualByComparingTo("120.00");

        // Future mission: zero projected billing in Apr–Aug 2026; July work + 60d ESN delay = Sept 2026 (index 5)!
        for (int i = 0; i < 5; i++) {
            assertThat(forecast.timeline().get(i).projectedBillingIn()).isEqualByComparingTo("0.00");
        }
        assertThat(forecast.timeline().get(5).month()).isEqualTo("2026-09");
        assertThat(forecast.timeline().get(5).projectedBillingIn()).isPositive();

        // Annual recurring expense fires in month 0 and month 12
        assertThat(forecast.timeline().get(0).expensesOut()).isEqualByComparingTo("300.00");
        assertThat(forecast.timeline().get(12).expensesOut()).isEqualByComparingTo("300.00");
        assertThat(forecast.timeline().get(6).expensesOut()).isEqualByComparingTo("0.00");
    }

    @Test
    void deductsOneWeekOfVacationAcrossTwelveMonthsAndHandlesEdgeBranches() {
        when(freelances.findById(1L)).thenReturn(Optional.of(freelanceWith(LegalForm.SARL, false, 0.0, null)));
        Project mission = wonMission(300L, 10L, 1000, null);
        Project archived = wonMission(301L, 10L, 1000, null);
        archived.setArchivedAt(java.time.LocalDateTime.of(2026, 1, 1, 0, 0));
        Project endedBefore = wonMission(302L, 10L, 1000, LocalDate.of(2026, 2, 1));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(mission, archived, endedBefore));

        // 1 week of vacation (5 days) over 12 months must deduct 5 billable days total (5 * 1000 * 1.2 = 6000 TTC,
        // or 5 days across months whose receipts fall inside the 12-month window).
        SimulationRequest oneWeekVac = new SimulationRequest(
            new BigDecimal("10000"), 12, null, 0, 0, 1,
            new BigDecimal("500"), "invalid-ym", new BigDecimal("2000"));
        SimulationResponse sim = service.simulate(1L, oneWeekVac);
        BigDecimal baseBilling = sim.baseline().timeline().stream()
            .map(m -> m.projectedBillingIn()).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal simBilling = sim.simulated().timeline().stream()
            .map(m -> m.projectedBillingIn()).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(simBilling).isLessThan(baseBilling);

        // Standalone unlinked credit note + invoice with null number, null dueDate, null issueDate, null buyer
        Invoice noDates = invoice(40L, InvoiceStatus.ISSUED, InvoiceKind.INVOICE, 10L, null, null, null);
        noDates.setNumber(null);
        noDates.setBuyer(null);
        noDates.getLines().getFirst().setQuantity(null);
        noDates.getLines().getFirst().setUnitPrice(new BigDecimal("200"));
        noDates.getLines().getFirst().setVatRate(null);

        Invoice issueDateOnly = invoice(41L, InvoiceStatus.ISSUED, InvoiceKind.INVOICE, 99L, null, BigDecimal.ONE, new BigDecimal("300"));
        issueDateOnly.setIssueDate(LocalDate.of(2026, 4, 2));
        issueDateOnly.setDueDate(null);

        Invoice orphanCredit = invoice(42L, InvoiceStatus.ISSUED, InvoiceKind.CREDIT_NOTE, 99L, null, BigDecimal.ONE, new BigDecimal("100"));
        orphanCredit.setCreditedInvoiceId(999L);
        orphanCredit.setIssueDate(LocalDate.of(2026, 4, 15));

        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(noDates, issueDateOnly, orphanCredit));

        // PO with null project + PO exhausted (zero remaining)
        PurchaseOrder nullProjectPo = new PurchaseOrder();
        PurchaseOrder tinyPo = new PurchaseOrder();
        tinyPo.setProject(mission);
        tinyPo.setAmountCeiling(new BigDecimal("1000"));
        when(purchaseOrders.findByProjectFreelanceIdOrderByIdAsc(1L)).thenReturn(List.of(nullProjectPo, tinyPo));

        // ContributionService with empty periods and non-null contributions (fallback / 4)
        when(contributions.estimate(eq(1L), anyInt())).thenReturn(new ContributionService.Estimate(
            2026, 2026, LegalForm.SAS, MicroActivity.BNC_SSI, false, DeclarationFrequency.QUARTERLY,
            null, true, new BigDecimal("40000"), new BigDecimal("8000"),
            List.of(), null, null, List.of(), List.of(), null, null));

        CashflowForecast forecast = service.forecast(1L, 12, new BigDecimal("5000"));
        assertThat(forecast.taxReserve().accruedContributions()).isEqualByComparingTo("2000.00");
        assertThat(forecast.timeline().stream().flatMap(m -> m.items().stream())
            .anyMatch(item -> "#40".equals(item.label()))).isTrue();
        assertThat(forecast.timeline().stream().flatMap(m -> m.items().stream())
            .anyMatch(item -> "F2026-42".equals(item.label()) && !item.inflow())).isTrue();
    }

    @Test
    void clampsZeroRecurringDayOfMonthAndCoversNullableSimulationAndMissionBranches() {
        // LegalForm null falls back to ContributionService.rate(); null-field SimulationRequest uses safe defaults
        when(freelances.findById(1L)).thenReturn(Optional.of(freelanceWith(null, false, 20.0, null)));
        when(contributions.estimate(eq(1L), anyInt())).thenReturn(new ContributionService.Estimate(
            2026, 2026, null, MicroActivity.BNC_SSI, false, DeclarationFrequency.QUARTERLY,
            new BigDecimal("22.0"), true, new BigDecimal("50000"), null,
            List.of(), null, null, List.of(), List.of(), null, null));

        // Active mission with null client/middleman, mid-month start date, and zero-rate/non-WON ignored missions
        Project midMonthNoClient = wonMission(400L, 10L, 500, null);
        midMonthNoClient.setClient(null);
        midMonthNoClient.setStartDate(LocalDate.of(2026, 4, 20));
        Project farFuture = wonMission(401L, 10L, 500, null);
        farFuture.setStartDate(LocalDate.of(2029, 1, 1));
        Project zeroRate = wonMission(402L, 10L, 0, null);
        Project notWon = wonMission(403L, 10L, 600, null);
        notWon.setStatus(ProjectStatus.INTERVIEW);
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(midMonthNoClient, farFuture, zeroRate, notWon));

        // PO with dayCeiling & null dailyRate (ignored), plus PO with zero amountCeiling (ignored)
        PurchaseOrder zeroCeil = new PurchaseOrder();
        zeroCeil.setProject(midMonthNoClient);
        zeroCeil.setAmountCeiling(BigDecimal.ZERO);
        when(purchaseOrders.findByProjectFreelanceIdOrderByIdAsc(1L)).thenReturn(List.of(zeroCeil));

        // Recurring expense with dayOfMonth = 0 must clamp to 1 (no DateTimeException!) and null/zero amount skipped
        service.setRecurringExpenseService(recurringExpenseService);
        RecurringExpense dayZero = new RecurringExpense();
        dayZero.setLabel("Cloud");
        dayZero.setFrequency(ExpenseFrequency.MONTHLY);
        dayZero.setAmountTtc(new BigDecimal("50.00"));
        dayZero.setDayOfMonth(0);
        RecurringExpense zeroAmt = new RecurringExpense();
        zeroAmt.setLabel("Free");
        zeroAmt.setFrequency(ExpenseFrequency.MONTHLY);
        zeroAmt.setAmountTtc(BigDecimal.ZERO);
        zeroAmt.setDayOfMonth(10);
        when(recurringExpenseService.activeForCashflow(1L)).thenReturn(List.of(dayZero, zeroAmt));

        // Old expense & null-spentOn expense filtered out; VAT_RETURN deadline with null amount skipped
        Expense oldExp = new Expense();
        oldExp.setSpentOn(LocalDate.of(2025, 1, 1));
        oldExp.setAmount(new BigDecimal("999"));
        Expense nullDateExp = new Expense();
        nullDateExp.setAmount(new BigDecimal("999"));
        when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of(oldExp, nullDateExp));
        when(taxCalendar.upcoming(1L)).thenReturn(List.of(
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.VAT_RETURN, null, false, BigDecimal.TEN, null, null),
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.INCOME_TAX_INSTALMENT, LocalDate.of(2026, 6, 1), false, null, null, null)));

        // Invoice with non-positive exchangeRate falls back to fx = 1
        Invoice badFx = invoice(50L, InvoiceStatus.ISSUED, InvoiceKind.INVOICE, 10L, null, BigDecimal.ONE, new BigDecimal("100"));
        badFx.setExchangeRate(BigDecimal.ZERO);
        badFx.setDueDate(LocalDate.of(2026, 4, 25));
        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(badFx));

        SimulationRequest allNulls = new SimulationRequest(null, null, null, null, null, null, null, "  ", null);
        SimulationResponse res = service.simulate(1L, allNulls);
        assertThat(res.baseline().months()).isEqualTo(12);
        assertThat(res.baseline().timeline().getFirst().expensesOut()).isEqualByComparingTo("50.00");
        assertThat(res.baseline().timeline().getFirst().items())
            .anyMatch(i -> "Cloud".equals(i.label()) && LocalDate.of(2026, 4, 1).equals(i.expectedOn()));

        // Regression: Micro-entreprise forecast in 2025 (where FrenchFigures.rate() is null) must not throw NPE
        CashflowForecastService service2025 = new CashflowForecastService(freelances, invoices, projects, purchaseOrders, expenses,
            paymentDelays, taxCalendar, contributions, Clock.fixed(Instant.parse("2025-04-10T10:00:00Z"), ZoneId.of("Europe/Paris")));
        when(freelances.findById(1L)).thenReturn(Optional.of(freelanceWith(LegalForm.MICRO_ENTREPRISE, true, null, null)));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(wonMission(410L, 10L, 500, null)));
        assertThat(service2025.forecast(1L, 6, BigDecimal.ZERO).timeline()).hasSize(6);

        // Null recurring frequency defaults safely to monthly; QUARTERLY fires every 3 months; CFE with null amount uses fallback
        RecurringExpense nullFreqRec = new RecurringExpense();
        nullFreqRec.setLabel("NoFreq");
        nullFreqRec.setFrequency(null);
        nullFreqRec.setAmountTtc(new BigDecimal("20.00"));
        nullFreqRec.setDayOfMonth(5);
        RecurringExpense quarterlyRec = new RecurringExpense();
        quarterlyRec.setLabel("QuarterTool");
        quarterlyRec.setFrequency(ExpenseFrequency.QUARTERLY);
        quarterlyRec.setAmountTtc(new BigDecimal("90.00"));
        quarterlyRec.setDayOfMonth(10);
        when(recurringExpenseService.activeForCashflow(1L)).thenReturn(List.of(nullFreqRec, quarterlyRec));
        when(taxCalendar.upcoming(1L)).thenReturn(List.of(
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.CFE, LocalDate.of(2026, 6, 15), false, null, null, null),
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.VAT_PERIOD_RETURN, LocalDate.of(2026, 5, 15), false,
                new BigDecimal("300"), null, null)));
        CashflowForecast recForecast = service.forecast(1L, 6, new BigDecimal("5000"));
        assertThat(recForecast.timeline().get(0).expensesOut()).isEqualByComparingTo("110.00");
        assertThat(recForecast.timeline().get(1).expensesOut()).isEqualByComparingTo("20.00");
        assertThat(recForecast.timeline().get(3).expensesOut()).isEqualByComparingTo("110.00");
        assertThat(recForecast.timeline().get(2).taxOut()).isEqualByComparingTo("600.00");
    }

    @Test
    void coversFirstOfMonthFullBenchNullBillingYearBoundaryAndRemainingLegalForms() {
        // 1. Clock on 1st of month + null billing on Freelance + 100% bench month + null receipt/contrib buckets
        CashflowForecastService firstDaySvc = new CashflowForecastService(freelances, invoices, projects, purchaseOrders,
            expenses, paymentDelays, taxCalendar, contributions,
            Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneId.of("Europe/Paris")));
        Freelance noBilling = new Freelance();
        noBilling.setId(1L);
        noBilling.setBilling(null);
        when(freelances.findById(1L)).thenReturn(Optional.of(noBilling));
        when(contributions.estimate(eq(1L), anyInt())).thenReturn(new ContributionService.Estimate(
            2026, 2026, null, MicroActivity.BNC_SSI, false, DeclarationFrequency.QUARTERLY,
            null, true, BigDecimal.ZERO, null,
            List.of(), null, null, List.of(), List.of(), null, null));

        Project active = wonMission(500L, 10L, 600, null);
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(active));

        // 5 weeks bench wipes out month 0 completely (billableDays == 0)
        SimulationResponse benched = firstDaySvc.simulate(1L, new SimulationRequest(
            new BigDecimal("1000"), 3, null, 0, 5, 0, BigDecimal.ZERO, null, BigDecimal.ZERO));
        assertThat(benched.simulated().timeline()).hasSize(3);

        // 2. Invoice due beyond horizon (acc == null), PAID original + linked credit note skipped, null id & null clientId
        Invoice farDue = invoice(60L, InvoiceStatus.ISSUED, InvoiceKind.INVOICE, null, null, BigDecimal.ONE, new BigDecimal("500"));
        farDue.setDueDate(LocalDate.of(2028, 1, 1));
        Invoice paidOrig = invoice(61L, InvoiceStatus.PAID, InvoiceKind.INVOICE, 10L, null, BigDecimal.ONE, new BigDecimal("500"));
        Invoice paidCn = invoice(62L, InvoiceStatus.ISSUED, InvoiceKind.CREDIT_NOTE, 10L, null, BigDecimal.ONE, new BigDecimal("500"));
        paidCn.setCreditedInvoiceId(61L);
        Invoice nullIdInv = invoice(63L, InvoiceStatus.DRAFT, InvoiceKind.INVOICE, 10L, null, BigDecimal.ONE, new BigDecimal("100"));
        nullIdInv.setId(null);
        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(farDue, paidOrig, paidCn, nullIdInv));

        // Tax deadline beyond horizon + VAT_RETURN/VAT_PERIOD_RETURN skipped when vatExempt=true
        when(taxCalendar.upcoming(1L)).thenReturn(List.of(
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.VAT_RETURN, LocalDate.of(2026, 12, 20), false,
                new BigDecimal("500"), null, null),
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.VAT_PERIOD_RETURN, LocalDate.of(2026, 12, 22), false,
                new BigDecimal("500"), null, null),
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.CFE, LocalDate.of(2028, 12, 15), false,
                new BigDecimal("600"), null, null)));

        // PO with null amountCeiling & null dayCeiling (empty ceilingByProject) + recurring with null amountTtc
        PurchaseOrder emptyPo = new PurchaseOrder();
        emptyPo.setProject(active);
        when(purchaseOrders.findByProjectFreelanceIdOrderByIdAsc(1L)).thenReturn(List.of(emptyPo));
        firstDaySvc.setRecurringExpenseService(recurringExpenseService);
        RecurringExpense nullAmt = new RecurringExpense();
        nullAmt.setLabel("NullAmt");
        nullAmt.setFrequency(ExpenseFrequency.MONTHLY);
        nullAmt.setAmountTtc(null);
        when(recurringExpenseService.activeForCashflow(1L)).thenReturn(List.of(nullAmt));

        // Cover SAS, EURL (without ownContributionRate), ownContributionRate <= 0
        for (LegalForm form : List.of(LegalForm.SAS, LegalForm.EURL)) {
            when(freelances.findById(1L)).thenReturn(Optional.of(freelanceWith(form, true, null, 0.0)));
            assertThat(firstDaySvc.forecast(1L, 3, new BigDecimal("500")).legalForm()).isEqualTo(form.name());
        }

        // Mission ending on Saturday before segStart -> projectDays == 0
        Project weekendEnded = wonMission(501L, 10L, 600, LocalDate.of(2026, 4, 11));
        weekendEnded.setStartDate(LocalDate.of(2026, 4, 11));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(weekendEnded));
        assertThat(service.forecast(1L, 3, BigDecimal.ZERO).timeline().getFirst().projectedBillingIn())
            .isEqualByComparingTo("0.00");
    }

    @Test
    void coversNullVatRateDraftCreditNoteNullRateMissionZeroRateOverrideExplicitMicroActivityAndNullLineUnitPrice() {
        // Non-exempt with null vatRate (falls back to DEFAULT_VAT_RATE)
        when(freelances.findById(1L)).thenReturn(Optional.of(freelanceWith(LegalForm.SASU, false, null, null)));

        // Draft credit note + ISSUED invoice with null unitPrice & null clientId (non-null issueDate)
        Invoice draftCredit = invoice(70L, InvoiceStatus.DRAFT, InvoiceKind.CREDIT_NOTE, 10L, null, BigDecimal.ONE, new BigDecimal("100"));
        draftCredit.setCreditedInvoiceId(1L);
        Invoice nullPriceNoClient = invoice(71L, InvoiceStatus.ISSUED, InvoiceKind.INVOICE, null, null, BigDecimal.ONE, null);
        nullPriceNoClient.setIssueDate(LocalDate.of(2026, 4, 1));
        nullPriceNoClient.setDueDate(LocalDate.of(2026, 4, 20));
        Invoice normalInv = invoice(72L, InvoiceStatus.ISSUED, InvoiceKind.INVOICE, 10L, null, BigDecimal.ONE, new BigDecimal("500"));
        normalInv.setIssueDate(LocalDate.of(2026, 4, 1));
        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(draftCredit, nullPriceNoClient, normalInv));

        // Active mission with startDate > endedOn (workableDaysBetween from.isAfter(to)), plus WON mission with null dailyRate
        Project invertedDates = wonMission(600L, 10L, 700, LocalDate.of(2026, 4, 15));
        invertedDates.setStartDate(LocalDate.of(2026, 4, 20));
        Project nullDailyRate = wonMission(601L, 10L, 700, null);
        nullDailyRate.setDailyRate(null);
        Project regular = wonMission(602L, 10L, 600, null);
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(invertedDates, nullDailyRate, regular));

        // PO with dayCeiling != null on project whose dailyRate == null
        PurchaseOrder nullRatePo = new PurchaseOrder();
        nullRatePo.setProject(nullDailyRate);
        nullRatePo.setDayCeiling(new BigDecimal("10"));
        when(purchaseOrders.findByProjectFreelanceIdOrderByIdAsc(1L)).thenReturn(List.of(nullRatePo));

        // dailyRateOverride = 0 (non-null, non-positive) falls back to project.dailyRate
        SimulationResponse sim = service.simulate(1L, new SimulationRequest(
            new BigDecimal("2000"), 4, BigDecimal.ZERO, 0, 0, 0, BigDecimal.ZERO, null, BigDecimal.ZERO));
        assertThat(sim.simulated().timeline()).hasSize(4);

        // Micro-entreprise with explicit non-null microActivity (BNC_CIPAV)
        Freelance micro = freelanceWith(LegalForm.MICRO_ENTREPRISE, true, null, null);
        micro.getBilling().setMicroActivity(MicroActivity.BNC_CIPAV);
        when(freelances.findById(1L)).thenReturn(Optional.of(micro));
        assertThat(service.forecast(1L, 4, BigDecimal.ZERO).legalForm()).isEqualTo("MICRO_ENTREPRISE");
    }

    @Test
    void skipsDesFromTaxOutflowsSchedulesProjectedVatProratesPartialVatSkipsInvoicedPeriodsAndCombinesRecurringWithVariableExpenses() {
        when(freelances.findById(1L)).thenReturn(Optional.of(freelanceWith(LegalForm.SASU, false, 20.0, null)));

        // 1. DES deadline must NOT be counted as a cash tax outflow or upcomingTaxes90d
        when(taxCalendar.upcoming(1L)).thenReturn(List.of(
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.DES, LocalDate.of(2026, 5, 14), false,
                new BigDecimal("18000"), YearMonth.of(2026, 4), 1),
            new TaxCalendarService.Deadline(TaxCalendarService.Kind.VAT_PERIOD_RETURN, LocalDate.of(2026, 5, 20), false,
                new BigDecimal("1000"), YearMonth.of(2026, 4), 1)
        ));

        // 2. Partially paid invoice (1000 HT + 200 VAT = 1200 TTC, 600 paid -> 50% remaining -> 100 EUR pending VAT)
        //    covering April 2026 via periodStart/periodEnd so April is NOT double-projected by applyMissions()
        Invoice halfPaid = invoice(80L, InvoiceStatus.ISSUED, InvoiceKind.INVOICE, 10L, 100L, BigDecimal.ONE, new BigDecimal("1000"));
        halfPaid.setIssueDate(LocalDate.of(2026, 4, 28));
        halfPaid.setDueDate(LocalDate.of(2026, 5, 15));
        halfPaid.setPeriodStart(LocalDate.of(2026, 4, 1));
        halfPaid.setPeriodEnd(LocalDate.of(2026, 4, 30));
        halfPaid.setPaidAmount(new BigDecimal("600"));
        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(halfPaid));

        Project mission = wonMission(100L, 10L, 500, LocalDate.of(2026, 6, 30));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(mission));

        // 3. Trailing 3m expenses = 1500 EUR (500/mo avg) + 1 monthly recurring of 100 EUR => 100 recurring + 400 variable
        //    plus a quarterly recurring last generated in 2026-03 => next hit in 2026-06 (not 2026-04)
        Expense recentExp = new Expense();
        recentExp.setSpentOn(LocalDate.of(2026, 3, 15));
        recentExp.setAmount(new BigDecimal("1500"));
        when(expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(1L)).thenReturn(List.of(recentExp));
        service.setRecurringExpenseService(recurringExpenseService);
        RecurringExpense monthly = new RecurringExpense();
        monthly.setLabel("Cloud");
        monthly.setFrequency(ExpenseFrequency.MONTHLY);
        monthly.setAmountTtc(new BigDecimal("100"));
        monthly.setDayOfMonth(5);
        RecurringExpense quarterly = new RecurringExpense();
        quarterly.setLabel("Assurance");
        quarterly.setFrequency(ExpenseFrequency.QUARTERLY);
        quarterly.setAmountTtc(new BigDecimal("300"));
        quarterly.setDayOfMonth(10);
        quarterly.setLastGeneratedMonth("2026-03");
        when(recurringExpenseService.activeForCashflow(1L)).thenReturn(List.of(monthly, quarterly));

        CashflowForecast forecast = service.forecast(1L, 6, new BigDecimal("10000"));

        // DES (18,000) excluded: upcomingTaxes90d == 1,000 (not 19,000)
        assertThat(forecast.taxReserve().upcomingTaxes90d()).isEqualByComparingTo("1000.00");
        assertThat(forecast.timeline()).flatExtracting(m -> m.items())
            .extracting(item -> item.kind())
            .doesNotContain("TAX_DES")
            .contains("TAX_VAT_PROJECTED", "RECURRING_EXPENSE", "EXPENSE_BASELINE");
        // Partial payment pro-rated pending VAT: 100.00 instead of 200.00
        assertThat(forecast.taxReserve().vatCollectedPending()).isEqualByComparingTo("100.00");
        // April was already invoiced, so no MISSION item has reference "2026-04"
        assertThat(forecast.timeline()).flatExtracting(m -> m.items())
            .filteredOn(i -> "MISSION".equals(i.kind()))
            .extracting(i -> i.reference())
            .doesNotContain("2026-04")
            .contains("2026-05");
        // Quarterly recurring anchored at 2026-03 fires in 2026-06 (index 2), NOT in 2026-04 (index 0)
        assertThat(forecast.timeline().get(0).items())
            .noneMatch(i -> "Assurance".equals(i.label()));
        assertThat(forecast.timeline().get(2).items())
            .anyMatch(i -> "Assurance".equals(i.label()));
    }
}
