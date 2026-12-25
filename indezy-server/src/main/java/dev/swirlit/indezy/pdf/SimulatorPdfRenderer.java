package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.simulator.SimulatorDtos.ComparisonResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.ComplianceAlert;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationResult;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.util.Locale;

/**
 * Renders a CPA / Accountant Briefing PDF for a saved simulation scenario (side-by-side status comparison,
 * selected status formula audit trail, compliance alerts, and prominent non-advisory legal disclaimer).
 */
@Component
public final class SimulatorPdfRenderer {

    private static final float TITLE = 18;
    private static final float HEADING = 12;
    private static final float BODY = 9;
    private static final float SMALL = 7.5f;
    private static final float ROW = 14;

    private final byte[] regularFont = PdfFonts.read(PdfFonts.REGULAR);
    private final byte[] boldFont = PdfFonts.read(PdfFonts.BOLD);

    public byte[] render(String scenarioName, SimulationResult primary, ComparisonResponse comparison,
                         DocumentLanguage language, LocalDate today) {
        boolean en = language == DocumentLanguage.EN;
        Locale locale = language.locale();
        try (PDDocument document = new PDDocument()) {
            PDFont regular = PDType0Font.load(document, new ByteArrayInputStream(regularFont));
            PDFont bold = PDType0Font.load(document, new ByteArrayInputStream(boldFont));
            String title = (en ? "Financial Simulation — " : "Simulation financière — ") + scenarioName;
            try (PdfPageWriter writer = new PdfPageWriter(document, PDRectangle.A4, regular, bold)) {
                writer.moveDown(TITLE);
                writer.text(writer.left(), writer.cursor(), writer.ellipsize(title, true, TITLE, writer.width()), true, TITLE);
                writer.moveDown(12);
                String meta = (en ? "Tax year " : "Année fiscale ") + primary.taxYear() + " · " + today;
                writer.text(writer.left(), writer.cursor(), meta, false, SMALL);
                writer.moveDown(8);
                writer.line(writer.left(), writer.cursor(), writer.right(), writer.cursor());

                // Disclaimer
                String disclaimer = en ?
                    "Indicative simulation — consult an expert-comptable or avocat fiscaliste before implementing complex structures." :
                    "Simulation indicative — consultez un expert-comptable ou un avocat fiscaliste avant toute mise en œuvre.";
                writeWrapped(writer, disclaimer, false, SMALL);

                // Side-by-side comparison table
                heading(writer, en ? "Status Comparison Summary" : "Comparatif des statuts");
                float[] cols = {0f, 0.24f, 0.39f, 0.54f, 0.69f, 0.85f};
                String[] headers = en ?
                    new String[] {"Status", "CA HT", "Charges+Tax", "Net Cash/yr", "Total Wealth", "Retention"} :
                    new String[] {"Statut", "CA HT", "Charges+Imp.", "Net cash/an", "Patrimoine", "Rétention"};
                writer.ensureSpace(ROW * 2);
                writer.moveDown(ROW);
                writeRow(writer, cols, headers, true);
                writer.line(writer.left(), writer.cursor() - 3, writer.right(), writer.cursor() - 3);
                for (SimulationResult item : comparison.results()) {
                    writer.ensureSpace(ROW);
                    writer.moveDown(ROW);
                    BigDecimal taxes = item.socialContributions().add(item.corporateTax()).add(item.incomeTax())
                        .add(item.flatTaxAndPs()).add(item.pumaTax());
                    writeRow(writer, cols, new String[] {
                        item.status().name(),
                        euros(item.annualRevenueHt(), locale),
                        euros(taxes, locale),
                        euros(item.netImmediateCashAnnual(), locale),
                        euros(item.totalNetWealthAnnual(), locale),
                        item.effectiveRetentionPercent() + "%"
                    }, item.status() == primary.status());
                }

                // PAS & Expenses summary for CPA briefing
                if (primary.pasSummary() != null && primary.expensesBreakdown() != null) {
                    heading(writer, en ? "PAS Tax Rate & Deductible Expenses" : "Taux PAS & Synthèse des Frais");
                    var pas = primary.pasSummary();
                    var exp = primary.expensesBreakdown();
                    String pasLine = (en ? "Effective IR rate: " : "Taux moyen IR : ") + pas.effectiveIrRatePercent() + "% · " +
                        (en ? "Applied PAS: " : "Taux PAS appliqué : ") + pas.appliedPasRatePercent() + "% · " +
                        (en ? "Est. Sept. N+1 regularization: " : "Régularisation sept. N+1 estimée : ") +
                        euros(pas.estimatedPasRegularization(), locale);
                    writeWrapped(writer, pasLine, false, BODY);
                    String expLine = (en ? "Deductible expenses HT: " : "Frais déductibles HT : ") +
                        euros(exp.totalDeductibleHt(), locale) + " · " +
                        (en ? "Recoverable VAT: " : "TVA récupérable : ") + euros(exp.recoverableVatAnnual(), locale) + " · " +
                        (en ? "Real net cost: " : "Coût réel net : ") + euros(exp.realNetPersonalCostAnnual(), locale);
                    writeWrapped(writer, expLine, false, BODY);
                }

                // Selected status audit trail
                heading(writer, (en ? "Formula Audit Trail — " : "Détail des calculs — ") + primary.status().name());
                for (FormulaLine line : primary.formulaTrail()) {
                    String text = "[" + line.category() + "] " + line.label() + " : " + euros(line.amount(), locale) +
                        (line.reference() != null ? " (" + line.reference() + ")" : "");
                    writeWrapped(writer, text, false, BODY);
                }

                // Alerts
                if (!primary.alerts().isEmpty()) {
                    heading(writer, en ? "Compliance & Risk Notes" : "Points de vigilance fiscale & sociale");
                    for (ComplianceAlert alert : primary.alerts()) {
                        writeWrapped(writer, "[" + alert.severity() + "] " + alert.message() +
                            (alert.reference() != null ? " (" + alert.reference() + ")" : ""), false, BODY);
                    }
                }
            }
            PDDocumentInformation info = document.getDocumentInformation();
            info.setTitle(title);
            info.setCreator("Indezy");
            PdfLanguage.declare(document, language);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.save(output);
            return output.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not render simulation PDF", e);
        }
    }

