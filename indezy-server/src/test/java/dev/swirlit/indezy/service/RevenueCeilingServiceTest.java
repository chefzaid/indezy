package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.LegalForm;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RevenueCeilingServiceTest {

    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final RevenueCeilingService service = new RevenueCeilingService(invoices, freelances,
        Clock.fixed(Instant.parse("2026-11-23T10:00:00Z"), ZoneOffset.UTC));
    private final List<Invoice> all = new ArrayList<>();
    private long ids = 1;

    private void workspace(LegalForm form, Boolean exempt) {
        Freelance freelance = new Freelance();
        BillingIdentity billing = new BillingIdentity();
        billing.setLegalForm(form);
        billing.setVatExempt(exempt);
        freelance.setBilling(billing);
        when(freelances.findById(7L)).thenReturn(Optional.of(freelance));
        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(7L)).thenReturn(all);
    }

    private Invoice invoice(String amount, InvoiceStatus status, LocalDate paidOn) {
        Invoice invoice = new Invoice();
        invoice.setId(ids++);
        invoice.setNumber("F-" + invoice.getId());
        invoice.setStatus(status);
        invoice.setIssueDate(paidOn == null ? LocalDate.of(2026, 11, 1) : paidOn.minusDays(30));
        invoice.setPaidOn(paidOn);
        InvoiceLine line = new InvoiceLine();
        line.setDescription("Prestation");
        line.setQuantity(BigDecimal.ONE);
        line.setUnitPrice(new BigDecimal(amount));
        line.setVatRate(BigDecimal.ZERO);
        invoice.setLines(List.of(line));
        all.add(invoice);
        return invoice;
    }

    @Test
    void measuresTheRevenueReceivedAgainstTheCeilingsAndSaysWhenTheFranchiseEnds() {
        workspace(LegalForm.MICRO_ENTREPRISE, null);
        invoice("20000", InvoiceStatus.PAID, LocalDate.of(2026, 3, 10));
        Invoice credited = invoice("15000", InvoiceStatus.PAID, LocalDate.of(2026, 6, 15));
        Invoice note = invoice("1000", InvoiceStatus.ISSUED, null);
        note.setKind(InvoiceKind.CREDIT_NOTE);
        note.setCreditedInvoiceId(credited.getId());
        note.setIssueDate(LocalDate.of(2026, 6, 1));
        invoice("8000", InvoiceStatus.PAID, LocalDate.of(2026, 9, 30));
        invoice("5000", InvoiceStatus.ISSUED, null);
        invoice("30000", InvoiceStatus.PAID, LocalDate.of(2025, 12, 20));

        RevenueCeilingService.Ceilings ceilings = service.ceilings(7L, null);

        assertThat(ceilings.year()).isEqualTo(2026);
        assertThat(ceilings.received()).isEqualByComparingTo("42000");
        assertThat(ceilings.receivedLastYear()).isEqualByComparingTo("30000");
        assertThat(ceilings.outstanding()).isEqualByComparingTo("5000");
        assertThat(ceilings.micro().limit()).isEqualByComparingTo("83600");
        assertThat(ceilings.micro().percent()).isEqualTo(50);
        assertThat(ceilings.micro().level()).isEqualTo(RevenueCeilingService.Level.UNDER);
        // 34 000 by June, 42 000 on 30 September: past the 41 250 threshold that day.
        assertThat(ceilings.vat().level()).isEqualTo(RevenueCeilingService.Level.ENDS);
        assertThat(ceilings.vat().endsOn()).isEqualTo(LocalDate.of(2026, 9, 30));
    }

    @Test
    void endsTheFranchiseOnTheFirstOfJanuaryAfterTheBaseThresholdAndTheRegimeAfterTwoYearsOver() {
        assertThat(RevenueCeilingService.micro(2026, new BigDecimal("90000"), new BigDecimal("80000")))
            .extracting(RevenueCeilingService.Ceiling::level, RevenueCeilingService.Ceiling::endsOn)
            .containsExactly(RevenueCeilingService.Level.ENDS, LocalDate.of(2027, 1, 1));
        assertThat(RevenueCeilingService.micro(2026, new BigDecimal("90000"), new BigDecimal("70000")).level())
            .isEqualTo(RevenueCeilingService.Level.OVER);
        assertThat(RevenueCeilingService.micro(2026, new BigDecimal("70000"), BigDecimal.ZERO).level())
            .isEqualTo(RevenueCeilingService.Level.NEAR);

        workspace(LegalForm.EI, true);
        invoice("39000", InvoiceStatus.PAID, LocalDate.of(2026, 5, 4));
        RevenueCeilingService.Ceilings ceilings = service.ceilings(7L, 2026);
        assertThat(ceilings.micro()).isNull();
        assertThat(ceilings.vat().endsOn()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(service.ceilings(7L, 2027).vat().endsOn()).isEqualTo(LocalDate.of(2027, 1, 1));
    }

    @Test
    void leavesOutTheFranchiseWhenChargingVat() {
        workspace(LegalForm.SASU, false);
        assertThat(service.ceilings(7L, 2026)).extracting(RevenueCeilingService.Ceilings::micro, RevenueCeilingService.Ceilings::vat)
            .containsExactly(null, null);
    }

    @Test
    void countsPartiallyPaidIssuedInvoicesInCashReceivedAndReducesOutstanding() {
        workspace(LegalForm.MICRO_ENTREPRISE, false);
        // 10,000 HT + 20% VAT = 12,000 TTC; client paid 6,000 TTC (5,000 HT + 1,000 VAT) on 2026-06-10.
        Invoice partial = invoice("10000", InvoiceStatus.ISSUED, LocalDate.of(2026, 6, 10));
        partial.getLines().getFirst().setVatRate(new BigDecimal("20"));
        partial.setPaidAmount(new BigDecimal("6000.00"));

        RevenueCeilingService.Ceilings ceilings = service.ceilings(7L, 2026);
        assertThat(ceilings.received()).isEqualByComparingTo("5000.00");
        assertThat(ceilings.outstanding()).isEqualByComparingTo("5000.00");

        List<RevenueCeilingService.Payment> payments = service.payments(7L);
        assertThat(payments).hasSize(1);
        assertThat(payments.getFirst().on()).isEqualTo(LocalDate.of(2026, 6, 10));
        assertThat(payments.getFirst().amount()).isEqualByComparingTo("5000.00");
        assertThat(payments.getFirst().vat()).isEqualByComparingTo("1000.00");
    }

    @Test
    void handlesMissingBillingZeroNetPartialsForeignCurrencyCreditOveragesAndVatNearUnderLevels() {
        // Missing freelance -> null form, vatExempt defaults to true, UNDER level
        when(freelances.findById(99L)).thenReturn(Optional.empty());
        when(invoices.findByFreelanceIdOrderByCreatedAtDesc(99L)).thenReturn(List.of());
        RevenueCeilingService.Ceilings empty = service.ceilings(99L, 2026);
        assertThat(empty.legalForm()).isNull();
        assertThat(empty.vatExempt()).isTrue();
        assertThat(empty.vat().level()).isEqualTo(RevenueCeilingService.Level.UNDER);

        // NEAR VAT level (>= 80% of 37,500 = 30,000) + credit notes filtering + partial payment edge cases
        workspace(LegalForm.MICRO_ENTREPRISE, true);
        // 1) Paid invoice in 2026 bringing revenue into VAT NEAR band (31,000)
        invoice("31000", InvoiceStatus.PAID, LocalDate.of(2026, 2, 10));
        // 2) Draft credit note (no number) and orphan credit note (null creditedInvoiceId) -> ignored
        Invoice draftCredit = invoice("500", InvoiceStatus.DRAFT, null);
        draftCredit.setKind(InvoiceKind.CREDIT_NOTE);
        draftCredit.setNumber(null);
        Invoice orphanCredit = invoice("500", InvoiceStatus.ISSUED, null);
        orphanCredit.setKind(InvoiceKind.CREDIT_NOTE);
        orphanCredit.setCreditedInvoiceId(null);
        // 3) Fully over-credited PAID invoice -> net floored to 0, excluded from payments
        Invoice overCredited = invoice("1000", InvoiceStatus.PAID, LocalDate.of(2026, 3, 1));
        Invoice bigNote = invoice("1500", InvoiceStatus.ISSUED, null);
        bigNote.setKind(InvoiceKind.CREDIT_NOTE);
        bigNote.setCreditedInvoiceId(overCredited.getId());
        bigNote.setIssueDate(null);
        // 4) ISSUED partially paid VAT-exempt invoice in foreign currency WITH exchangeRate
        Invoice fxPartial = invoice("1000", InvoiceStatus.ISSUED, LocalDate.of(2026, 4, 1));
        fxPartial.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        fxPartial.setExchangeRate(new BigDecimal("0.90"));
        fxPartial.setPaidAmount(new BigDecimal("500"));
        // 5) ISSUED partially paid foreign currency WITHOUT exchangeRate, and fully credited (netTtc <= 0)
        Invoice zeroNetPartial = invoice("1000", InvoiceStatus.ISSUED, LocalDate.of(2026, 4, 2));
        zeroNetPartial.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        zeroNetPartial.setExchangeRate(null);
        zeroNetPartial.setPaidAmount(new BigDecimal("200"));
        Invoice fullNote = invoice("1000", InvoiceStatus.ISSUED, null);
        fullNote.setKind(InvoiceKind.CREDIT_NOTE);
        fullNote.setCreditedInvoiceId(zeroNetPartial.getId());
        // 6) ISSUED with paidOn != null but paidAmount == 0 -> excluded
        Invoice zeroPaid = invoice("500", InvoiceStatus.ISSUED, LocalDate.of(2026, 4, 3));
        zeroPaid.setPaidAmount(BigDecimal.ZERO);
        // 7) Payment from previous year inside vat() loop
        invoice("5000", InvoiceStatus.PAID, LocalDate.of(2025, 11, 1));

        RevenueCeilingService.Ceilings c = service.ceilings(7L, 2026);
        assertThat(c.vat().level()).isEqualTo(RevenueCeilingService.Level.NEAR);
        assertThat(c.received()).isEqualByComparingTo("31450.00");
        assertThat(new RevenueCeilingService.Payment(LocalDate.of(2026, 1, 1), BigDecimal.TEN).vat())
            .isEqualByComparingTo("0.00");

        // Cover ISSUED invoice with paidAmount == null, partially paid WITH VAT (netVat > 0), and by-date credit-note filtering
        Invoice nullPaidAmt = invoice("600", InvoiceStatus.ISSUED, LocalDate.of(2026, 5, 1));
        nullPaidAmt.setPaidAmount(null);
        Invoice vatPartial = invoice("1000", InvoiceStatus.ISSUED, LocalDate.of(2026, 5, 2));
        vatPartial.getLines().getFirst().setVatRate(new BigDecimal("20.00"));
        vatPartial.setPaidAmount(new BigDecimal("600"));
        Invoice postNote = invoice("200", InvoiceStatus.ISSUED, null);
        postNote.setKind(InvoiceKind.CREDIT_NOTE);
        postNote.setCreditedInvoiceId(vatPartial.getId());
        postNote.setIssueDate(LocalDate.of(2026, 6, 1));
        RevenueCeilingService.Ceilings c2 = service.ceilings(7L, 2026);
        assertThat(c2.received()).isGreaterThan(c.received());

        // DRAFT invoice with paidOn != null ignored; ISSUED with negative paidAmount -> 0; PAID with 0 HT & positive VAT kept
        Invoice draftWithPaidOn = invoice("500", InvoiceStatus.DRAFT, LocalDate.of(2026, 5, 3));
        draftWithPaidOn.setPaidAmount(new BigDecimal("500"));
        Invoice negPartial = invoice("500", InvoiceStatus.ISSUED, LocalDate.of(2026, 5, 4));
        negPartial.setPaidAmount(new BigDecimal("-10"));
        Invoice vatOnlyPaid = invoice("1000", InvoiceStatus.PAID, LocalDate.of(2026, 5, 5));
        vatOnlyPaid.getLines().getFirst().setVatRate(new BigDecimal("20"));
        Invoice htCreditNote = invoice("1000", InvoiceStatus.ISSUED, null);
        htCreditNote.setKind(InvoiceKind.CREDIT_NOTE);
        htCreditNote.setCreditedInvoiceId(vatOnlyPaid.getId());
        htCreditNote.getLines().getFirst().setVatRate(BigDecimal.ZERO);
        assertThat(service.payments(7L)).anyMatch(p -> p.amount().signum() == 0 && p.vat().signum() > 0);

        // Non-zero-net foreign currency partially paid invoice WITHOUT exchangeRate hits paidEur fallback
        Invoice fxNoRatePartial = invoice("1000", InvoiceStatus.ISSUED, LocalDate.of(2026, 5, 6));
        fxNoRatePartial.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        fxNoRatePartial.setExchangeRate(null);
        fxNoRatePartial.setPaidAmount(new BigDecimal("400"));
        assertThat(service.payments(7L)).anyMatch(p -> p.on().equals(LocalDate.of(2026, 5, 6)) && p.amount().compareTo(new BigDecimal("400")) == 0);
    }
}
