package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** The line an expense rebilled to the client takes on the month's invoice. */
class InvoiceRebillingTest {

    private static Expense expense(String label) {
        Expense expense = new Expense();
        expense.setSpentOn(LocalDate.of(2026, 3, 12));
        expense.setCategory(ExpenseCategory.ACCOMMODATION);
        expense.setLabel(label);
        expense.setAmount(new BigDecimal("110.00"));
        expense.setVat(new BigDecimal("10.00"));
        return expense;
    }

    @Test
    void billsTheAmountBeforeVatWhenTheSellerChargesVat() {
        InvoiceLine line = InvoiceService.rebilling(expense(null), DocumentLanguage.FR, false, new BigDecimal("20"));
        assertThat(line.getDescription()).isEqualTo("Frais refacturés : Hébergement du 12 mars 2026");
        assertThat(line.getUnitPrice()).isEqualByComparingTo("100.00");
        assertThat(line.getVatRate()).isEqualByComparingTo("20");
    }

    @Test
    void billsTheWholeAmountWithoutVatWhenExemptInTheInvoicesLanguage() {
        InvoiceLine line = InvoiceService.rebilling(expense("Hôtel Lyon"), DocumentLanguage.EN, true, BigDecimal.ZERO);
        assertThat(line.getDescription()).isEqualTo("Expense rebilled: Accommodation (Hôtel Lyon), 12 March 2026");
        assertThat(line.getUnitPrice()).isEqualByComparingTo("110.00");
        assertThat(line.getVatRate()).isEqualByComparingTo("0");
    }

    @Test
    void treatsNullExpenseVatAsZeroWhenSellerChargesVat() {
        Expense noVat = expense("Péage");
        noVat.setVat(null);
        InvoiceLine line = InvoiceService.rebilling(noVat, DocumentLanguage.FR, false, new BigDecimal("20"));
        assertThat(line.getUnitPrice()).isEqualByComparingTo("110.00");
        assertThat(line.getVatRate()).isEqualByComparingTo("20");
    }
}
