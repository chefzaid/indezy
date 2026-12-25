package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.repository.FreelanceRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TaxCalendarServiceTest {

    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final RevenueCeilingService revenue = mock(RevenueCeilingService.class);
    private final TaxCalendarService calendar = new TaxCalendarService(freelances, revenue,
        Clock.fixed(Instant.parse("2026-11-23T10:00:00Z"), ZoneOffset.UTC));
    private final BillingIdentity billing = new BillingIdentity();

    TaxCalendarServiceTest() {
        Freelance freelance = new Freelance();
        freelance.setBilling(billing);
        when(freelances.findById(7L)).thenReturn(Optional.of(freelance));
        when(revenue.payments(7L)).thenReturn(List.of(
            new RevenueCeilingService.Payment(LocalDate.of(2026, 3, 2), new BigDecimal("10000.00"), new BigDecimal("2000.00")),
            new RevenueCeilingService.Payment(LocalDate.of(2026, 9, 1), new BigDecimal("5000.00"), new BigDecimal("1000.00"))));
    }

    @Test
    void listsTheCfeAndTheSimplifiedVatCalendarWithTheInstalmentsEstimated() {
        billing.setVatExempt(false);

        List<TaxCalendarService.Deadline> deadlines = calendar.upcoming(7L);

        assertThat(deadlines).extracting(TaxCalendarService.Deadline::kind, TaxCalendarService.Deadline::dueOn).containsExactly(
            org.assertj.core.groups.Tuple.tuple(TaxCalendarService.Kind.CFE, LocalDate.of(2026, 12, 15)),
            org.assertj.core.groups.Tuple.tuple(TaxCalendarService.Kind.VAT_INSTALMENT, LocalDate.of(2026, 12, 31)),
            org.assertj.core.groups.Tuple.tuple(TaxCalendarService.Kind.VAT_RETURN, LocalDate.of(2027, 5, 4)),
            org.assertj.core.groups.Tuple.tuple(TaxCalendarService.Kind.VAT_INSTALMENT, LocalDate.of(2027, 7, 31)));
        // 2027's instalments come from 2026's 3 000 € of VAT received; December 2026's from 2025's, none.
        assertThat(deadlines.get(1).amount()).isEqualByComparingTo("0");
        assertThat(deadlines.get(2).amount()).isEqualByComparingTo("3000");
        assertThat(deadlines.get(3).amount()).isEqualByComparingTo("1650");
        assertThat(deadlines.get(3).monthOnly()).isTrue();
    }

    @Test
    void keepsTheCfeAloneUnderTheVatFranchiseAndMovesDaysOffToTheNextWorkingDay() {
        assertThat(calendar.upcoming(7L)).extracting(TaxCalendarService.Deadline::kind).containsExactly(TaxCalendarService.Kind.CFE);
        billing.setLegalForm(dev.swirlit.indezy.model.enums.LegalForm.PORTAGE);
        assertThat(calendar.upcoming(7L)).isEmpty();
        // 15 December 2029 is a Saturday; 1 May 2027 a Saturday, so the 3rd (Monday) and the 4th.
        assertThat(TaxCalendarService.workingDayFrom(LocalDate.of(2029, 12, 15))).isEqualTo(LocalDate.of(2029, 12, 17));
        assertThat(TaxCalendarService.secondWorkingDayAfterFirstMay(2027)).isEqualTo(LocalDate.of(2027, 5, 4));
        // 2026: 1 May a Friday; Monday 4 and Tuesday 5 May.
        assertThat(TaxCalendarService.secondWorkingDayAfterFirstMay(2026)).isEqualTo(LocalDate.of(2026, 5, 5));
    }

    @Test
    void listsTheIncomeTaxInstalmentsOfAMicroEntrepriseUnlessPaidWithTheContributions() {
        billing.setLegalForm(dev.swirlit.indezy.model.enums.LegalForm.MICRO_ENTREPRISE);
        assertThat(calendar.upcoming(7L)).filteredOn(deadline -> deadline.kind() == TaxCalendarService.Kind.INCOME_TAX_INSTALMENT)
            .extracting(TaxCalendarService.Deadline::dueOn)
            .containsExactly(LocalDate.of(2026, 12, 15), LocalDate.of(2027, 1, 15), LocalDate.of(2027, 2, 15));
        billing.setIncomeTaxFrequency(dev.swirlit.indezy.model.enums.DeclarationFrequency.QUARTERLY);
        assertThat(calendar.upcoming(7L)).filteredOn(deadline -> deadline.kind() == TaxCalendarService.Kind.INCOME_TAX_INSTALMENT)
            .extracting(TaxCalendarService.Deadline::dueOn)
            .containsExactly(LocalDate.of(2027, 2, 15), LocalDate.of(2027, 5, 15), LocalDate.of(2027, 8, 15), LocalDate.of(2027, 11, 15));
        billing.setIncomeTaxDischarge(true);
        assertThat(calendar.upcoming(7L)).noneMatch(deadline -> deadline.kind() == TaxCalendarService.Kind.INCOME_TAX_INSTALMENT);
    }

    @Test
    void listsTheNormalRegimesMonthlyReturnsOnTheDayOfTheBusinessesPlaceAndName() {
        billing.setVatExempt(false);
        billing.setVatRegime(dev.swirlit.indezy.model.enums.VatRegime.NORMAL_MONTHLY);
        billing.setLegalForm(dev.swirlit.indezy.model.enums.LegalForm.EI);
        billing.setAddress("3 rue de Rivoli, 75004 Paris");
        freelances.findById(7L).orElseThrow().setLastName("Zola");

        List<TaxCalendarService.Deadline> returns = calendar.upcoming(7L).stream()
            .filter(deadline -> deadline.kind() == TaxCalendarService.Kind.VAT_PERIOD_RETURN).toList();

        // October's was due on 17 November; 17 January 2027 is a Sunday.
        assertThat(returns).extracting(TaxCalendarService.Deadline::dueOn)
            .containsExactly(LocalDate.of(2026, 12, 17), LocalDate.of(2027, 1, 18), LocalDate.of(2027, 2, 17));
        assertThat(returns.get(0).covers()).isEqualTo(java.time.YearMonth.of(2026, 11));
        assertThat(returns.get(0).amount()).isEqualByComparingTo("0");
        assertThat(returns.get(1).amount()).isNull();
        assertThat(calendar.upcoming(7L)).extracting(TaxCalendarService.Deadline::kind)
            .doesNotContain(TaxCalendarService.Kind.VAT_RETURN, TaxCalendarService.Kind.VAT_INSTALMENT);
    }

    @Test
    void listsTheQuarterlyReturnsOfACompanyAndOnlyTheirMonthWhenThePlaceIsUnknown() {
        billing.setVatExempt(false);
        billing.setVatRegime(dev.swirlit.indezy.model.enums.VatRegime.NORMAL_QUARTERLY);
        billing.setLegalForm(dev.swirlit.indezy.model.enums.LegalForm.SASU);
        billing.setAddress("10 quai Saint-Antoine 69002 Lyon");

        List<TaxCalendarService.Deadline> returns = calendar.upcoming(7L).stream()
            .filter(deadline -> deadline.kind() == TaxCalendarService.Kind.VAT_PERIOD_RETURN).toList();
        assertThat(returns).extracting(TaxCalendarService.Deadline::dueOn).containsExactly(LocalDate.of(2027, 1, 21),
            LocalDate.of(2027, 4, 21), LocalDate.of(2027, 7, 21), LocalDate.of(2027, 10, 21));
        assertThat(returns.get(0).months()).isEqualTo(3);
        assertThat(returns.get(0).covers()).isEqualTo(java.time.YearMonth.of(2026, 10));

        billing.setAddress(null);
        TaxCalendarService.Deadline unknown = calendar.upcoming(7L).stream()
            .filter(deadline -> deadline.kind() == TaxCalendarService.Kind.VAT_PERIOD_RETURN).findFirst().orElseThrow();
        assertThat(unknown.monthOnly()).isTrue();
        assertThat(unknown.dueOn()).isEqualTo(LocalDate.of(2027, 1, 31));
    }

    @Test
    void readsTheReturnsDayFromThePlaceTheFormAndTheNameOrSiren() {
        BillingIdentity identity = new BillingIdentity();
        identity.setLegalForm(dev.swirlit.indezy.model.enums.LegalForm.MICRO_ENTREPRISE);
        identity.setAddress("Bobigny 93000");
        assertThat(TaxCalendarService.returnDay(identity, "Évrard")).isEqualTo(15);
        assertThat(TaxCalendarService.returnDay(identity, "  ")).isNull();
        identity.setAddress("Rennes 35000");
        assertThat(TaxCalendarService.returnDay(identity, "Hugo")).isEqualTo(16);
        assertThat(TaxCalendarService.returnDay(identity, "Martin")).isEqualTo(19);
        identity.setLegalForm(dev.swirlit.indezy.model.enums.LegalForm.EURL);
        identity.setAddress("Nanterre 92000");
        identity.setSiret("123 456 789 00012");
        assertThat(TaxCalendarService.returnDay(identity, null)).isEqualTo(19);
        identity.setSiret("70000000000012");
        assertThat(TaxCalendarService.returnDay(identity, null)).isEqualTo(20);
        identity.setSiret("80000000000012");
        assertThat(TaxCalendarService.returnDay(identity, null)).isEqualTo(21);
        identity.setSiret(null);
        assertThat(TaxCalendarService.returnDay(identity, null)).isNull();
        identity.setLegalForm(dev.swirlit.indezy.model.enums.LegalForm.OTHER);
        assertThat(TaxCalendarService.returnDay(identity, "Martin")).isNull();
    }

    @Test
    void deductsExpenseVatAndPreviousYearInstalmentsFromCa12Return() {
        billing.setVatExempt(false);
        dev.swirlit.indezy.repository.ExpenseRepository expenseRepo = mock(dev.swirlit.indezy.repository.ExpenseRepository.class);
        dev.swirlit.indezy.model.Expense laptop = new dev.swirlit.indezy.model.Expense();
        laptop.setSpentOn(LocalDate.of(2026, 4, 10));
        laptop.setAmount(new BigDecimal("1200.00"));
        laptop.setVat(new BigDecimal("200.00"));
        when(expenseRepo.findByFreelanceIdOrderBySpentOnDescIdDesc(7L)).thenReturn(List.of(laptop));
        when(revenue.payments(7L)).thenReturn(List.of(
            new RevenueCeilingService.Payment(LocalDate.of(2025, 6, 1), new BigDecimal("5000.00"), new BigDecimal("1000.00")),
            new RevenueCeilingService.Payment(LocalDate.of(2026, 3, 2), new BigDecimal("10000.00"), new BigDecimal("2000.00")),
            new RevenueCeilingService.Payment(LocalDate.of(2026, 9, 1), new BigDecimal("5000.00"), new BigDecimal("1000.00"))));
        calendar.setExpenses(expenseRepo);

        List<TaxCalendarService.Deadline> deadlines = calendar.upcoming(7L);
        TaxCalendarService.Deadline ca12 = deadlines.stream()
            .filter(d -> d.kind() == TaxCalendarService.Kind.VAT_RETURN).findFirst().orElseThrow();
        // 2026 net VAT = 3000 - 200 = 2800; 2026 instalments paid (55% + 40% of 2025's 1000) = 950; balance = 1850.
        assertThat(ca12.amount()).isEqualByComparingTo("1850.00");
    }

    @Test
    void desDeadlinesNetCreditedOriginalsWithoutDoubleSubtraction() {
        dev.swirlit.indezy.repository.InvoiceRepository invoiceRepo = mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        dev.swirlit.indezy.model.Invoice kept = new dev.swirlit.indezy.model.Invoice();
        kept.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        kept.setVatTreatment(dev.swirlit.indezy.model.enums.VatTreatment.EU_REVERSE_CHARGE);
        kept.setIssueDate(LocalDate.of(2026, 11, 5));
        kept.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Mission", BigDecimal.ONE, new BigDecimal("6000"), BigDecimal.ZERO)));

        dev.swirlit.indezy.model.Invoice credited = new dev.swirlit.indezy.model.Invoice();
        credited.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.CREDITED);
        credited.setVatTreatment(dev.swirlit.indezy.model.enums.VatTreatment.EU_REVERSE_CHARGE);
        credited.setIssueDate(LocalDate.of(2026, 11, 10));
        credited.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Cancelled", BigDecimal.ONE, new BigDecimal("6000"), BigDecimal.ZERO)));

        dev.swirlit.indezy.model.Invoice note = new dev.swirlit.indezy.model.Invoice();
        note.setKind(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE);
        note.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        note.setVatTreatment(dev.swirlit.indezy.model.enums.VatTreatment.EU_REVERSE_CHARGE);
        note.setIssueDate(LocalDate.of(2026, 11, 12));
        note.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Cancelled", BigDecimal.ONE, new BigDecimal("6000"), BigDecimal.ZERO)));

        when(invoiceRepo.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of(kept, credited, note));
        calendar.setInvoices(invoiceRepo);

        List<TaxCalendarService.Deadline> des = calendar.upcoming(7L).stream()
            .filter(d -> d.kind() == TaxCalendarService.Kind.DES).toList();
        assertThat(des).singleElement().satisfies(d -> assertThat(d.amount()).isEqualByComparingTo("6000.00"));
    }

    @Test
    void omitsVatAndCfeForPortageAndCoversPeriodExpenseDeductionAndDesForeignCurrency() {
        // Portage employee owes neither CFE nor VAT returns even if vatExempt flag is false
        billing.setLegalForm(dev.swirlit.indezy.model.enums.LegalForm.PORTAGE);
        billing.setVatExempt(false);
        billing.setVatRegime(dev.swirlit.indezy.model.enums.VatRegime.NORMAL_MONTHLY);
        assertThat(calendar.upcoming(7L)).isEmpty();

        // Normal regime periodReturns deducts recoverable expense VAT (capped at amount, ignoring non-positive/null VAT)
        dev.swirlit.indezy.model.Expense validExp = new dev.swirlit.indezy.model.Expense();
        validExp.setSpentOn(LocalDate.of(2026, 10, 15));
        validExp.setAmount(new BigDecimal("120.00"));
        validExp.setVat(new BigDecimal("20.00"));
        dev.swirlit.indezy.model.Expense nullVat = new dev.swirlit.indezy.model.Expense();
        nullVat.setSpentOn(LocalDate.of(2026, 10, 16));
        nullVat.setAmount(new BigDecimal("50.00"));
        dev.swirlit.indezy.model.Expense nullDate = new dev.swirlit.indezy.model.Expense();
        nullDate.setVat(new BigDecimal("10.00"));

        List<TaxCalendarService.Deadline> periodDeadlines = TaxCalendarService.periodReturns(
            LocalDate.of(2026, 11, 5), false, 19,
            List.of(new RevenueCeilingService.Payment(LocalDate.of(2026, 10, 10), new BigDecimal("1000"), new BigDecimal("200"))),
            List.of(validExp, nullVat, nullDate));
        assertThat(periodDeadlines.getFirst().amount()).isEqualByComparingTo("180.00");

        // returnDay edge cases: null form, null address, non-letter name, short siren, outer-Paris company
        BillingIdentity id = new BillingIdentity();
        assertThat(TaxCalendarService.returnDay(id, "Martin")).isNull();
        id.setLegalForm(dev.swirlit.indezy.model.enums.LegalForm.EI);
        id.setAddress("75001 Paris");
        assertThat(TaxCalendarService.returnDay(id, "123")).isNull();
        id.setLegalForm(dev.swirlit.indezy.model.enums.LegalForm.SASU);
        id.setAddress("69002 Lyon");
        assertThat(TaxCalendarService.returnDay(id, null)).isEqualTo(21);
        id.setAddress("75001 Paris");
        id.setSiret("1");
        assertThat(TaxCalendarService.returnDay(id, null)).isNull();

        // DES ignores draft/null-issueDate/out-of-window invoices and converts USD invoices using exchangeRate
        dev.swirlit.indezy.repository.InvoiceRepository invoiceRepo = mock(dev.swirlit.indezy.repository.InvoiceRepository.class);
        dev.swirlit.indezy.model.Invoice usdEu = new dev.swirlit.indezy.model.Invoice();
        usdEu.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        usdEu.setVatTreatment(dev.swirlit.indezy.model.enums.VatTreatment.EU_REVERSE_CHARGE);
        usdEu.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        usdEu.setExchangeRate(new BigDecimal("0.90"));
        usdEu.setIssueDate(LocalDate.of(2026, 11, 10));
        usdEu.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Audit", BigDecimal.ONE, new BigDecimal("1000"), BigDecimal.ZERO)));
        dev.swirlit.indezy.model.Invoice draftEu = new dev.swirlit.indezy.model.Invoice();
        draftEu.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.DRAFT);
        dev.swirlit.indezy.model.Invoice oldEu = new dev.swirlit.indezy.model.Invoice();
        oldEu.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        oldEu.setVatTreatment(dev.swirlit.indezy.model.enums.VatTreatment.EU_REVERSE_CHARGE);
        oldEu.setIssueDate(LocalDate.of(2024, 1, 10));
        when(invoiceRepo.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(List.of(usdEu, draftEu, oldEu));
        calendar.setInvoices(invoiceRepo);
        List<TaxCalendarService.Deadline> des = calendar.upcoming(7L).stream()
            .filter(d -> d.kind() == TaxCalendarService.Kind.DES).toList();
        assertThat(des).singleElement().satisfies(d -> assertThat(d.amount()).isEqualByComparingTo("900.00"));
    }
}
