package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CashflowDtos.CashflowForecast;
import dev.swirlit.indezy.dto.CashflowDtos.CashflowItem;
import dev.swirlit.indezy.dto.CashflowDtos.CashflowMonth;
import dev.swirlit.indezy.dto.CashflowDtos.SimulationRequest;
import dev.swirlit.indezy.dto.CashflowDtos.SimulationResponse;
import dev.swirlit.indezy.dto.CashflowDtos.TaxReserve;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.PurchaseOrder;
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
import dev.swirlit.indezy.tax.FrenchFigures;
import dev.swirlit.indezy.util.FrenchPublicHolidays;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Projects a workspace's rolling 12-month operational cashflow, tax provisioning reserve ("Safe to pay yourself"),
 * and treasury runway from live invoices, client payment delays, active WON missions, Purchase Order ceilings,
 * upcoming French tax calendar deadlines, URSSAF contributions, and operating expenses.
 */
@Service
@RequiredArgsConstructor
public class CashflowForecastService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal DEFAULT_VAT_RATE = new BigDecimal("20.0");
    private static final int DEFAULT_PAYMENT_DELAY_DAYS = 30;
    private static final BigDecimal ESTIMATED_CFE_FALLBACK = new BigDecimal("600.00");

    private final FreelanceRepository freelances;
    private final InvoiceRepository invoices;
    private final ProjectRepository projects;
    private final PurchaseOrderRepository purchaseOrders;
    private final ExpenseRepository expenses;
    private final InvoicePaymentDelays paymentDelays;
    private final TaxCalendarService taxCalendar;
    private final ContributionService contributions;
    private final Clock clock;
    private RecurringExpenseService recurringExpenseService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRecurringExpenseService(RecurringExpenseService service) {
        this.recurringExpenseService = service;
    }

    @Transactional(readOnly = true)
    public CashflowForecast forecast(Long freelanceId, int months, BigDecimal startingBalance) {
        int clampedMonths = Math.max(3, Math.min(24, months));
        BigDecimal balance = startingBalance == null ? ZERO : startingBalance.max(ZERO);
        return compute(freelanceId, new SimulationRequest(balance, clampedMonths, null, 0, 0, 0, ZERO, null, ZERO));
    }

    @Transactional(readOnly = true)
    public SimulationResponse simulate(Long freelanceId, SimulationRequest request) {
        SimulationRequest req = request == null ? SimulationRequest.DEFAULT : request;
        int clampedMonths = req.months() == null ? 12 : Math.max(3, Math.min(24, req.months()));
        BigDecimal balance = req.startingBalance() == null ? ZERO : req.startingBalance().max(ZERO);
        CashflowForecast baseline = compute(freelanceId, new SimulationRequest(balance, clampedMonths, null, 0, 0, 0, ZERO, null, ZERO));
        CashflowForecast simulated = compute(freelanceId, new SimulationRequest(
            balance, clampedMonths, req.dailyRateOverride(), req.renewalShiftMonths(),
            req.benchWeeks(), req.vacationWeeks(), req.plannedLargeExpense(), req.plannedExpenseMonth(),
            req.monthlyRemunerationDraw()));
        BigDecimal baseEnd = baseline.timeline().getLast().endingBalance();
        BigDecimal simEnd = simulated.timeline().getLast().endingBalance();
        return new SimulationResponse(baseline, simulated, simEnd.subtract(baseEnd).setScale(2, RoundingMode.HALF_UP),
            simulated.runwayMonths() - baseline.runwayMonths());
    }

    private CashflowForecast compute(Long freelanceId, SimulationRequest req) {
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        int months = req.months();
        YearMonth startYm = YearMonth.from(today);

        Freelance freelance = freelances.findById(freelanceId).orElse(null);
        BillingIdentity billing = freelance != null && freelance.getBilling() != null ? freelance.getBilling() : new BillingIdentity();
        LegalForm legalForm = billing.getLegalForm();
        boolean portage = legalForm == LegalForm.PORTAGE;
        boolean vatExempt = portage || !Boolean.FALSE.equals(billing.getVatExempt());
        BigDecimal vatRate = vatExempt ? ZERO :
            (billing.getVatRate() != null && billing.getVatRate() > 0 ? BigDecimal.valueOf(billing.getVatRate()) : DEFAULT_VAT_RATE);

        Map<YearMonth, MonthAcc> buckets = new LinkedHashMap<>();
        for (int i = 0; i < months; i++) {
            buckets.put(startYm.plusMonths(i), new MonthAcc());
        }

        Map<Long, Long> delayByClient = paymentDelays.byClient(freelanceId).stream()
            .collect(Collectors.toMap(InvoiceDtos.PaymentDelay::clientId, InvoiceDtos.PaymentDelay::averageDays, (a, b) -> a));
        List<Invoice> allInvoices = invoices.findByFreelanceIdOrderByCreatedAtDesc(freelanceId);

        Context ctx = new Context(freelanceId, today, startYm, months, legalForm, portage, vatExempt, vatRate, delayByClient, buckets);
        BigDecimal pendingVatCollected = applyInvoices(ctx, allInvoices);
        applyMissions(ctx, allInvoices, billing, req);
        BigDecimal upcomingTaxes90d = applyTaxCalendar(ctx);
        BigDecimal pendingVatDeductible = applyExpensesAndDraws(ctx, req);

        return buildForecast(ctx, req, pendingVatCollected, pendingVatDeductible, upcomingTaxes90d);
    }

    private BigDecimal applyInvoices(Context ctx, List<Invoice> allInvoices) {
        Map<Long, InvoiceStatus> statusById = new HashMap<>();
        Map<Long, BigDecimal> creditedTtcByOriginal = new HashMap<>();
        Map<Long, BigDecimal> creditedVatByOriginal = new HashMap<>();
        for (Invoice inv : allInvoices) {
            if (inv.getId() != null) {
                statusById.put(inv.getId(), inv.getStatus());
            }
        }
        for (Invoice inv : allInvoices) {
            if (inv.isCreditNote() && inv.getStatus() != InvoiceStatus.DRAFT && inv.getCreditedInvoiceId() != null) {
                creditedTtcByOriginal.merge(inv.getCreditedInvoiceId(), invoiceTtcEur(inv), BigDecimal::add);
                creditedVatByOriginal.merge(inv.getCreditedInvoiceId(), invoiceVatEur(inv), BigDecimal::add);
            }
        }
        BigDecimal pendingVatCollected = ZERO;
        for (Invoice inv : allInvoices) {
            if (inv.getStatus() != InvoiceStatus.ISSUED) {
                continue;
            }
            if (inv.isCreditNote() && inv.getCreditedInvoiceId() != null) {
                // Linked credit notes either cancel a CREDITED/PAID original or are already netted against their ISSUED original.
                InvoiceStatus origStatus = statusById.get(inv.getCreditedInvoiceId());
                if (origStatus == InvoiceStatus.CREDITED || origStatus == InvoiceStatus.PAID || origStatus == InvoiceStatus.ISSUED) {
                    continue;
                }
            }
            BigDecimal totalTtc = invoiceTtcEur(inv);
            BigDecimal creditedTtc = inv.isCreditNote() ? ZERO : creditedTtcByOriginal.getOrDefault(inv.getId(), ZERO);
            BigDecimal netBeforePaid = totalTtc.subtract(creditedTtc).max(ZERO);
            BigDecimal paid = inv.getPaidAmount() == null ? ZERO : inv.getPaidAmount().multiply(fx(inv));
            BigDecimal remaining = netBeforePaid.subtract(paid).max(ZERO);
            if (remaining.signum() <= 0) {
                continue;
            }
            if (inv.isCreditNote()) {
                remaining = remaining.negate();
            } else if (!ctx.vatExempt()) {
                BigDecimal creditedVat = creditedVatByOriginal.getOrDefault(inv.getId(), ZERO);
                BigDecimal netVat = invoiceVatEur(inv).subtract(creditedVat).max(ZERO);
                BigDecimal unpaidVat = paid.signum() > 0 && netBeforePaid.signum() > 0 ?
                    netVat.multiply(remaining).divide(netBeforePaid, 2, RoundingMode.HALF_UP) : netVat;
                pendingVatCollected = pendingVatCollected.add(unpaidVat);
            }
            LocalDate expected = expectedPaymentDate(inv, ctx.delayByClient(), ctx.today());
            YearMonth ym = YearMonth.from(expected);
            if (ym.isBefore(ctx.startYm())) {
                ym = ctx.startYm();
            }
            MonthAcc acc = ctx.buckets().get(ym);
            if (acc != null) {
                acc.invoicesIn = acc.invoicesIn.add(remaining);
                acc.items.add(new CashflowItem("INVOICE",
                    inv.getNumber() != null ? inv.getNumber() : "#" + inv.getId(),
                    expected, remaining.setScale(2, RoundingMode.HALF_UP), remaining.signum() >= 0,
                    inv.getBuyer() != null ? inv.getBuyer().getName() : null));
            }
        }
        return pendingVatCollected;
    }

    private void applyMissions(Context ctx, List<Invoice> allInvoices, BillingIdentity billing, SimulationRequest req) {
        Map<Long, BigDecimal> poRemaining = computePoRemainingBudget(ctx.freelanceId(), allInvoices);
        java.util.Set<String> invoicedPeriods = collectInvoicedMissionPeriods(allInvoices);
        List<Project> activeRegie = projects.findByFreelanceId(ctx.freelanceId()).stream()
            .filter(p -> p.getStatus() == ProjectStatus.WON && p.getArchivedAt() == null)
            .filter(p -> p.getPricingKind() != OfferPricingKind.FORFAIT && p.getDailyRate() != null && p.getDailyRate() > 0)
            .toList();
        if (activeRegie.isEmpty()) {
            return;
        }
        BigDecimal contribRate = effectiveContributionRate(ctx.freelanceId(), ctx.legalForm(), billing, ctx.today().getYear());
        int benchDaysLeft = (req.benchWeeks() == null ? 0 : Math.max(0, req.benchWeeks())) * 5;
        int vacationDaysTotal = (req.vacationWeeks() == null ? 0 : Math.max(0, req.vacationWeeks())) * 5;
        int vacationDaysDistributed = 0;

        for (int i = 0; i < ctx.months(); i++) {
            YearMonth workYm = ctx.startYm().plusMonths(i);
            int workable = i == 0 && ctx.today().getDayOfMonth() > 1 ?
                workableDaysBetween(ctx.today(), workYm.atEndOfMonth()) : FrenchPublicHolidays.businessDays(workYm);
            int benchUsed = Math.min(workable, benchDaysLeft);
            benchDaysLeft -= benchUsed;
            int targetVacCumulative = vacationDaysTotal > 0 ?
                (int) Math.round((double) vacationDaysTotal * (i + 1) / ctx.months()) : 0;
            int vacShare = Math.min(workable - benchUsed, Math.max(0, targetVacCumulative - vacationDaysDistributed));
            vacationDaysDistributed += vacShare;
            int billableDays = Math.max(0, workable - benchUsed - vacShare);
            if (billableDays <= 0) {
                continue;
            }
            for (Project project : activeRegie) {
                if (invoicedPeriods.contains(project.getId() + ":" + workYm)) {
                    continue;
                }
                addMissionMonth(ctx, project, workYm, billableDays, req, contribRate, poRemaining);
            }
        }
    }

    private static java.util.Set<String> collectInvoicedMissionPeriods(List<Invoice> allInvoices) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (Invoice inv : allInvoices) {
            if (inv.getProjectId() == null || inv.isCreditNote() ||
                    inv.getStatus() == InvoiceStatus.DRAFT || inv.getStatus() == InvoiceStatus.CREDITED) {
                continue;
            }
            if (inv.getPeriodStart() != null) {
                YearMonth start = YearMonth.from(inv.getPeriodStart());
                YearMonth end = inv.getPeriodEnd() != null ? YearMonth.from(inv.getPeriodEnd()) : start;
                for (YearMonth ym = start; !ym.isAfter(end); ym = ym.plusMonths(1)) {
                    out.add(inv.getProjectId() + ":" + ym);
                }
            } else if (inv.getIssueDate() != null && inv.getIssueDate().getDayOfMonth() >= 25) {
                out.add(inv.getProjectId() + ":" + YearMonth.from(inv.getIssueDate()));
            }
        }
        return out;
    }

    private void addMissionMonth(Context ctx, Project project, YearMonth workYm, int billableDays,
                                 SimulationRequest req, BigDecimal contribRate, Map<Long, BigDecimal> poRemaining) {
        int shiftMonths = req.renewalShiftMonths() == null ? 0 : req.renewalShiftMonths();
        BigDecimal rateOverride = req.dailyRateOverride();
        LocalDate start = project.getStartDate();
        if (start != null && start.isAfter(workYm.atEndOfMonth())) {
            return;
        }
        LocalDate rawEnd = project.lastDay();
        LocalDate effectiveEnd = rawEnd == null ? null : rawEnd.plusMonths(shiftMonths);
        if (effectiveEnd != null && effectiveEnd.isBefore(workYm.atDay(1))) {
            return;
        }
        LocalDate segStart = workYm.equals(ctx.startYm()) && ctx.today().getDayOfMonth() > 1 ? ctx.today() : workYm.atDay(1);
        if (start != null && start.isAfter(segStart)) {
            segStart = start;
        }
        LocalDate segEnd = effectiveEnd != null && effectiveEnd.isBefore(workYm.atEndOfMonth()) ? effectiveEnd : workYm.atEndOfMonth();
        int projectDays = Math.min(billableDays, workableDaysBetween(segStart, segEnd));
        if (projectDays <= 0) {
            return;
        }
        BigDecimal rate = rateOverride != null && rateOverride.signum() > 0 ? rateOverride : BigDecimal.valueOf(project.getDailyRate());
        BigDecimal ht = rate.multiply(BigDecimal.valueOf(projectDays));

        BigDecimal poLeft = poRemaining.get(project.getId());
        if (poLeft != null) {
            if (poLeft.signum() <= 0) {
                return;
            }
            ht = ht.min(poLeft);
            poRemaining.put(project.getId(), poLeft.subtract(ht).max(ZERO));
        }

        BigDecimal ttc = ctx.vatExempt() ? ht : ht.multiply(BigDecimal.ONE.add(ctx.vatRate().divide(HUNDRED, 4, RoundingMode.HALF_UP)));
        dev.swirlit.indezy.model.Client billed = project.getMiddleman() != null ? project.getMiddleman() : project.getClient();
        long delayDays = billed != null ?
            ctx.delayByClient().getOrDefault(billed.getId(), (long) DEFAULT_PAYMENT_DELAY_DAYS) : DEFAULT_PAYMENT_DELAY_DAYS;
        LocalDate receiptDate = workYm.atEndOfMonth().plusDays(delayDays);
        YearMonth receiptYm = YearMonth.from(receiptDate);
        MonthAcc receiptAcc = ctx.buckets().get(receiptYm);
        if (receiptAcc == null) {
            return;
        }
        receiptAcc.projectedBillingIn = receiptAcc.projectedBillingIn.add(ttc);
        receiptAcc.items.add(new CashflowItem("MISSION", project.getRole(), receiptDate,
            ttc.setScale(2, RoundingMode.HALF_UP), true, workYm.toString()));
        if (!ctx.vatExempt()) {
            BigDecimal projectedVat = ttc.subtract(ht).setScale(2, RoundingMode.HALF_UP);
            if (projectedVat.signum() > 0) {
                YearMonth vatYm = receiptYm.plusMonths(1);
                MonthAcc vatAcc = ctx.buckets().get(vatYm);
                if (vatAcc != null) {
                    vatAcc.taxOut = vatAcc.taxOut.add(projectedVat);
                    vatAcc.items.add(new CashflowItem("TAX_VAT_PROJECTED", "TVA collectée (" + workYm + ")",
                        vatYm.atEndOfMonth(), projectedVat.negate(), false, workYm.toString()));
                }
            }
        }
        if (contribRate.signum() > 0) {
            BigDecimal contrib = ht.multiply(contribRate).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            YearMonth contribYm = receiptYm.plusMonths(1);
            MonthAcc contribAcc = ctx.buckets().get(contribYm);
            if (contribAcc != null) {
                contribAcc.contributionsOut = contribAcc.contributionsOut.add(contrib);
                contribAcc.items.add(new CashflowItem("CONTRIBUTION", "URSSAF / Charges (" + workYm + ")",
                    contribYm.atEndOfMonth(), contrib.negate(), false, ctx.legalForm() != null ? ctx.legalForm().name() : null));
            }
        }
    }

    private BigDecimal applyTaxCalendar(Context ctx) {
        if (ctx.portage()) {
            return ZERO;
        }
        BigDecimal upcoming90d = ZERO;
        LocalDate ninetyDays = ctx.today().plusDays(90);
        for (TaxCalendarService.Deadline d : taxCalendar.upcoming(ctx.freelanceId())) {
            if (d.dueOn() == null || d.dueOn().isBefore(ctx.today())) {
                continue;
            }
            if (d.kind() == TaxCalendarService.Kind.DES) {
                // DES is an informational EU reverse-charge customs declaration, not a cash tax payment.
                continue;
            }
            if (ctx.vatExempt() && isVatDeadline(d.kind())) {
                continue;
            }
            BigDecimal amount = d.amount() != null ? d.amount() :
                (d.kind() == TaxCalendarService.Kind.CFE ? ESTIMATED_CFE_FALLBACK : ZERO);
            if (amount.signum() <= 0) {
                continue;
            }
            if (!d.dueOn().isAfter(ninetyDays)) {
                upcoming90d = upcoming90d.add(amount);
            }
            MonthAcc acc = ctx.buckets().get(YearMonth.from(d.dueOn()));
            if (acc != null) {
                acc.taxOut = acc.taxOut.add(amount);
                acc.items.add(new CashflowItem("TAX_" + d.kind().name(), d.kind().name(), d.dueOn(),
                    amount.negate(), false, d.covers() != null ? d.covers().toString() : null));
            }
        }
        return upcoming90d;
    }

    private BigDecimal applyExpensesAndDraws(Context ctx, SimulationRequest req) {
        List<Expense> recent = expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(ctx.freelanceId()).stream()
            .filter(e -> e.getSpentOn() != null && !e.getSpentOn().isBefore(ctx.today().minusMonths(3)))
            .toList();
        BigDecimal trailing3mTotal = recent.stream().map(Expense::getAmount).filter(Objects::nonNull).reduce(ZERO, BigDecimal::add);
        BigDecimal avgMonthly = trailing3mTotal.divide(BigDecimal.valueOf(3), 2, RoundingMode.HALF_UP);
        BigDecimal pendingVatDeductible = ctx.vatExempt() ? ZERO :
            recent.stream().map(Expense::getVat).filter(Objects::nonNull).reduce(ZERO, BigDecimal::add);

        BigDecimal largeExp = req.plannedLargeExpense() == null ? ZERO : req.plannedLargeExpense().max(ZERO);
        YearMonth largeExpYm = parseYearMonth(req.plannedExpenseMonth(), ctx.startYm().plusMonths(1));
        BigDecimal monthlyDraw = req.monthlyRemunerationDraw() == null ? ZERO : req.monthlyRemunerationDraw().max(ZERO);
        List<dev.swirlit.indezy.model.RecurringExpense> activeRecurring = recurringExpenseService == null ? List.of() :
            recurringExpenseService.activeForCashflow(ctx.freelanceId());

        BigDecimal recurringMonthlyEquiv = ZERO;
        for (dev.swirlit.indezy.model.RecurringExpense rec : activeRecurring) {
            if (rec.getAmountTtc() != null && rec.getAmountTtc().signum() > 0) {
                int divisor = rec.getFrequency() == null ? 1 : switch (rec.getFrequency()) {
                    case MONTHLY -> 1;
                    case QUARTERLY -> 3;
                    case ANNUAL -> 12;
                };
                recurringMonthlyEquiv = recurringMonthlyEquiv.add(
                    rec.getAmountTtc().divide(BigDecimal.valueOf(divisor), 2, RoundingMode.HALF_UP));
            }
        }
        BigDecimal variableMonthly = avgMonthly.subtract(recurringMonthlyEquiv).max(ZERO);

        int monthIdx = 0;
        for (Map.Entry<YearMonth, MonthAcc> entry : ctx.buckets().entrySet()) {
            YearMonth ym = entry.getKey();
            MonthAcc acc = entry.getValue();
            for (dev.swirlit.indezy.model.RecurringExpense rec : activeRecurring) {
                boolean hits = recurringHitsMonth(rec, ym, monthIdx);
                if (hits && rec.getAmountTtc() != null && rec.getAmountTtc().signum() > 0) {
                    acc.expensesOut = acc.expensesOut.add(rec.getAmountTtc());
                    int day = Math.max(1, Math.min(rec.getDayOfMonth(), ym.lengthOfMonth()));
                    acc.items.add(new CashflowItem("RECURRING_EXPENSE", rec.getLabel(), ym.atDay(day),
                        rec.getAmountTtc().negate(), false, rec.getFrequency() != null ? rec.getFrequency().name() : "MONTHLY"));
                }
            }
            if (variableMonthly.signum() > 0) {
                acc.expensesOut = acc.expensesOut.add(variableMonthly);
                acc.items.add(new CashflowItem("EXPENSE_BASELINE", "Operating expenses avg", ym.atEndOfMonth(),
                    variableMonthly.negate(), false, null));
            }
            monthIdx++;
            if (largeExp.signum() > 0 && ym.equals(largeExpYm)) {
                acc.expensesOut = acc.expensesOut.add(largeExp);
                acc.items.add(new CashflowItem("PLANNED_EXPENSE", "Planned large expense", ym.atDay(15),
                    largeExp.negate(), false, null));
            }
            if (monthlyDraw.signum() > 0) {
                acc.remunerationOut = acc.remunerationOut.add(monthlyDraw);
                acc.items.add(new CashflowItem("REMUNERATION", "Monthly owner draw", ym.atEndOfMonth(),
                    monthlyDraw.negate(), false, null));
            }
        }
        return pendingVatDeductible;
    }

    private CashflowForecast buildForecast(Context ctx, SimulationRequest req, BigDecimal pendingVatCollected,
                                           BigDecimal pendingVatDeductible, BigDecimal upcomingTaxes90d) {
        BigDecimal startingBalance = req.startingBalance();
        BigDecimal running = startingBalance;
        BigDecimal minBalance = running;
        String minBalanceMonth = ctx.startYm().toString();
        BigDecimal netNext30d = ZERO;
        BigDecimal netNext90d = ZERO;
        int runwayMonths = ctx.months();
        boolean depleted = false;

        List<CashflowMonth> timeline = new ArrayList<>();
        int index = 0;
        for (Map.Entry<YearMonth, MonthAcc> entry : ctx.buckets().entrySet()) {
            MonthAcc acc = entry.getValue();
            BigDecimal cashIn = acc.invoicesIn.add(acc.projectedBillingIn).setScale(2, RoundingMode.HALF_UP);
            BigDecimal totalOut = acc.taxOut.add(acc.contributionsOut).add(acc.expensesOut).add(acc.remunerationOut)
                .setScale(2, RoundingMode.HALF_UP);
            BigDecimal net = cashIn.subtract(totalOut).setScale(2, RoundingMode.HALF_UP);
            running = running.add(net).setScale(2, RoundingMode.HALF_UP);
            if (index == 0) {
                netNext30d = net;
            }
            if (index < 3) {
                netNext90d = netNext90d.add(net);
            }
            if (running.compareTo(minBalance) < 0) {
                minBalance = running;
                minBalanceMonth = entry.getKey().toString();
            }
            if (!depleted && running.signum() < 0) {
                runwayMonths = index;
                depleted = true;
            }
            acc.items.sort(Comparator.comparing(CashflowItem::expectedOn, Comparator.nullsLast(Comparator.naturalOrder())));
            timeline.add(new CashflowMonth(entry.getKey().toString(), cashIn,
                acc.invoicesIn.setScale(2, RoundingMode.HALF_UP), acc.projectedBillingIn.setScale(2, RoundingMode.HALF_UP),
                acc.taxOut.setScale(2, RoundingMode.HALF_UP), acc.contributionsOut.setScale(2, RoundingMode.HALF_UP),
                acc.expensesOut.setScale(2, RoundingMode.HALF_UP), acc.remunerationOut.setScale(2, RoundingMode.HALF_UP),
                net, running, acc.items));
            index++;
        }

        TaxReserve reserve = buildTaxReserve(ctx, startingBalance, pendingVatCollected, pendingVatDeductible, upcomingTaxes90d);
        return new CashflowForecast(ctx.months(), ctx.today(), ctx.legalForm() != null ? ctx.legalForm().name() : null,
            ctx.vatExempt(), startingBalance.setScale(2, RoundingMode.HALF_UP), netNext30d.setScale(2, RoundingMode.HALF_UP),
            netNext90d.setScale(2, RoundingMode.HALF_UP), minBalance.setScale(2, RoundingMode.HALF_UP),
            minBalanceMonth, runwayMonths, reserve, timeline);
    }

    private TaxReserve buildTaxReserve(Context ctx, BigDecimal startingBalance, BigDecimal pendingVatCollected,
                                       BigDecimal pendingVatDeductible, BigDecimal upcomingTaxes90d) {
        BigDecimal netVat = ctx.vatExempt() ? ZERO :
            pendingVatCollected.subtract(pendingVatDeductible).max(ZERO).setScale(2, RoundingMode.HALF_UP);
        BigDecimal accruedContributions = ZERO;
        if (!ctx.portage()) {
            ContributionService.Estimate est = contributions.estimate(ctx.freelanceId(), ctx.today().getYear());
            if (!est.periods().isEmpty()) {
                accruedContributions = est.periods().stream()
                    .filter(p -> p.state() != ContributionService.PeriodState.PAST)
                    .map(ContributionService.Period::contributions).filter(Objects::nonNull)
                    .reduce(ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
            } else if (est.contributions() != null) {
                accruedContributions = est.contributions().divide(BigDecimal.valueOf(4), 2, RoundingMode.HALF_UP);
            }
        }
        BigDecimal totalReserve = netVat.add(accruedContributions).add(upcomingTaxes90d).setScale(2, RoundingMode.HALF_UP);
        BigDecimal safeToPay = startingBalance.subtract(totalReserve).max(ZERO).setScale(2, RoundingMode.HALF_UP);
        return new TaxReserve(pendingVatCollected.setScale(2, RoundingMode.HALF_UP),
            pendingVatDeductible.setScale(2, RoundingMode.HALF_UP), netVat, accruedContributions,
            upcomingTaxes90d.setScale(2, RoundingMode.HALF_UP), totalReserve, safeToPay);
    }

    private Map<Long, BigDecimal> computePoRemainingBudget(Long freelanceId, List<Invoice> allInvoices) {
        List<PurchaseOrder> allPos = purchaseOrders.findByProjectFreelanceIdOrderByIdAsc(freelanceId);
        if (allPos.isEmpty()) {
            return Map.of();
        }
        Map<Long, BigDecimal> ceilingByProject = new HashMap<>();
        for (PurchaseOrder po : allPos) {
            if (po.getProject() == null) {
                continue;
            }
            Long pid = po.getProject().getId();
            BigDecimal add = po.getAmountCeiling();
            if (add == null && po.getDayCeiling() != null && po.getProject().getDailyRate() != null) {
                add = po.getDayCeiling().multiply(BigDecimal.valueOf(po.getProject().getDailyRate()));
            }
            if (add != null && add.signum() > 0) {
                ceilingByProject.merge(pid, add, BigDecimal::add);
            }
        }
        if (ceilingByProject.isEmpty()) {
            return Map.of();
        }
        Map<Long, BigDecimal> invoicedByProject = new HashMap<>();
        for (Invoice inv : allInvoices) {
            // Keep CREDITED originals so issued credit notes net against them instead of double-subtracting.
            if (inv.getProjectId() == null || inv.getStatus() == InvoiceStatus.DRAFT) {
                continue;
            }
            BigDecimal ht = invoiceHtEur(inv);
            invoicedByProject.merge(inv.getProjectId(), inv.isCreditNote() ? ht.negate() : ht, BigDecimal::add);
        }
        Map<Long, BigDecimal> remaining = new HashMap<>();
        ceilingByProject.forEach((pid, ceil) -> remaining.put(pid, ceil.subtract(invoicedByProject.getOrDefault(pid, ZERO)).max(ZERO)));
        return remaining;
    }

    private BigDecimal effectiveContributionRate(Long freelanceId, LegalForm form, BillingIdentity billing, int year) {
        if (form == LegalForm.PORTAGE) {
            return ZERO;
        }
        if (billing.getOwnContributionRate() != null && billing.getOwnContributionRate() > 0) {
            return BigDecimal.valueOf(billing.getOwnContributionRate());
        }
        if (form == LegalForm.MICRO_ENTREPRISE) {
            MicroActivity activity = billing.getMicroActivity() == null ? MicroActivity.BNC_SSI : billing.getMicroActivity();
            BigDecimal rate = FrenchFigures.of(year).rate(activity, Boolean.TRUE.equals(billing.getIncomeTaxDischarge()));
            return rate != null ? rate : new BigDecimal("25.6");
        }
        if (form == LegalForm.EI || form == LegalForm.EURL) {
            return new BigDecimal("32.0");
        }
        if (form == LegalForm.SASU || form == LegalForm.SAS || form == LegalForm.SARL) {
            return new BigDecimal("28.0");
        }
        ContributionService.Estimate est = contributions.estimate(freelanceId, year);
        return est.rate() != null ? est.rate() : new BigDecimal("25.0");
    }

    private static boolean isVatDeadline(TaxCalendarService.Kind kind) {
        return kind == TaxCalendarService.Kind.VAT_INSTALMENT ||
            kind == TaxCalendarService.Kind.VAT_RETURN ||
            kind == TaxCalendarService.Kind.VAT_PERIOD_RETURN;
    }

    private static LocalDate expectedPaymentDate(Invoice inv, Map<Long, Long> delayByClient, LocalDate today) {
        if (inv.getIssueDate() != null && inv.getClientId() != null && delayByClient.containsKey(inv.getClientId())) {
            return inv.getIssueDate().plusDays(Math.max(0L, delayByClient.get(inv.getClientId())));
        }
        if (inv.getDueDate() != null) {
            return inv.getDueDate();
        }
        if (inv.getIssueDate() != null) {
            return inv.getIssueDate().plusDays(DEFAULT_PAYMENT_DELAY_DAYS);
        }
        return today.plusDays(DEFAULT_PAYMENT_DELAY_DAYS);
    }

    private static BigDecimal fx(Invoice inv) {
        return inv.getExchangeRate() != null && inv.getExchangeRate().signum() > 0 ? inv.getExchangeRate() : BigDecimal.ONE;
    }

    private static boolean recurringHitsMonth(dev.swirlit.indezy.model.RecurringExpense rec, YearMonth ym, int monthIdx) {
        if (rec.getFrequency() == null || rec.getFrequency() == dev.swirlit.indezy.model.enums.ExpenseFrequency.MONTHLY) {
            return true;
        }
        int period = rec.getFrequency() == dev.swirlit.indezy.model.enums.ExpenseFrequency.QUARTERLY ? 3 : 12;
        YearMonth anchor = parseYearMonth(rec.getLastGeneratedMonth(), null);
        if (anchor != null) {
            long diff = java.time.temporal.ChronoUnit.MONTHS.between(anchor, ym);
            return diff > 0 && diff % period == 0;
        }
        return monthIdx % period == 0;
    }

    private static InvoiceTotals invoiceTotalsEur(Invoice inv) {
        List<InvoiceLine> safeLines = inv.getLines().stream().map(line -> {
            InvoiceLine copy = new InvoiceLine();
            copy.setQuantity(line.getQuantity() == null ? BigDecimal.ONE : line.getQuantity());
            copy.setUnitPrice(line.getUnitPrice() == null ? ZERO : line.getUnitPrice());
            copy.setVatRate(line.getVatRate() == null ? ZERO : line.getVatRate());
            return copy;
        }).toList();
        InvoiceTotals totals = InvoiceTotals.of(safeLines);
        BigDecimal rate = fx(inv);
        if (BigDecimal.ONE.compareTo(rate) == 0) {
            return totals;
        }
        BigDecimal ht = InvoiceTotals.euros(totals.excludingVat(), rate);
        BigDecimal ttc = InvoiceTotals.euros(totals.total(), rate);
        return new InvoiceTotals(ht, ttc.subtract(ht), ttc);
    }

    private static BigDecimal invoiceHtEur(Invoice inv) {
        return invoiceTotalsEur(inv).excludingVat();
    }

    private static BigDecimal invoiceVatEur(Invoice inv) {
        return invoiceTotalsEur(inv).vat();
    }

    private static BigDecimal invoiceTtcEur(Invoice inv) {
        return invoiceTotalsEur(inv).total();
    }

    private static int workableDaysBetween(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            return 0;
        }
        var holidays = FrenchPublicHolidays.of(from.getYear());
        int count = 0;
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (!FrenchPublicHolidays.isWeekend(d) && !holidays.containsKey(d)) {
                count++;
            }
        }
        return count;
    }

    private static YearMonth parseYearMonth(String raw, YearMonth fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return YearMonth.parse(raw.strip());
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private record Context(Long freelanceId, LocalDate today, YearMonth startYm, int months, LegalForm legalForm,
                           boolean portage, boolean vatExempt, BigDecimal vatRate, Map<Long, Long> delayByClient,
                           Map<YearMonth, MonthAcc> buckets) {
    }

    private static final class MonthAcc {
        BigDecimal invoicesIn = ZERO;
        BigDecimal projectedBillingIn = ZERO;
        BigDecimal taxOut = ZERO;
        BigDecimal contributionsOut = ZERO;
        BigDecimal expensesOut = ZERO;
        BigDecimal remunerationOut = ZERO;
        final List<CashflowItem> items = new ArrayList<>();
    }
}
