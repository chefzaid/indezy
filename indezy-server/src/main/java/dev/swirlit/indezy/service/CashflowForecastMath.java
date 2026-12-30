package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.RecurringExpense;
import dev.swirlit.indezy.model.enums.ExpenseFrequency;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.util.FrenchPublicHolidays;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure date, currency, invoice-total, and recurrence calculations supporting {@link CashflowForecastService}.
 */
final class CashflowForecastMath {

    static final int DEFAULT_PAYMENT_DELAY_DAYS = 30;
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private CashflowForecastMath() {
    }

    static Set<String> collectInvoicedMissionPeriods(List<Invoice> allInvoices) {
        Set<String> out = new HashSet<>();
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

    static boolean isVatDeadline(TaxCalendarService.Kind kind) {
        return kind == TaxCalendarService.Kind.VAT_INSTALMENT ||
            kind == TaxCalendarService.Kind.VAT_RETURN ||
            kind == TaxCalendarService.Kind.VAT_PERIOD_RETURN;
    }

    static LocalDate expectedPaymentDate(Invoice inv, Map<Long, Long> delayByClient, LocalDate today) {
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

    static BigDecimal fx(Invoice inv) {
        return inv.getExchangeRate() != null && inv.getExchangeRate().signum() > 0 ? inv.getExchangeRate() : BigDecimal.ONE;
    }

    static boolean recurringHitsMonth(RecurringExpense rec, YearMonth ym, int monthIdx) {
        if (rec.getFrequency() == null || rec.getFrequency() == ExpenseFrequency.MONTHLY) {
            return true;
        }
        int period = rec.getFrequency() == ExpenseFrequency.QUARTERLY ? 3 : 12;
        YearMonth anchor = parseYearMonth(rec.getLastGeneratedMonth(), null);
        if (anchor != null) {
            long diff = ChronoUnit.MONTHS.between(anchor, ym);
            return diff > 0 && diff % period == 0;
        }
        return monthIdx % period == 0;
    }

    static InvoiceTotals invoiceTotalsEur(Invoice inv) {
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

    static BigDecimal invoiceHtEur(Invoice inv) {
        return invoiceTotalsEur(inv).excludingVat();
    }

    static BigDecimal invoiceVatEur(Invoice inv) {
        return invoiceTotalsEur(inv).vat();
    }

    static BigDecimal invoiceTtcEur(Invoice inv) {
        return invoiceTotalsEur(inv).total();
    }

    static int workableDaysBetween(LocalDate from, LocalDate to) {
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

    static YearMonth parseYearMonth(String raw, YearMonth fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return YearMonth.parse(raw.strip());
        } catch (RuntimeException ex) {
            return fallback;
        }
    }
}
