package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InvoiceTotalsTest {

    private static InvoiceLine line(String quantity, String price, String vat) {
        return new InvoiceLine("Prestation", new BigDecimal(quantity), new BigDecimal(price), new BigDecimal(vat));
    }

    @Test
    void roundsEachLineToTheCentThenAddsItsVat() {
        InvoiceTotals totals = InvoiceTotals.of(List.of(line("18.5", "633.33", "20"), line("1", "0.05", "5.5")));

        assertThat(totals.excludingVat()).isEqualByComparingTo("11716.66");
        assertThat(totals.vat()).isEqualByComparingTo("2343.32");
        assertThat(totals.total()).isEqualByComparingTo("14059.98");
        assertThat(InvoiceTotals.lineAmount(line("0.5", "0.01", "0"))).isEqualByComparingTo("0.01");
    }

    @Test
    void givesTheEurosOfAnInvoiceInAnotherCurrencyThatStillAddUp() {
        Invoice invoice = new Invoice();
        invoice.setLines(List.of(line("18.5", "633.33", "20"), line("1", "0.05", "5.5")));
        assertThat(InvoiceTotals.inEuros(invoice)).isEqualTo(InvoiceTotals.of(invoice.getLines()));

        invoice.setCurrency(InvoiceCurrency.CHF);
        assertThat(InvoiceTotals.inEuros(invoice)).isNull();
        invoice.setExchangeRate(new BigDecimal("1.063829"));
        InvoiceTotals euros = InvoiceTotals.inEuros(invoice);
        assertThat(euros.excludingVat()).isEqualByComparingTo("12464.52");
        assertThat(euros.total()).isEqualByComparingTo("14957.41");
        assertThat(euros.vat()).isEqualByComparingTo("2492.89");
    }

    @Test
    void announcesTheDepositItsInvoiceWillBillVatByRate() {
        List<InvoiceLine> lines = List.of(line("18.5", "550.50", "20"), line("1", "100", "5.5"));

        // 30 % before VAT by rate (3055.28 and 30.00), then the VAT of each line: 3666.34 + 31.65.
        assertThat(InvoiceTotals.deposit(lines, 30)).containsExactly(java.util.Map.entry(new BigDecimal("5.5"), new BigDecimal("30.00")),
            java.util.Map.entry(new BigDecimal("20"), new BigDecimal("3055.28")));
        assertThat(InvoiceTotals.depositTotal(lines, 30)).isEqualByComparingTo("3697.99");
        // 30 % of the total, as the quote said before, came to a cent less than the deposit invoice then billed.
        assertThat(InvoiceTotals.of(lines).total().multiply(new BigDecimal("0.30")).setScale(2, java.math.RoundingMode.HALF_UP))
            .isEqualByComparingTo("3697.98");
        assertThat(InvoiceTotals.of(List.of(line("1", "3055.28", "20"), line("1", "30.00", "5.5"))).total())
            .isEqualByComparingTo(InvoiceTotals.depositTotal(lines, 30));
    }

    @Test
    void sumsNothingToZero() {
        assertThat(InvoiceTotals.of(List.of()).total()).isEqualByComparingTo(BigDecimal.ZERO);
    }
}
