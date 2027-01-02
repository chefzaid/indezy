package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.enums.DocumentLanguage;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Everything a month's expense report PDF prints: the freelancer and their company as the invoices print it, the month
 * (and the mission when the report is one mission's), the expenses in the order they were spent, and their receipts,
 * appended after the table.
 */
public record ExpenseReportDocument(
        DocumentLanguage language,
        String consultantName,
        YearMonth month,
        String missionRole,
        List<Line> lines,
        ActivityReportDocument.Company company) {

    public ExpenseReportDocument {
        lines = List.copyOf(lines);
    }

    @Override
    public String toString() {
        return "ExpenseReportDocument[language=" + language + ", month=" + month + ", lines=" + lines.size() + "]";
    }

    /**
     * One expense: its number in the report (its receipt's too), its day, its category's name, what it was (its notes,
     * the distance and vehicle of a mileage allowance, its mission), its amounts before VAT, VAT and VAT included, whether
     * the client pays it back, and its receipt (null for none).
     */
    public record Line(int number, LocalDate spentOn, String category, String detail, BigDecimal net, BigDecimal vat, BigDecimal amount,
                       boolean rebillable, boolean mileage, Receipt receipt) {
    }

    /** A receipt as it was uploaded: a PDF, or a PNG, JPEG or WebP image. */
    public record Receipt(String contentType, byte[] content) {

        public Receipt {
            content = content.clone();
        }

        @Override
        public byte[] content() {
            return content.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Receipt receipt && java.util.Objects.equals(receipt.contentType, contentType) &&
                java.util.Arrays.equals(receipt.content, content);
        }

        @Override
        public int hashCode() {
            return 31 * java.util.Objects.hashCode(contentType) + java.util.Arrays.hashCode(content);
        }

        @Override
        public String toString() {
            return "Receipt[" + contentType + ", " + content.length + " bytes]";
        }

        boolean pdf() {
            return "application/pdf".equals(contentType);
        }
    }

    /** The amounts the lines kept add up to. */
    BigDecimal total(Function<Line, BigDecimal> amount, Predicate<Line> kept) {
        return lines.stream().filter(kept).map(amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
