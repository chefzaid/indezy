package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.VatTreatment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BankReconciliationServiceTest {

    @Mock
    private InvoiceService invoices;

    private InvoiceDtos.Invoice inv(long id, String number, String client, LocalDate issue, InvoiceCurrency cur,
                                    BigDecimal total, BigDecimal remaining) {
        return new InvoiceDtos.Invoice(id, InvoiceKind.INVOICE, number, InvoiceStatus.ISSUED, false, null, null, null, null,
            1L, client, null, null, null, issue, null, null, null, DocumentLanguage.FR, null, List.of(),
            total, BigDecimal.ZERO, total, null, null, null, cur, cur == InvoiceCurrency.EUR ? null : new BigDecimal("0.90"),
            total, cur == InvoiceCurrency.EUR ? total : new BigDecimal("900.00"), null, 0L, null, null, remaining,
            VatTreatment.STANDARD_FR);
    }

    @Test
    void matchesEurAndForeignInvoicesByNumberClientAmountAndSkipsAmbiguousOrEarlyCredits() {
        BankReconciliationService service = new BankReconciliationService(invoices);

        InvoiceDtos.Invoice fxByNum = inv(1L, "F2026-0001", "Swiss Corp", LocalDate.of(2026, 5, 1),
            InvoiceCurrency.CHF, new BigDecimal("1000.00"), new BigDecimal("1000.00"));
        InvoiceDtos.Invoice fxByClient = inv(2L, "F2026-0002", "SAS Acme Studio", LocalDate.of(2026, 5, 1),
            InvoiceCurrency.USD, new BigDecimal("1000.00"), null);
        InvoiceDtos.Invoice eurByAmt = inv(3L, "F2026-0003", "   ", LocalDate.of(2026, 5, 1),
            InvoiceCurrency.EUR, new BigDecimal("1200.00"), new BigDecimal("1200.00"));
        InvoiceDtos.Invoice fxTotalInEur = new InvoiceDtos.Invoice(
            4L, InvoiceKind.INVOICE, "F2026-0004", InvoiceStatus.ISSUED, false, null, null, null, null,
            1L, "London Ltd", null, null, null, null, null, null, null, DocumentLanguage.EN, null, List.of(),
            new BigDecimal("500.00"), BigDecimal.ZERO, new BigDecimal("500.00"), null, null, null,
            InvoiceCurrency.GBP, null, new BigDecimal("580.00"), new BigDecimal("580.00"), null, 0L,
            null, null, null, VatTreatment.NON_EU_EXPORT);
        InvoiceDtos.Invoice nullTotal = inv(5L, "F2026-0005", "Zero", LocalDate.of(2026, 5, 1),
            InvoiceCurrency.EUR, null, null);
        InvoiceDtos.Invoice creditNote = new InvoiceDtos.Invoice(
            6L, InvoiceKind.CREDIT_NOTE, "A2026-0001", InvoiceStatus.ISSUED, false, null, null, null, null,
            1L, "Ignored", null, null, null, LocalDate.of(2026, 5, 1), null, null, null, DocumentLanguage.FR, null, List.of(),
            BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, null, null, null, InvoiceCurrency.EUR, null,
            BigDecimal.TEN, BigDecimal.TEN, null, 0L, null, null, BigDecimal.TEN, VatTreatment.STANDARD_FR);

        when(invoices.list(1L)).thenReturn(List.of(fxByNum, fxByClient, eurByAmt, fxTotalInEur, nullTotal, creditNote));

        String csv = String.join("\n",
            "Date;Libellé;Montant",
            "15/05/2026;VIR SEPA F2026-0001 SWISS;885,00",   // within 3%/25 EUR FX tolerance by NUMBER (expected 900)
            "16/05/2026;VIREMENT ACME STUDIO;895,00",        // within 1.5% FX tolerance by CLIENT (expected 900)
            "17/05/2026;VIREMENT INCONNU;1200,00",           // unique EUR AMOUNT match
            "18/05/2026;LONDON WIRE;580,00",                 // totalInEuros fallback (no exchangeRate)
            "01/04/2026;EARLY VIR F2026-0001;900,00",        // before issueDate -> unmatched
            "19/05/2026;UNMATCHED WIRE;777,00"               // no invoice matches
        );

        List<BankReconciliationService.Match> matches = service.match(1L, csv);
        assertThat(matches).hasSize(6);
        assertThat(matches.get(0).reason()).isEqualTo(BankReconciliationService.Reason.NUMBER);
        assertThat(matches.get(1).reason()).isEqualTo(BankReconciliationService.Reason.CLIENT);
        assertThat(matches.get(2).reason()).isEqualTo(BankReconciliationService.Reason.AMOUNT);
        assertThat(matches.get(3).invoiceId()).isEqualTo(4L);
        assertThat(matches.get(4).invoiceId()).isNull();
        assertThat(matches.get(5).invoiceId()).isNull();
    }

    @Test
    void handlesZeroCreditedPaidTotalInEurosFallbackSkipsZeroRemainingAndRefusesAmbiguousAmount() {
        BankReconciliationService service = new BankReconciliationService(invoices);

        // Foreign invoice with BigDecimal.ZERO creditedAmount/paidAmount (as InvoiceService.toDto produces) and null exchangeRate
        InvoiceDtos.Invoice fxZeroCredit = new InvoiceDtos.Invoice(
            10L, InvoiceKind.INVOICE, "F2026-0010", InvoiceStatus.ISSUED, false, null, null, null, null,
            1L, "UK Corp", null, null, null, LocalDate.of(2026, 5, 1), null, null, null, DocumentLanguage.EN, null, List.of(),
            new BigDecimal("500.00"), BigDecimal.ZERO, new BigDecimal("500.00"), null, null, null,
            InvoiceCurrency.GBP, null, new BigDecimal("580.00"), new BigDecimal("580.00"), null, 0L,
            BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("500.00"), VatTreatment.NON_EU_EXPORT);
        // Settled ISSUED invoice with remainingAmount = 0 must be excluded
        InvoiceDtos.Invoice settled = inv(11L, "F2026-0011", "Settled", LocalDate.of(2026, 5, 1),
            InvoiceCurrency.EUR, new BigDecimal("600.00"), BigDecimal.ZERO);
        // Two EUR invoices with identical amount -> ambiguous for AMOUNT-only matching
        InvoiceDtos.Invoice dup1 = inv(12L, "F2026-0012", "SAS", LocalDate.of(2026, 5, 1),
            InvoiceCurrency.EUR, new BigDecimal("700.00"), new BigDecimal("700.00"));
        InvoiceDtos.Invoice dup2 = inv(13L, "F2026-0013", "SARL", LocalDate.of(2026, 5, 1),
            InvoiceCurrency.EUR, new BigDecimal("700.00"), new BigDecimal("700.00"));

        when(invoices.list(1L)).thenReturn(List.of(fxZeroCredit, settled, dup1, dup2));
        String csv = String.join("\n",
            "Date;Libellé;Montant",
            "18/05/2026;WIRE TRANSFER;580,00",
            "19/05/2026;AMBIGUOUS WIRE;700,00"
        );

        List<BankReconciliationService.Match> matches = service.match(1L, csv);
        assertThat(matches.get(0).invoiceId()).isEqualTo(10L);
        assertThat(matches.get(1).invoiceId()).isNull();
    }

    @Test
    void coversNonIssuedNullNumberNullCurrencyCreditedPaidFallbacksNullClientAndDateAmbiguity() {
        BankReconciliationService service = new BankReconciliationService(invoices);

        InvoiceDtos.Invoice draft = new InvoiceDtos.Invoice(
            20L, InvoiceKind.INVOICE, "F2026-0020", InvoiceStatus.DRAFT, false, null, null, null, null,
            1L, "Draft Co", null, null, null, LocalDate.of(2026, 5, 1), null, null, null, DocumentLanguage.FR, null, List.of(),
            new BigDecimal("100.00"), BigDecimal.ZERO, new BigDecimal("100.00"), null, null, null, InvoiceCurrency.EUR, null,
            new BigDecimal("100.00"), new BigDecimal("100.00"), null, 0L, null, null, new BigDecimal("100.00"), VatTreatment.STANDARD_FR);
        InvoiceDtos.Invoice nullNum = inv(21L, null, "NoNum", LocalDate.of(2026, 5, 1),
            InvoiceCurrency.EUR, new BigDecimal("200.00"), new BigDecimal("200.00"));
        InvoiceDtos.Invoice nullCur = new InvoiceDtos.Invoice(
            22L, InvoiceKind.INVOICE, "F2026-0022", InvoiceStatus.ISSUED, false, null, null, null, null,
            1L, null, null, null, null, LocalDate.of(2026, 5, 1), null, null, null, DocumentLanguage.FR, null, List.of(),
            new BigDecimal("400.00"), BigDecimal.ZERO, new BigDecimal("400.00"), null, null, null, null, null,
            null, null, null, 0L, new BigDecimal("50.00"), null, null, VatTreatment.STANDARD_FR);
        // Foreign invoices without exchangeRate: null totalInEuros, positive creditedAmount, positive paidAmount
        InvoiceDtos.Invoice fxNoEurTotal = new InvoiceDtos.Invoice(
            23L, InvoiceKind.INVOICE, "F2026-0023", InvoiceStatus.ISSUED, false, null, null, null, null,
            1L, "US A", null, null, null, LocalDate.of(2026, 5, 1), null, null, null, DocumentLanguage.EN, null, List.of(),
            new BigDecimal("500.00"), BigDecimal.ZERO, new BigDecimal("500.00"), null, null, null, InvoiceCurrency.USD, null,
            null, null, null, 0L, null, null, new BigDecimal("500.00"), VatTreatment.NON_EU_EXPORT);
        InvoiceDtos.Invoice fxCredited = new InvoiceDtos.Invoice(
            24L, InvoiceKind.INVOICE, "F2026-0024", InvoiceStatus.ISSUED, false, null, null, null, null,
            1L, "US B", null, null, null, LocalDate.of(2026, 5, 1), null, null, null, DocumentLanguage.EN, null, List.of(),
            new BigDecimal("500.00"), BigDecimal.ZERO, new BigDecimal("500.00"), null, null, null, InvoiceCurrency.USD, null,
            new BigDecimal("450.00"), new BigDecimal("450.00"), null, 0L, new BigDecimal("100.00"), BigDecimal.ZERO, null, VatTreatment.NON_EU_EXPORT);
        InvoiceDtos.Invoice fxPaid = new InvoiceDtos.Invoice(
            25L, InvoiceKind.INVOICE, "F2026-0025", InvoiceStatus.ISSUED, false, null, null, null, null,
            1L, "US C", null, null, null, LocalDate.of(2026, 5, 1), null, null, null, DocumentLanguage.EN, null, List.of(),
            new BigDecimal("500.00"), BigDecimal.ZERO, new BigDecimal("500.00"), null, null, null, InvoiceCurrency.USD, null,
            new BigDecimal("450.00"), new BigDecimal("450.00"), null, 0L, BigDecimal.ZERO, new BigDecimal("100.00"), new BigDecimal("400.00"), VatTreatment.NON_EU_EXPORT);
        // Two 300 EUR invoices: one issued before credit, one issued after -> fitting.size()==1 but total awaiting sameAmount==2
        InvoiceDtos.Invoice early300 = inv(26L, "F2026-0026", "Early", LocalDate.of(2026, 5, 1),
            InvoiceCurrency.EUR, new BigDecimal("300.00"), new BigDecimal("300.00"));
        InvoiceDtos.Invoice later300 = inv(27L, "F2026-0027", "Later", LocalDate.of(2026, 5, 25),
            InvoiceCurrency.EUR, new BigDecimal("300.00"), new BigDecimal("300.00"));

        when(invoices.list(1L)).thenReturn(List.of(draft, nullNum, nullCur, fxNoEurTotal, fxCredited, fxPaid, early300, later300));
        String csv = String.join("\n",
            "Date;Libellé;Montant",
            "15/05/2026;VIR F2026-0022;351,00",     // off by 1 EUR on nullCur -> exercises currency == null in amountMatches
            "15/05/2026;VIREMENT ANONYME;350,00",   // matches nullCur by AMOUNT after checking null clientName in CLIENT step
            "15/05/2026;VIREMENT ANONYME;300,00",   // ambiguous because later300 also awaits 300 EUR
            "15/05/2026;OTHER WIRE;999,00"
        );

        List<BankReconciliationService.Match> matches = service.match(1L, csv);
        assertThat(matches.get(0).invoiceId()).isNull();
        assertThat(matches.get(1).invoiceId()).isEqualTo(22L);
        assertThat(matches.get(2).invoiceId()).isNull();
        assertThat(matches.get(3).invoiceId()).isNull();
    }
}
