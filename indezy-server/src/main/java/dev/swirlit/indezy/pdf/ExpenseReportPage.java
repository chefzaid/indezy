package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.enums.DocumentLanguage;

import java.io.IOException;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Lays out a month's expense report: the header beside the freelancer's company, the consultant, period and mission, a
 * line per expense with its amounts before VAT, VAT and VAT included, then the totals and what the receipts appended
 * after it are.
 */
final class ExpenseReportPage {

    private static final float TITLE = 18;
    private static final float BODY = 9;
    private static final float SMALL = 8;
    private static final float ROW = 14;
    /** The columns' widths but the details', which take what is left: number, date, category, then the three amounts. */
    private static final float NUMBER = 24;
    private static final float DATE = 58;
    private static final float CATEGORY = 118;
    private static final float AMOUNT = 54;

    private final PdfPageWriter writer;
    private final ExpenseReportDocument report;
    private final DocumentLanguage language;
    private final Locale locale;
    /** The company's logo; null for none. */
    private final byte[] logo;

    ExpenseReportPage(PdfPageWriter writer, ExpenseReportDocument report, byte[] logo) {
        this.writer = writer;
        this.report = report;
        this.language = report.language();
        this.locale = language.locale();
        this.logo = logo == null ? null : logo.clone();
    }

    String monthTitle() {
        String month = report.month().getMonth().getDisplayName(TextStyle.FULL_STANDALONE, locale);
        return month.substring(0, 1).toUpperCase(locale) + month.substring(1) + " " + report.month().getYear();
    }

    PdfPageWriter.Zones zones() {
        return CompanyHeader.zones(report.company());
    }

    void write() throws IOException {
        header();
        parties();
        table();
        totals();
        receiptsNote();
    }

    private void header() throws IOException {
        String title = ExpenseReportLabel.TITLE.in(language);
        if (report.company() != null) {
            CompanyHeader.write(writer, report.company(), logo, List.of(new CompanyHeader.Right(title, true, TITLE, TITLE),
                new CompanyHeader.Right(monthTitle(), false, 12, TITLE + 16)), TITLE + 24);
            return;
        }
        writer.moveDown(TITLE);
        writer.text(writer.left(), writer.cursor(), title, true, TITLE);
        writer.moveDown(18);
        writer.text(writer.left(), writer.cursor(), monthTitle(), false, 12);
        writer.moveDown(10);
        writer.line(writer.left(), writer.cursor(), writer.right(), writer.cursor());
    }

    private void parties() throws IOException {
        String[][] rows = {
            {ExpenseReportLabel.CONSULTANT.in(language), report.consultantName()},
            {ExpenseReportLabel.PERIOD.in(language), ExpenseReportLabel.PERIOD_RANGE.format(language, date(report.month().atDay(1)),
                date(report.month().atEndOfMonth()))},
            {ExpenseReportLabel.MISSION.in(language), report.missionRole() != null ? report.missionRole() :
                ExpenseReportLabel.ALL_MISSIONS.in(language)}
        };
        float labelWidth = 0;
        for (String[] row : rows) {
            labelWidth = Math.max(labelWidth, writer.textWidth(row[0], true, BODY) + 12);
        }
        writer.moveDown(6);
        for (String[] row : rows) {
            writer.moveDown(ROW);
            writer.text(writer.left(), writer.cursor(), row[0], true, BODY);
            writer.text(writer.left() + labelWidth, writer.cursor(), writer.ellipsize(row[1], false, BODY, writer.width() - labelWidth), false, BODY);
        }
    }

    private float detailWidth() {
        return writer.width() - NUMBER - DATE - CATEGORY - 3 * AMOUNT;
    }

    private void table() throws IOException {
        tableHeader();
        if (report.lines().isEmpty()) {
            writer.moveDown(ROW + 2);
            writer.text(writer.left() + 4, writer.cursor(), ExpenseReportLabel.EMPTY.in(language), false, BODY);
            return;
        }
        for (ExpenseReportDocument.Line line : report.lines()) {
            List<String> detail = writer.wrap(detail(line), false, BODY, detailWidth() - 6);
            List<String> shown = detail.size() > 2 ? List.of(detail.get(0), writer.ellipsize(String.join(" ", detail.subList(1, detail.size())),
                false, BODY, detailWidth() - 6)) : detail;
            float height = ROW + (Math.max(1, shown.size()) - 1) * (BODY + 2);
            if (writer.ensureSpace(height)) {
                tableHeader();
            }
            writer.moveDown(ROW);
            float baseline = writer.cursor();
            float x = writer.left() + 4;
            writer.text(x, baseline, String.valueOf(line.number()), false, BODY);
            x += NUMBER;
            writer.text(x, baseline, date(line.spentOn()), false, BODY);
            x += DATE;
            writer.text(x, baseline, writer.ellipsize(line.category(), false, BODY, CATEGORY - 6), false, BODY);
            x += CATEGORY;
            for (int index = 0; index < shown.size(); index++) {
                writer.text(x, baseline - index * (BODY + 2), shown.get(index), false, BODY);
            }
            float right = writer.right() - 4;
            writer.textRight(right - 2 * AMOUNT, baseline, money(line.net()), false, BODY);
            writer.textRight(right - AMOUNT, baseline, money(line.vat()), false, BODY);
            writer.textRight(right, baseline, money(line.amount()), true, BODY);
            writer.moveDown(height - ROW);
            writer.line(writer.left(), writer.cursor() - 4, writer.right(), writer.cursor() - 4);
        }
    }

