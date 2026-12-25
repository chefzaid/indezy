package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.LogoSize;
import dev.swirlit.indezy.simulator.SimulatorDtos.ComparisonResponse;
import dev.swirlit.indezy.simulator.SimulatorDtos.ComplianceAlert;
import dev.swirlit.indezy.simulator.SimulatorDtos.ExpensesInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.FormulaLine;
import dev.swirlit.indezy.simulator.SimulatorDtos.HouseholdInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.LegalStatus;
import dev.swirlit.indezy.simulator.SimulatorDtos.OptimizationsInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.RemunerationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationInput;
import dev.swirlit.indezy.simulator.SimulatorDtos.SimulationResult;
import dev.swirlit.indezy.simulator.SimulatorEngine;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class PdfRenderersBranchTest {

    @Test
    void simulatorPdfRendererCoversEnglishFrenchAlertsAndNullAmounts() {
        SimulatorPdfRenderer renderer = new SimulatorPdfRenderer();
        SimulatorEngine engine = new SimulatorEngine();
        SimulationInput input = new SimulationInput(2026, BigDecimal.valueOf(650), 210, BigDecimal.ZERO, true,
            LegalStatus.SASU_IS, HouseholdInput.DEFAULT, ExpensesInput.DEFAULT, RemunerationInput.DEFAULT, OptimizationsInput.DEFAULT, null, null);
        ComparisonResponse cmp = engine.compare(input, List.of(LegalStatus.SASU_IS, LegalStatus.EURL_IS));
        SimulationResult base = cmp.results().getFirst();
        SimulationResult withNullRef = new SimulationResult(
            base.status(), base.taxYear(), base.annualRevenueHt(), base.operatingExpenses(), base.socialContributions(),
            base.corporateTax(), base.incomeTax(), base.flatTaxAndPs(), base.pumaTax(), base.netImmediateCashAnnual(),
            base.netImmediateCashMonthly(), base.taxFreePerksAnnual(), base.retirementAndSavingsAnnual(),
            base.retainedCompanyCashAnnual(), base.totalNetWealthAnnual(), base.effectiveRetentionPercent(),
            base.cdiEquivalentGrossAnnual(), base.salaryGross(), base.salaryNetBeforeIr(), base.dividendsGross(),
            base.dividendsNet(), base.socialProtection(),
            base.pasSummary(), base.expensesBreakdown(),
            List.of(
                new FormulaLine("CA", "Revenue", null, null, null, null),
                new FormulaLine("IS", "Corporate tax", BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE, "CGI 219")),
            List.of(
                new ComplianceAlert("WARNING", "C1", "Check threshold", "URSSAF"),
                new ComplianceAlert("INFO", "C2", "Informational note", null)),
            List.of());
        SimulationResult noAlerts = new SimulationResult(
            LegalStatus.EURL_IS, base.taxYear(), base.annualRevenueHt(), base.operatingExpenses(), base.socialContributions(),
            base.corporateTax(), base.incomeTax(), base.flatTaxAndPs(), base.pumaTax(), base.netImmediateCashAnnual(),
            base.netImmediateCashMonthly(), base.taxFreePerksAnnual(), base.retirementAndSavingsAnnual(),
            base.retainedCompanyCashAnnual(), base.totalNetWealthAnnual(), base.effectiveRetentionPercent(),
            base.cdiEquivalentGrossAnnual(), base.salaryGross(), base.salaryNetBeforeIr(), base.dividendsGross(),
            base.dividendsNet(), base.socialProtection(), base.pasSummary(), base.expensesBreakdown(),
            List.of(), List.of(), List.of());

        byte[] enPdf = renderer.render("Scenario EN", withNullRef, cmp, DocumentLanguage.EN, LocalDate.of(2026, 10, 15));
        assertThat(enPdf).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));

        byte[] frPdf = renderer.render("Scénario FR", noAlerts, cmp, DocumentLanguage.FR, LocalDate.of(2026, 10, 15));
        assertThat(frPdf).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));
    }

    @Test
    void conversationPdfRendererCoversFrenchEnglishDeletedEditedAttachmentsAndCards() {
        ConversationPdfRenderer renderer = new ConversationPdfRenderer();
        LocalDateTime t = LocalDateTime.of(2026, 10, 15, 10, 30);
        ConversationPdfRenderer.Line full = new ConversationPdfRenderer.Line(
            null, t, "Bonjour", true, false, "Message initial", List.of("cv.pdf"), "Java Lead · Acme", "👍 2");
        ConversationPdfRenderer.Line deleted = new ConversationPdfRenderer.Line(
            "Alice", t.plusMinutes(5), "Hidden", true, true, null, null, "Card", "❤️ 1");
        ConversationPdfRenderer.Line blankText = new ConversationPdfRenderer.Line(
            "Bob", t.plusMinutes(10), "   ", false, false, null);
        assertThat(full.toString()).contains("Line[sentAt=");

        ConversationPdfRenderer.Conversation conv = new ConversationPdfRenderer.Conversation(
            "Zaid", null, null, List.of(full, deleted, blankText));
        assertThat(conv.toString()).contains("Conversation[lines=3]");

        byte[] fr = renderer.render(conv, DocumentLanguage.FR, LocalDate.of(2026, 10, 15));
        assertThat(fr).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));

        ConversationPdfRenderer.Conversation named = new ConversationPdfRenderer.Conversation(
            "Zaid", "Alice Martin", "alice", List.of(full, deleted, blankText));
        byte[] en = renderer.render(named, DocumentLanguage.EN, LocalDate.of(2026, 10, 15));
        assertThat(en).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));
    }

    @Test
    void docxTemplateValuesCoversEqualsHashCodeToStringAndCanonical() throws Exception {
        byte[] logo = {1, 2, 3};
        DocxTemplate.Values a = new DocxTemplate.Values(Map.of("document.number", "INV-1"), List.of(Map.of("line.description", "Dev")),
            logo, LogoSize.SMALL, null);
        DocxTemplate.Values b = new DocxTemplate.Values(Map.of("document.number", "INV-1"), List.of(Map.of("line.description", "Dev")),
            new byte[] {1, 2, 3}, LogoSize.SMALL, Map.of());
        DocxTemplate.Values c = new DocxTemplate.Values(Map.of("document.number", "INV-2"), List.of(), null, LogoSize.LARGE,
            Map.of("vatExempt", true));

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        assertThat(a).isNotEqualTo(c).isNotEqualTo("other");
        assertThat(a.logo()).isEqualTo(logo);
        assertThat(c.logo()).isNull();
        assertThat(a.toString()).contains("3B");
        assertThat(c.toString()).contains("0B");
        assertThat(DocxTemplate.canonical("quote.number")).isEqualTo("document.number");
        assertThat(DocxTemplate.canonical("invoice.number")).isEqualTo("document.number");
        assertThat(DocxTemplate.canonical("client.name")).isEqualTo("client.name");

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zos.write("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("word/document.xml"));
            zos.write("<w:document><w:body><w:p><w:r><w:t>{{invoice.number}} {{logo}} {{#vatExempt}}EX{{/vatExempt}}</w:t></w:r></w:p></w:body></w:document>"
                .getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        byte[] filled = DocxTemplate.fill(baos.toByteArray(), c);
        assertThat(filled).isNotEmpty();
    }
}
