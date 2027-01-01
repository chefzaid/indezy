package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Quote;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.QuoteStatus;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Secondary dashboard widget builders (tax reminders, bookings, quotes, unsubmitted CRA reports,
 * pending testimonials, YTD financials and daily-rate ranges) extracted from {@link DashboardStatsService}.
 */
final class DashboardStatsMetricsHelper {

    private DashboardStatsMetricsHelper() {
    }

    static List<DashboardStatsDto.TaxReminder> buildTaxReminders(ContributionService contributionService,
                                                                 TaxCalendarService taxCalendarService,
                                                                 Long freelanceId, LocalDate today) {
        ArrayList<DashboardStatsDto.TaxReminder> reminders = new ArrayList<>();
        if (contributionService != null) {
            List<Integer> years = today.getMonthValue() == 1 ?
                List.of(today.getYear() - 1, today.getYear()) : List.of(today.getYear());
            for (int year : years) {
                ContributionService.Estimate estimate = contributionService.estimate(freelanceId, year);
                for (ContributionService.Period period : estimate.periods()) {
                    if (period.state() == ContributionService.PeriodState.TO_DECLARE) {
                        String label = period.from().toString() + ".." + period.to().toString();
                        reminders.add(new DashboardStatsDto.TaxReminder(
                            "URSSAF", period.dueOn(), false, period.contributions(), label));
                    }
                }
            }
        }
        if (taxCalendarService != null) {
            LocalDate horizon = today.plusDays(30);
            for (TaxCalendarService.Deadline deadline : taxCalendarService.upcoming(freelanceId)) {
                if (!deadline.dueOn().isAfter(horizon)) {
                    String label = deadline.covers() == null ? null : deadline.covers().toString();
                    reminders.add(new DashboardStatsDto.TaxReminder(
                        deadline.kind().name(), deadline.dueOn(), deadline.monthOnly(), deadline.amount(), label));
                }
            }
        }
        reminders.sort(Comparator.comparing(DashboardStatsDto.TaxReminder::getDueOn));
        return reminders;
    }

    static List<DashboardStatsDto.UpcomingBooking> buildUpcomingBookings(BookingRepository bookingRepository,
                                                                         Clock clock, Long freelanceId) {
        if (bookingRepository == null) {
            return List.of();
        }
        Instant now = clock.instant();
        Instant until = now.plus(DashboardReminders.UPCOMING_INTERVIEW_DAYS, ChronoUnit.DAYS);
        return bookingRepository.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(freelanceId, now).stream()
            .filter(booking -> booking.getCancelledAt() == null && booking.getStartsAt() != null &&
                !booking.getStartsAt().isAfter(until))
            .map(booking -> new DashboardStatsDto.UpcomingBooking(
                booking.getId(), booking.getName(), booking.getCompany(), booking.getStartsAt(),
                booking.getContactId(), booking.getProjectId()))
            .toList();
    }

    static List<DashboardStatsDto.ExpiringQuote> buildExpiringQuotes(QuoteRepository quoteRepository,
                                                                     ClientRepository clientRepository,
                                                                     Long freelanceId, LocalDate today) {
        if (quoteRepository == null) {
            return List.of();
        }
        Map<Long, String> clientNames = new HashMap<>();
        if (clientRepository != null) {
            clientRepository.findByFreelanceId(freelanceId).forEach(c -> {
                if (c.getId() != null) {
                    clientNames.put(c.getId(), c.getCompanyName());
                }
            });
        }
        LocalDate horizon = today.plusDays(14);
        LocalDate earliest = today.minusDays(30);
        return quoteRepository.findByFreelanceIdOrderByCreatedAtDesc(freelanceId).stream()
            .filter(quote -> quote.getStatus() == QuoteStatus.SENT &&
                quote.getValidUntil() != null && !quote.getValidUntil().isAfter(horizon) &&
                !quote.getValidUntil().isBefore(earliest))
            .sorted(Comparator.comparing(Quote::getValidUntil))
            .map(quote -> {
                BigDecimal total = InvoiceTotals.of(quote.getLines()).total();
                long daysLeft = ChronoUnit.DAYS.between(today, quote.getValidUntil());
                String buyerName = quote.getBuyer() != null && quote.getBuyer().getName() != null ?
                    quote.getBuyer().getName() : clientNames.get(quote.getClientId());
                return new DashboardStatsDto.ExpiringQuote(quote.getId(), quote.getNumber(),
                    buyerName, total, quote.getValidUntil(), daysLeft);
            })
            .toList();
    }

    static List<DashboardStatsDto.UnsubmittedReport> buildUnsubmittedReports(
            ActivityReportRepository activityReportRepository, Long freelanceId, List<Project> missions, LocalDate today) {
        if (activityReportRepository == null || missions.isEmpty()) {
            return List.of();
        }
        YearMonth prev = YearMonth.from(today).minusMonths(1);
        LocalDate monthStart = prev.atDay(1);
        LocalDate monthEnd = prev.atEndOfMonth();
        Map<Long, ActivityReport> byProject = new HashMap<>();
        activityReportRepository.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(freelanceId).stream()
            .filter(r -> r.getProject() != null && r.getReportYear() == prev.getYear() &&
                r.getReportMonth() == prev.getMonthValue())
            .forEach(r -> byProject.put(r.getProject().getId(), r));
        ArrayList<DashboardStatsDto.UnsubmittedReport> missing = new ArrayList<>();
        for (Project project : missions) {
            if (project.getArchivedAt() != null || project.getPricingKind() == OfferPricingKind.FORFAIT) {
                continue;
            }
            if (project.getStartDate() == null || project.getStartDate().isAfter(monthEnd)) {
                continue;
            }
            LocalDate last = project.lastDay();
            if (last != null && last.isBefore(monthStart)) {
                continue;
            }
            ActivityReport existing = byProject.get(project.getId());
            if (existing == null || existing.getStatus().isEditable()) {
                missing.add(new DashboardStatsDto.UnsubmittedReport(
                    project.getId(), project.getRole(),
                    project.getClient() == null ? null : project.getClient().getCompanyName(),
                    prev.getYear(), prev.getMonthValue(), existing != null));
            }
        }
        return missing;
    }

