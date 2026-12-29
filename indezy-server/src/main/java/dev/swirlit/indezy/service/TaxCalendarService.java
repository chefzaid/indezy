package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.enums.DeclarationFrequency;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.LegalForm;
import dev.swirlit.indezy.model.enums.VatRegime;
import dev.swirlit.indezy.model.enums.VatTreatment;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.util.FrenchPublicHolidays;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;
import java.text.Normalizer;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The tax deadlines beside the URSSAF declarations (see docs/features.md#tax-calendar), the next twelve months: the CFE
 * by 15 December, and, while charging VAT under the simplified regime with a year closed on 31 December, its two
 * instalments (55 % in July and 40 % in December of the VAT of the year before) and the annual return with the balance
 * by the second working day after 1 May, each instalment estimated from the VAT on the payments received, before the VAT
 * on expenses. Under the normal regime, the VAT return (CA3) of each month, or of each quarter, instead: due the next
 * month on the day impots.gouv.fr gives (checked 2026-11-24, "Dates limites de transmission des CA3"), by the business's
 * place (Paris and its inner suburbs, or elsewhere), its form and the operator's name or the SIREN; when they are not
 * known, only the month. Dates from service-public.gouv.fr (checked 2026-11-23); a day falling on a weekend or a public
 * holiday moves to the next working day.
 */
@Service
@RequiredArgsConstructor
public class TaxCalendarService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final BigDecimal JULY_SHARE = new BigDecimal("0.55");
    private static final BigDecimal DECEMBER_SHARE = new BigDecimal("0.40");
    private static final int CFE_DAY = 15;
    private static final int MONTHS = 12;
    private static final int INSTALMENT_DAY = 15;
    /** Monthly instalments listed ahead: the next three, so the calendar is not twelve times the same line. */
    static final int MONTHLY_SHOWN = 3;
    private static final int QUARTER = 3;
    /** A French postcode in the address, its first two digits the department. */
    private static final Pattern POSTCODE = Pattern.compile("\\b(\\d{5})\\b");
    private static final Set<String> INNER_PARIS = Set.of("75", "92", "93", "94");

    private final FreelanceRepository freelances;
    private final RevenueCeilingService revenue;
    private final Clock clock;
    private ExpenseRepository expenses;
    private InvoiceRepository invoices;

    @Autowired(required = false)
    void setExpenses(ExpenseRepository expenses) {
        this.expenses = expenses;
    }

    @Autowired(required = false)
    void setInvoices(InvoiceRepository invoices) {
        this.invoices = invoices;
    }

    /** What is due: the CFE, a VAT instalment or the annual VAT return. */
    public enum Kind {
        CFE,
        /** An instalment of the income tax on the activity (prélèvement à la source), debited on the 15th. */
        INCOME_TAX_INSTALMENT,
        VAT_INSTALMENT,
        VAT_RETURN,
        /** The normal regime's VAT return (CA3) of a month or a quarter ({@code covers}, its first month). */
        VAT_PERIOD_RETURN,
        /** Monthly Déclaration Européenne de Services (DES), due on the 10th working day of the following month. */
        DES
    }

    /**
     * A deadline: what, the day (for a VAT instalment, the last day of its month: the notice gives the day), whether only
     * the month is known, and the amount estimated, null when Indezy cannot estimate it (the CFE).
     */
    public record Deadline(Kind kind, LocalDate dueOn, boolean monthOnly, BigDecimal amount, YearMonth covers, Integer months) {

        public Deadline(Kind kind, LocalDate dueOn, boolean monthOnly, BigDecimal amount) {
            this(kind, dueOn, monthOnly, amount, null, null);
        }
    }

    @Transactional(readOnly = true)
    public List<Deadline> upcoming(Long freelanceId) {
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        LocalDate until = today.plusMonths(MONTHS);
        Optional<Freelance> freelance = freelances.findById(freelanceId);
        BillingIdentity billing = freelance.map(Freelance::getBilling).orElseGet(BillingIdentity::new);
        LegalForm form = billing.getLegalForm();
        boolean chargesVat = form != LegalForm.PORTAGE && Boolean.FALSE.equals(billing.getVatExempt());
        List<RevenueCeilingService.Payment> payments = chargesVat ? revenue.payments(freelanceId) : List.of();
        List<Expense> allExpenses = chargesVat && expenses != null ? expenses.findByFreelanceIdOrderBySpentOnDescIdDesc(freelanceId) : List.of();
        List<Deadline> deadlines = new ArrayList<>();
        // The income tax on a micro-entreprise's or an EI's revenue is paid in instalments, unless paid with the contributions.
        boolean instalments = (form == LegalForm.MICRO_ENTREPRISE || form == LegalForm.EI) &&
            !Boolean.TRUE.equals(billing.getIncomeTaxDischarge());
        if (instalments) {
            deadlines.addAll(instalments(today, billing.getIncomeTaxFrequency()));
        }
        // A portage employee owes no CFE: the portage company does.
        boolean cfe = billing.getLegalForm() != LegalForm.PORTAGE;
        VatRegime regime = billing.getVatRegime() == null ? VatRegime.SIMPLIFIED : billing.getVatRegime();
        if (chargesVat && regime != VatRegime.SIMPLIFIED) {
            Integer day = returnDay(billing, freelance.map(Freelance::getLastName).orElse(null));
            deadlines.addAll(periodReturns(today, regime == VatRegime.NORMAL_QUARTERLY, day, payments, allExpenses));
        }
        for (int year = today.getYear(); year <= until.getYear(); year++) {
            if (cfe) {
                deadlines.add(new Deadline(Kind.CFE, workingDayFrom(LocalDate.of(year, Month.DECEMBER, CFE_DAY)), false, null));
            }
            if (chargesVat && regime == VatRegime.SIMPLIFIED) {
                BigDecimal lastYear = netVat(payments, allExpenses, year - 1);
                BigDecimal twoYearsAgo = netVat(payments, allExpenses, year - 2).max(BigDecimal.ZERO);
                BigDecimal instalmentsPaid = share(twoYearsAgo, JULY_SHARE).add(share(twoYearsAgo, DECEMBER_SHARE));
                BigDecimal ca12Balance = lastYear.subtract(instalmentsPaid).max(BigDecimal.ZERO.setScale(2));
                BigDecimal instalmentBase = lastYear.max(BigDecimal.ZERO.setScale(2));
                deadlines.add(new Deadline(Kind.VAT_RETURN, secondWorkingDayAfterFirstMay(year), false, ca12Balance));
                deadlines.add(new Deadline(Kind.VAT_INSTALMENT, YearMonth.of(year, Month.JULY).atEndOfMonth(), true,
                    share(instalmentBase, JULY_SHARE)));
                deadlines.add(new Deadline(Kind.VAT_INSTALMENT, YearMonth.of(year, Month.DECEMBER).atEndOfMonth(), true,
                    share(instalmentBase, DECEMBER_SHARE)));
            }
        }
        InvoiceRepository invoiceRepo = this.invoices;
        if (invoiceRepo != null) {
            deadlines.addAll(desDeadlines(invoiceRepo, freelanceId, today, until));
        }
        return deadlines.stream().filter(deadline -> !deadline.dueOn().isBefore(today) && !deadline.dueOn().isAfter(until))
            .sorted(Comparator.comparing(Deadline::dueOn)).toList();
    }

    private List<Deadline> desDeadlines(InvoiceRepository invoiceRepo, Long freelanceId, LocalDate today, LocalDate until) {
        java.util.Map<YearMonth, BigDecimal> byMonth = new java.util.TreeMap<>();
        for (Invoice inv : invoiceRepo.findByFreelanceIdOrderByCreatedAtDesc(freelanceId)) {
            // Keep CREDITED originals so credit notes net against them rather than double-subtracting.
            if (inv.getStatus() == InvoiceStatus.DRAFT ||
                    inv.getVatTreatment() != VatTreatment.EU_REVERSE_CHARGE || inv.getIssueDate() == null) {
                continue;
            }
            YearMonth ym = YearMonth.from(inv.getIssueDate());
            LocalDate dueOn = tenthWorkingDay(ym.plusMonths(1));
            if (dueOn.isBefore(today) || dueOn.isAfter(until)) {
                continue;
            }
            BigDecimal ht = InvoiceTotals.of(inv.getLines()).excludingVat();
            BigDecimal eur = inv.getCurrency() == InvoiceCurrency.EUR || inv.getExchangeRate() == null ? ht :
                InvoiceTotals.euros(ht, inv.getExchangeRate());
            byMonth.merge(ym, inv.isCreditNote() ? eur.negate() : eur, BigDecimal::add);
        }
        List<Deadline> result = new ArrayList<>();
        for (var entry : byMonth.entrySet()) {
            if (entry.getValue().signum() > 0) {
                result.add(new Deadline(Kind.DES, tenthWorkingDay(entry.getKey().plusMonths(1)), false,
                    entry.getValue().setScale(2, RoundingMode.HALF_UP), entry.getKey(), 1));
            }
        }
        return result;
    }

    /**
     * The income-tax instalments to come: on the 15th of the next {@value #MONTHLY_SHOWN} months when monthly, else on
     * 15 February, 15 May, 15 August and 15 November of the next twelve months; their amount is the tax administration's.
     */
    static List<Deadline> instalments(LocalDate today, DeclarationFrequency frequency) {
        List<Deadline> instalments = new ArrayList<>();
        boolean quarterly = frequency == DeclarationFrequency.QUARTERLY;
        LocalDate day = today.withDayOfMonth(INSTALMENT_DAY);
        if (day.isBefore(today)) {
            day = day.plusMonths(1);
        }
        int months = quarterly ? MONTHS : MONTHLY_SHOWN;
        for (int month = 0; month < months; month++) {
            LocalDate due = day.plusMonths(month);
            if (!quarterly || due.getMonthValue() % 3 == 2) {
                instalments.add(new Deadline(Kind.INCOME_TAX_INSTALMENT, workingDayFrom(due), false, null));
            }
        }
        return instalments;
    }

    /**
     * The normal regime's returns to come, due the month after their period: the next {@value #MONTHLY_SHOWN} when
     * monthly, else those of the next twelve months; each with the VAT on the payments received in its period so far,
     * none for a period not begun.
     */
    static List<Deadline> periodReturns(LocalDate today, boolean quarterly, Integer day, List<RevenueCeilingService.Payment> payments) {
        return periodReturns(today, quarterly, day, payments, List.of());
    }

    static List<Deadline> periodReturns(LocalDate today, boolean quarterly, Integer day, List<RevenueCeilingService.Payment> payments,
                                        List<Expense> expenses) {
        int length = quarterly ? QUARTER : 1;
        YearMonth now = YearMonth.from(today);
        YearMonth period = quarterly ? YearMonth.of(now.getYear(), (now.getMonthValue() - 1) / QUARTER * QUARTER + 1).minusMonths(QUARTER) :
            now.minusMonths(1);
        List<Deadline> returns = new ArrayList<>();
        int wanted = quarterly ? MONTHS / QUARTER : MONTHLY_SHOWN;
        while (returns.size() < wanted) {
            YearMonth dueMonth = period.plusMonths(length);
            LocalDate dueOn = day == null ? dueMonth.atEndOfMonth() : workingDayFrom(dueMonth.atDay(day));
            if (!dueOn.isBefore(today)) {
                YearMonth first = period;
                BigDecimal amount = null;
                if (!period.isAfter(now)) {
                    BigDecimal collected = payments.stream()
                        .filter(payment -> !YearMonth.from(payment.on()).isBefore(first) &&
                            YearMonth.from(payment.on()).isBefore(first.plusMonths(length)))
                        .map(RevenueCeilingService.Payment::vat).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
                    BigDecimal deductible = expenses.stream()
                        .filter(expense -> expense.getSpentOn() != null &&
                            !YearMonth.from(expense.getSpentOn()).isBefore(first) &&
                            YearMonth.from(expense.getSpentOn()).isBefore(first.plusMonths(length)))
                        .map(TaxCalendarService::recoverableVat).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
                    amount = collected.subtract(deductible).max(BigDecimal.ZERO.setScale(2));
                }
                returns.add(new Deadline(Kind.VAT_PERIOD_RETURN, dueOn, day == null, amount, period, length));
            }
            period = period.plusMonths(length);
        }
        return returns;
    }

    /**
     * The day of the month a CA3 is due, from impots.gouv.fr: in Paris (75), Hauts-de-Seine (92), Seine-Saint-Denis (93)
     * and Val-de-Marne (94), an individual business the 15th (operator's name A to H) or 17th (I to Z), a company other
     * than an SA the 19th (SIREN 00 to 68), 20th (69 to 78) or 21st (79 to 99); elsewhere an individual business the 16th
     * (A to H) or 19th (I to Z), a company the 21st. Null when the place, the name or the SIREN it needs is unknown.
     */
    static Integer returnDay(BillingIdentity billing, String lastName) {
        LegalForm form = billing.getLegalForm();
        Matcher postcode = POSTCODE.matcher(billing.getAddress() == null ? "" : billing.getAddress());
        if (form == null || !postcode.find()) {
            return null;
        }
        boolean innerParis = INNER_PARIS.contains(postcode.group(1).substring(0, 2));
        if (form.isIndividual()) {
            String name = lastName == null ? "" : Normalizer.normalize(lastName.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toUpperCase(Locale.ROOT);
            if (name.isEmpty() || name.charAt(0) < 'A' || name.charAt(0) > 'Z') {
                return null;
            }
            boolean firstHalf = name.charAt(0) <= 'H';
            return innerParis ? (firstHalf ? 15 : 17) : (firstHalf ? 16 : 19);
        }
        if (!form.isCompany()) {
            return null;
        }
        if (!innerParis) {
            return 21;
        }
        String siren = billing.getSiret() == null ? "" : billing.getSiret().replaceAll("\\D", "");
        if (siren.length() < 2) {
            return null;
        }
        int prefix = Integer.parseInt(siren.substring(0, 2));
        return prefix <= 68 ? 19 : prefix <= 78 ? 20 : 21;
    }

    private static BigDecimal netVat(List<RevenueCeilingService.Payment> payments, List<Expense> expenses, int year) {
        BigDecimal collected = payments.stream().filter(payment -> payment.on().getYear() == year)
            .map(RevenueCeilingService.Payment::vat).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        BigDecimal deductible = expenses.stream().filter(expense -> expense.getSpentOn() != null && expense.getSpentOn().getYear() == year)
            .map(TaxCalendarService::recoverableVat).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        return collected.subtract(deductible);
    }

    private static BigDecimal recoverableVat(Expense expense) {
        if (expense.getVat() == null || expense.getVat().signum() <= 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        BigDecimal cap = expense.getAmount() == null ? expense.getVat() : expense.getAmount();
        return expense.getVat().min(cap).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal share(BigDecimal amount, BigDecimal share) {
        return amount.multiply(share).setScale(2, RoundingMode.HALF_UP);
    }

    /** The day itself when it is a working day, else the next one. */
    static LocalDate workingDayFrom(LocalDate day) {
        LocalDate date = day;
        while (!working(date)) {
            date = date.plusDays(1);
        }
        return date;
    }

    /** The second working day after 1 May (the annual VAT return of the simplified regime). */
    static LocalDate secondWorkingDayAfterFirstMay(int year) {
        LocalDate date = LocalDate.of(year, Month.MAY, 1);
        int found = 0;
        while (found < 2) {
            date = date.plusDays(1);
            if (working(date)) {
                found++;
            }
        }
        return date;
    }

    /** The 10th French working day of the given month (DES deadline on douane.gouv.fr). */
    public static LocalDate tenthWorkingDay(YearMonth month) {
        LocalDate date = month.atDay(1);
        int found = 0;
        while (found < 10) {
            if (working(date)) {
                found++;
                if (found == 10) {
                    return date;
                }
            }
            date = date.plusDays(1);
        }
        return date;
    }

    private static boolean working(LocalDate date) {
        return !FrenchPublicHolidays.isWeekend(date) && !FrenchPublicHolidays.of(date.getYear()).containsKey(date);
    }
}