    private static void heading(PdfPageWriter writer, String text) throws IOException {
        writer.ensureSpace(ROW * 3);
        writer.moveDown(ROW * 1.8f);
        writer.text(writer.left(), writer.cursor(), text, true, HEADING);
        writer.moveDown(4);
    }

    private static void writeWrapped(PdfPageWriter writer, String text, boolean bold, float size) throws IOException {
        for (String line : writer.wrap(text, bold, size, writer.width())) {
            writer.ensureSpace(ROW);
            writer.moveDown(ROW);
            writer.text(writer.left(), writer.cursor(), line, bold, size);
        }
    }

    private static void writeRow(PdfPageWriter writer, float[] cols, String[] cells, boolean bold) throws IOException {
        for (int i = 0; i < cells.length; i++) {
            float x = writer.left() + cols[i] * writer.width();
            float next = i + 1 < cols.length ? writer.left() + cols[i + 1] * writer.width() : writer.right();
            writer.text(x, writer.cursor(), writer.ellipsize(cells[i], bold, BODY, next - x - 4), bold, BODY);
        }
    }

    private static String euros(BigDecimal amount, Locale locale) {
        long rounded = amount == null ? 0L : amount.setScale(0, java.math.RoundingMode.HALF_UP).longValue();
        return NumberFormat.getIntegerInstance(locale).format(rounded).replace('\u202f', ' ').replace('\u00a0', ' ') + " €";
    }
}