    static List<DashboardStatsDto.PendingTestimonial> buildPendingTestimonials(
            TestimonialRepository testimonialRepository, Long freelanceId) {
        if (testimonialRepository == null) {
            return List.of();
        }
        return testimonialRepository.findByFreelanceIdAndStatusOrderByReceivedAtDesc(
                freelanceId, TestimonialStatus.RECEIVED).stream()
            .map(t -> new DashboardStatsDto.PendingTestimonial(
                t.getId(), t.getAuthorName(), t.getAuthorTitle(), t.getReceivedAt()))
            .toList();
    }

    static DashboardStatsDto.YtdFinancials buildYtdFinancials(InvoiceRepository invoiceRepository,
                                                              ExpenseRepository expenseRepository,
                                                              Long freelanceId, int year) {
        if (invoiceRepository == null && expenseRepository == null) {
            return null;
        }
        BigDecimal invoicedHt = BigDecimal.ZERO;
        BigDecimal paidTtc = BigDecimal.ZERO;
        BigDecimal unpaidTtc = BigDecimal.ZERO;
        BigDecimal creditNotesHt = BigDecimal.ZERO;
        if (invoiceRepository != null) {
            List<Invoice> allInvoices = invoiceRepository.findByFreelanceIdOrderByCreatedAtDesc(freelanceId);
            Map<Long, BigDecimal> creditedTtcByOriginal = new HashMap<>();
            for (Invoice inv : allInvoices) {
                if (inv.getStatus() != InvoiceStatus.DRAFT && inv.isCreditNote() && inv.getCreditedInvoiceId() != null) {
                    InvoiceTotals noteTotals = InvoiceTotals.inEuros(inv);
                    if (noteTotals == null) {
                        noteTotals = InvoiceTotals.of(inv.getLines());
                    }
                    creditedTtcByOriginal.merge(inv.getCreditedInvoiceId(), noteTotals.total(), BigDecimal::add);
                }
            }
            for (Invoice invoice : allInvoices) {
                if (invoice.getStatus() == InvoiceStatus.DRAFT ||
                        invoice.getIssueDate() == null || invoice.getIssueDate().getYear() != year) {
                    continue;
                }
                InvoiceTotals totals = InvoiceTotals.inEuros(invoice);
                if (totals == null) {
                    totals = InvoiceTotals.of(invoice.getLines());
                }
                if (invoice.getKind() == InvoiceKind.CREDIT_NOTE) {
                    creditNotesHt = creditNotesHt.add(totals.excludingVat());
                    invoicedHt = invoicedHt.subtract(totals.excludingVat());
                } else {
                    invoicedHt = invoicedHt.add(totals.excludingVat());
                    BigDecimal creditedTtc = invoice.getId() == null ? BigDecimal.ZERO :
                        creditedTtcByOriginal.getOrDefault(invoice.getId(), BigDecimal.ZERO);
                    BigDecimal netTtc = totals.total().subtract(creditedTtc).max(BigDecimal.ZERO);
                    if (invoice.getStatus() == InvoiceStatus.PAID) {
                        paidTtc = paidTtc.add(netTtc);
                    } else if (invoice.getStatus() == InvoiceStatus.ISSUED) {
                        BigDecimal rawPaid = invoice.getPaidAmount() == null ? BigDecimal.ZERO : invoice.getPaidAmount();
                        BigDecimal paidEur = invoice.getCurrency() == InvoiceCurrency.EUR ||
                            invoice.getExchangeRate() == null ? rawPaid : InvoiceTotals.euros(rawPaid, invoice.getExchangeRate());
                        paidTtc = paidTtc.add(paidEur.min(netTtc));
                        unpaidTtc = unpaidTtc.add(netTtc.subtract(paidEur).max(BigDecimal.ZERO));
                    }
                }
            }
        }
        BigDecimal expensesTtc = BigDecimal.ZERO;
        if (expenseRepository != null) {
            for (Expense expense : expenseRepository.findByFreelanceIdOrderBySpentOnDescIdDesc(freelanceId)) {
                if (expense.getSpentOn() != null && expense.getSpentOn().getYear() == year && expense.getAmount() != null) {
                    expensesTtc = expensesTtc.add(expense.getAmount());
                }
            }
        }
        return new DashboardStatsDto.YtdFinancials(year, invoicedHt, paidTtc, unpaidTtc, creditNotesHt, expensesTtc);
    }

    static List<DashboardStatsDto.DailyRateRange> buildDailyRateRanges(List<Project> projects) {
        Map<Integer, Long> counts = new TreeMap<>();
        for (Project project : projects) {
            if (DashboardStatsService.hasPositiveDailyRate(project)) {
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
}
