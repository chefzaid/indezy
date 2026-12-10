package dev.swirlit.indezy.pdf;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** A receipt in an expense report: compared by its bytes, and copied in and out. */
class ExpenseReportDocumentTest {

    @Test
    void comparesReceiptsByTheirContent() {
        ExpenseReportDocument.Receipt receipt = new ExpenseReportDocument.Receipt("application/pdf", new byte[]{1, 2});

        assertThat(receipt).isEqualTo(new ExpenseReportDocument.Receipt("application/pdf", new byte[]{1, 2}))
            .hasSameHashCodeAs(new ExpenseReportDocument.Receipt("application/pdf", new byte[]{1, 2}))
            .isNotEqualTo(new ExpenseReportDocument.Receipt("application/pdf", new byte[]{2, 1}))
            .isNotEqualTo(new ExpenseReportDocument.Receipt("image/png", new byte[]{1, 2}))
            .hasToString("Receipt[application/pdf, 2 bytes]");
        assertThat(receipt.pdf()).isTrue();
    }

    @Test
    void keepsItsOwnCopyOfTheBytes() {
        byte[] bytes = {1, 2};
        ExpenseReportDocument.Receipt receipt = new ExpenseReportDocument.Receipt("image/png", bytes);
        bytes[0] = 9;
        receipt.content()[1] = 9;

        assertThat(receipt.content()).containsExactly(1, 2);
    }
}