    /** What the expense was: its notes, the distance and vehicle of a mileage allowance, its mission, whether it is rebilled. */
    private static String detail(ExpenseReportDocument.Line line, DocumentLanguage language) {
        List<String> parts = new ArrayList<>();
        if (line.detail() != null && !line.detail().isBlank()) {
            parts.add(line.detail().strip());
        }
        if (line.rebillable()) {
            parts.add(ExpenseReportLabel.REBILLABLE.in(language));
        }
        return String.join(CompanyHeader.SEPARATOR, parts);
    }

    private String detail(ExpenseReportDocument.Line line) {
        return detail(line, language);
    }

    private void tableHeader() throws IOException {
        writer.moveDown(ROW + 8);
        writer.shade(writer.left(), writer.cursor() - 4, writer.width(), ROW);
        float x = writer.left() + 4;
        writer.text(x, writer.cursor(), ExpenseReportLabel.NUMBER.in(language), true, BODY);
        writer.text(x + NUMBER, writer.cursor(), ExpenseReportLabel.DATE.in(language), true, BODY);
        writer.text(x + NUMBER + DATE, writer.cursor(), ExpenseReportLabel.CATEGORY.in(language), true, BODY);
        writer.text(x + NUMBER + DATE + CATEGORY, writer.cursor(), ExpenseReportLabel.DETAIL.in(language), true, BODY);
        float right = writer.right() - 4;
        writer.textRight(right - 2 * AMOUNT, writer.cursor(), ExpenseReportLabel.NET.in(language), true, BODY);
        writer.textRight(right - AMOUNT, writer.cursor(), ExpenseReportLabel.VAT.in(language), true, BODY);
        writer.textRight(right, writer.cursor(), ExpenseReportLabel.AMOUNT.in(language), true, BODY);
    }

    private void totals() throws IOException {
        List<String[]> rows = new ArrayList<>();
        Predicate<ExpenseReportDocument.Line> all = line -> true;
        rows.add(new String[] {ExpenseReportLabel.TOTAL_NET.in(language), money(report.total(ExpenseReportDocument.Line::net, all))});
        rows.add(new String[] {ExpenseReportLabel.TOTAL_VAT.in(language), money(report.total(ExpenseReportDocument.Line::vat, all))});
        rows.add(new String[] {ExpenseReportLabel.TOTAL_AMOUNT.in(language), money(report.total(ExpenseReportDocument.Line::amount, all))});
        BigDecimal rebillable = report.total(ExpenseReportDocument.Line::amount, ExpenseReportDocument.Line::rebillable);
        if (rebillable.signum() > 0) {
            rows.add(new String[] {ExpenseReportLabel.OF_WHICH_REBILLABLE.in(language), money(rebillable)});
        }
        BigDecimal mileage = report.total(ExpenseReportDocument.Line::amount, ExpenseReportDocument.Line::mileage);
        if (mileage.signum() > 0) {
            rows.add(new String[] {ExpenseReportLabel.OF_WHICH_MILEAGE.in(language), money(mileage)});
        }
        writer.ensureSpace(ROW * (rows.size() + 1) + 8);
        writer.moveDown(8);
        float right = writer.right() - 4;
        for (int index = 0; index < rows.size(); index++) {
            boolean total = index == 2;
            writer.moveDown(ROW);
            writer.textRight(right - AMOUNT - 8, writer.cursor(), rows.get(index)[0], total, total ? 10 : BODY);
            writer.textRight(right, writer.cursor(), rows.get(index)[1], total, total ? 10 : BODY);
        }
    }

    /** How many of the expenses have their receipt after this page. */
    private void receiptsNote() throws IOException {
        long attached = report.lines().stream().filter(line -> line.receipt() != null).count();
        if (attached == 0) {
            return;
        }
        writer.ensureSpace(ROW * 2);
        writer.moveDown(ROW + 8);
        writer.paragraph(ExpenseReportLabel.RECEIPTS.format(language, attached, report.lines().size()), false, SMALL, writer.width());
    }

    /** A receipt's caption: its number, day, category and amount. */
    static String caption(ExpenseReportDocument.Line line, DocumentLanguage language) {
        return ExpenseReportLabel.RECEIPT.format(language, line.number(), date(line.spentOn(), language.locale()), line.category(),
            money(line.amount(), language.locale()));
    }

    private String date(LocalDate date) {
        return date(date, locale);
    }

    private static String date(LocalDate date, Locale locale) {
        return date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy", locale));
    }

    private String money(BigDecimal amount) {
        return money(amount, locale);
    }

    private static String money(BigDecimal amount, Locale locale) {
        NumberFormat format = NumberFormat.getCurrencyInstance(locale);
        format.setCurrency(Currency.getInstance("EUR"));
        return BillingPage.plainSpaces(format.format(amount == null ? BigDecimal.ZERO : amount));
    }
}
