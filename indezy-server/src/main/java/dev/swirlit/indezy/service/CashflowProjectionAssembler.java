package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CashflowDtos.CashflowForecast;
import dev.swirlit.indezy.dto.CashflowDtos.CashflowItem;
import dev.swirlit.indezy.dto.CashflowDtos.CashflowMonth;
import dev.swirlit.indezy.dto.CashflowDtos.TaxReserve;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.PurchaseOrder;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.LegalForm;
import dev.swirlit.indezy.model.enums.MicroActivity;
import dev.swirlit.indezy.repository.PurchaseOrderRepository;
import dev.swirlit.indezy.tax.FrenchFigures;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Package-private helpers assembling monthly cashflow timelines, tax reserves, PO ceilings, and contribution rates. */
final class CashflowProjectionAssembler {

    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private CashflowProjectionAssembler() {
    }

    static final class MonthAcc {
        BigDecimal invoicesIn = ZERO;
        BigDecimal projectedBillingIn = ZERO;
        BigDecimal taxOut = ZERO;
        BigDecimal contributionsOut = ZERO;
        BigDecimal expensesOut = ZERO;
        BigDecimal remunerationOut = ZERO;
        final List<CashflowItem> items = new ArrayList<>();
    }

    record ForecastMeta(Long freelanceId, LocalDate today, YearMonth startYm, int months, LegalForm legalForm,
                        boolean portage, boolean vatExempt, BigDecimal startingBalance) {
    }

    static CashflowForecast buildForecast(ForecastMeta meta, Map<YearMonth, MonthAcc> buckets,
                                          BigDecimal pendingVatCollected, BigDecimal pendingVatDeductible,
                                          BigDecimal upcomingTaxes90d, ContributionService contributions) {
        BigDecimal startingBalance = meta.startingBalance();
        BigDecimal running = startingBalance;
        BigDecimal minBalance = running;
        String minBalanceMonth = meta.startYm().toString();
        BigDecimal netNext30d = ZERO;
        BigDecimal netNext90d = ZERO;
        int runwayMonths = meta.months();
        boolean depleted = false;

        List<CashflowMonth> timeline = new ArrayList<>();
        int index = 0;
        for (Map.Entry<YearMonth, MonthAcc> entry : buckets.entrySet()) {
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

        TaxReserve reserve = buildTaxReserve(meta, pendingVatCollected, pendingVatDeductible, upcomingTaxes90d, contributions);
        return new CashflowForecast(meta.months(), meta.today(), meta.legalForm() != null ? meta.legalForm().name() : null,
            meta.vatExempt(), startingBalance.setScale(2, RoundingMode.HALF_UP), netNext30d.setScale(2, RoundingMode.HALF_UP),
            netNext90d.setScale(2, RoundingMode.HALF_UP), minBalance.setScale(2, RoundingMode.HALF_UP),
            minBalanceMonth, runwayMonths, reserve, timeline);
    }

    static TaxReserve buildTaxReserve(ForecastMeta meta, BigDecimal pendingVatCollected,
                                      BigDecimal pendingVatDeductible, BigDecimal upcomingTaxes90d,
                                      ContributionService contributions) {
        BigDecimal netVat = meta.vatExempt() ? ZERO :
            pendingVatCollected.subtract(pendingVatDeductible).max(ZERO).setScale(2, RoundingMode.HALF_UP);
        BigDecimal accruedContributions = ZERO;
        if (!meta.portage()) {
            ContributionService.Estimate est = contributions.estimate(meta.freelanceId(), meta.today().getYear());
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
        BigDecimal safeToPay = meta.startingBalance().subtract(totalReserve).max(ZERO).setScale(2, RoundingMode.HALF_UP);
        return new TaxReserve(pendingVatCollected.setScale(2, RoundingMode.HALF_UP),
            pendingVatDeductible.setScale(2, RoundingMode.HALF_UP), netVat, accruedContributions,
            upcomingTaxes90d.setScale(2, RoundingMode.HALF_UP), totalReserve, safeToPay);
    }

    static Map<Long, BigDecimal> computePoRemainingBudget(Long freelanceId, List<Invoice> allInvoices,
                                                          PurchaseOrderRepository purchaseOrders) {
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
            if (inv.getProjectId() == null || inv.getStatus() == InvoiceStatus.DRAFT) {
                continue;
            }
            BigDecimal ht = CashflowForecastMath.invoiceHtEur(inv);
            invoicedByProject.merge(inv.getProjectId(), inv.isCreditNote() ? ht.negate() : ht, BigDecimal::add);
        }
        Map<Long, BigDecimal> remaining = new HashMap<>();
        ceilingByProject.forEach((pid, ceil) -> remaining.put(pid, ceil.subtract(invoicedByProject.getOrDefault(pid, ZERO)).max(ZERO)));
        return remaining;
    }

    static BigDecimal effectiveContributionRate(Long freelanceId, LegalForm form, BillingIdentity billing,
                                                int year, ContributionService contributions) {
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
}
