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

        // French with complianceAlerts + null pasSummary + null expensesBreakdown
        SimulationResult frNullPas = new SimulationResult(
            base.status(), base.taxYear(), base.annualRevenueHt(), base.operatingExpenses(), base.socialContributions(),
            base.corporateTax(), base.incomeTax(), base.flatTaxAndPs(), base.pumaTax(), base.netImmediateCashAnnual(),
            base.netImmediateCashMonthly(), base.taxFreePerksAnnual(), base.retirementAndSavingsAnnual(),
            base.retainedCompanyCashAnnual(), base.totalNetWealthAnnual(), base.effectiveRetentionPercent(),
            base.cdiEquivalentGrossAnnual(), base.salaryGross(), base.salaryNetBeforeIr(), base.dividendsGross(),
            base.dividendsNet(), base.socialProtection(), null, base.expensesBreakdown(),
            List.of(), List.of(new ComplianceAlert("WARNING", "C1", "Vigilance FR", "URSSAF")), List.of());
        assertThat(renderer.render("FR Null PAS", frNullPas, cmp, DocumentLanguage.FR, LocalDate.of(2026, 10, 15)))
            .startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));

        SimulationResult nullExp = new SimulationResult(
            base.status(), base.taxYear(), base.annualRevenueHt(), base.operatingExpenses(), base.socialContributions(),
            base.corporateTax(), base.incomeTax(), base.flatTaxAndPs(), base.pumaTax(), base.netImmediateCashAnnual(),
            base.netImmediateCashMonthly(), base.taxFreePerksAnnual(), base.retirementAndSavingsAnnual(),
            base.retainedCompanyCashAnnual(), base.totalNetWealthAnnual(), base.effectiveRetentionPercent(),
            base.cdiEquivalentGrossAnnual(), base.salaryGross(), base.salaryNetBeforeIr(), base.dividendsGross(),
            base.dividendsNet(), base.socialProtection(), base.pasSummary(), null,
            List.of(), List.of(), List.of());
        assertThat(renderer.render("EN Null Exp", nullExp, cmp, DocumentLanguage.EN, LocalDate.of(2026, 10, 15)))
            .startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));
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
        ConversationPdfRenderer.Line nullTextBlankExtras = new ConversationPdfRenderer.Line(
            "Bob", t.plusMinutes(12), null, false, false, null, List.of(), "   ", "   ");
        assertThat(full.toString()).contains("Line[sentAt=");

        ConversationPdfRenderer.Conversation conv = new ConversationPdfRenderer.Conversation(
            "Zaid", null, null, List.of(full, deleted, blankText, nullTextBlankExtras));
        assertThat(conv.toString()).contains("Conversation[lines=4]");

        byte[] fr = renderer.render(conv, DocumentLanguage.FR, LocalDate.of(2026, 10, 15));
        assertThat(fr).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));
        byte[] enFormer = renderer.render(conv, DocumentLanguage.EN, LocalDate.of(2026, 10, 15));
        assertThat(enFormer).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));

        ConversationPdfRenderer.Conversation named = new ConversationPdfRenderer.Conversation(
            "Zaid", "Alice Martin", "alice", List.of(full, deleted, blankText, nullTextBlankExtras));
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

    @Test
    void billingFontsCoversFacesSemanticsFamiliesCustomAndClassicBranches() {
        BillingFonts fonts = new BillingFonts();
        BillingFonts.Faces f1 = new BillingFonts.Faces(new byte[] {1, 2}, new byte[] {3, 4});
        BillingFonts.Faces f2 = new BillingFonts.Faces(new byte[] {1, 2}, new byte[] {3, 4});
        BillingFonts.Faces fDiffReg = new BillingFonts.Faces(new byte[] {9, 2}, new byte[] {3, 4});
        BillingFonts.Faces fDiffBold = new BillingFonts.Faces(new byte[] {1, 2}, new byte[] {9, 4});
        assertThat(f1).isEqualTo(f2).hasSameHashCodeAs(f2);
        assertThat(f1).isNotEqualTo("other").isNotEqualTo(fDiffReg).isNotEqualTo(fDiffBold);
        assertThat(f1.toString()).isEqualTo("Faces[regular=2B, bold=2B]");

        assertThat(fonts.family(dev.swirlit.indezy.model.BlockStyle.Family.SERIF)).isNotEqualTo(
            fonts.family(dev.swirlit.indezy.model.BlockStyle.Family.SANS));

        var repo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.DocumentFontFileRepository.class);
        dev.swirlit.indezy.model.InvoiceSeller seller = new dev.swirlit.indezy.model.InvoiceSeller();
        seller.setTheme(dev.swirlit.indezy.model.enums.DocumentTheme.CLASSIC);
        seller.setFont(dev.swirlit.indezy.model.enums.DocumentFont.CUSTOM);
        seller.setFontFileId(null);
        seller.setFontFamily("Inter");
        assertThat(BillingFonts.family(seller)).isEqualTo("Liberation Serif");
        assertThat(fonts.of(seller, repo)).isEqualTo(fonts.family(dev.swirlit.indezy.model.BlockStyle.Family.SERIF));

        seller.setFontFileId(7L);
        seller.setFontFamily(null);
        assertThat(BillingFonts.family(seller)).isEqualTo("Liberation Sans");
        assertThat(fonts.of(seller, null)).isEqualTo(fonts.family(dev.swirlit.indezy.model.BlockStyle.Family.SANS));

        seller.setFont(dev.swirlit.indezy.model.enums.DocumentFont.SANS);
        assertThat(BillingFonts.family(seller)).isEqualTo("Liberation Serif");
    }

    @Test
    void pdfPageWriterCoversFitsWrappingEllipsizeZonesPageStartAndSanitizeEdgeCases() throws Exception {
        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument()) {
            var regular = org.apache.pdfbox.pdmodel.font.PDType0Font.load(doc, new java.io.ByteArrayInputStream(PdfFonts.read(PdfFonts.REGULAR)));
            var bold = org.apache.pdfbox.pdmodel.font.PDType0Font.load(doc, new java.io.ByteArrayInputStream(PdfFonts.read(PdfFonts.BOLD)));
            int[] startedCount = {0};
            try (PdfPageWriter writer = new PdfPageWriter(doc, org.apache.pdfbox.pdmodel.common.PDRectangle.A4, regular, bold)) {
                assertThat(writer.fits(10f)).isTrue();
                assertThat(writer.fits(10_000f)).isFalse();
                assertThat(writer.wrap("AB", false, 10f, 1f)).containsExactly("A", "B");
                assertThat(writer.ellipsize(null, false, 10f, 50f)).isNull();
                assertThat(writer.ellipsize("AB", false, 10f, 1f)).isEqualTo("A…");
                writer.text(40f, 700f, null, false, 10f);
                writer.zones(null);
                assertThat(new PdfPageWriter.Zones("L", null, null, null, null).empty()).isFalse();
                assertThat(new PdfPageWriter.Zones(null, "C", null, null, null).empty()).isFalse();
                assertThat(new PdfPageWriter.Zones(null, null, "R", null, null).empty()).isFalse();
                assertThat(new PdfPageWriter.Zones(null, null, null, "HL", null).empty()).isFalse();
                assertThat(new PdfPageWriter.Zones(null, null, null, null, "HR").empty()).isFalse();
                writer.zones(new PdfPageWriter.Zones("\u0007", null, null, null, "Right"));
                writer.zoneLogo(new byte[] {1, 2, 3});
                writer.onPageStart(() -> startedCount[0]++);
                writer.startPage();
            }
            assertThat(startedCount[0]).isEqualTo(1);
            assertThat(doc.getNumberOfPages()).isEqualTo(2);
        }
    }

    @Test
    void docxDocumentCoversNullZonesJpegPictureDuplicatePictureHeaderOnlyRightAndXmlEscape() throws Exception {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream jpg = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "jpg", jpg);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", png);

        // Null zones constructor + corrupt picture ignored + JPEG picture + second picture ignored + XML control/non-char escaping
        DocxDocument d1 = new DocxDocument("Liberation Sans", (PdfPageWriter.Zones) null);
        d1.picture(new byte[] {1, 2, 3}, 50f, 50f, DocxDocument.Align.LEFT);
        d1.picture(jpg.toByteArray(), 50f, 50f, DocxDocument.Align.RIGHT);
        d1.picture(png.toByteArray(), 50f, 50f, DocxDocument.Align.CENTER);
        byte[] savedJpg = d1.save("Title", "Author", DocumentLanguage.FR);
        assertThat(BillingDocxTest.parts(savedJpg)).containsKey("word/media/logo.jpeg");

        // Header right only + zoneLogoShown in footer only (header()==false)
        DocxDocument d2 = new DocxDocument("Liberation Sans", new PdfPageWriter.Zones("{{logo}}", null, null, null, null));
        d2.picture(png.toByteArray(), 40f, 40f, DocxDocument.Align.LEFT);
        assertThat(BillingDocxTest.parts(d2.save("T", "A", DocumentLanguage.EN))).doesNotContainKey("word/_rels/header1.xml.rels");

        DocxDocument d3 = new DocxDocument("Liberation Sans", new PdfPageWriter.Zones(null, null, null, null, "Header Right"));
        assertThat(BillingDocxTest.parts(d3.save("T", "A", DocumentLanguage.EN))).containsKey("word/header1.xml");

        assertThat(DocxDocument.escape("a\tb\u0001c\uFFFE\uFFFFd")).isEqualTo("a\tbcd");
    }

    @Test
    void billingPageCoversBlankHeaderInvalidAccentBlockStylesClassicNoIbanAndQuoteCurrency() {
        dev.swirlit.indezy.model.InvoiceSeller seller = new dev.swirlit.indezy.model.InvoiceSeller();
        seller.setName("Acme Consulting");
        seller.setHeader("   ");
        seller.setAddress("10 rue A\n   \n75001 Paris");
        seller.setAccentColor("invalid");
        seller.setTheme(dev.swirlit.indezy.model.enums.DocumentTheme.CLASSIC);
        seller.setIban(null);

        dev.swirlit.indezy.model.InvoiceBuyer buyer = new dev.swirlit.indezy.model.InvoiceBuyer();
        buyer.setName("Client SA");
        buyer.setAddress("20 avenue B");

        dev.swirlit.indezy.model.InvoiceLine line = new dev.swirlit.indezy.model.InvoiceLine();
        line.setDescription("Audit");
        line.setQuantity(BigDecimal.ONE);
        line.setUnitPrice(new BigDecimal("1000"));
        line.setVatRate(new BigDecimal("20"));

        dev.swirlit.indezy.model.Quote quote = new dev.swirlit.indezy.model.Quote();
        quote.setNumber("D2026-001");
        quote.setIssueDate(LocalDate.of(2026, 10, 15));
        quote.setValidUntil(LocalDate.of(2026, 11, 15));
        quote.setLanguage(DocumentLanguage.FR);
        quote.setLines(List.of(line));
        quote.setNotes("Grey right-aligned framed note");

        // Classic theme without IBAN + default currencyCode() on QuotePage
        QuotePdfRenderer quoteRenderer = new QuotePdfRenderer();
        assertThat(quoteRenderer.render(quote, seller, buyer, null, null)).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));

        // BlockStyle with GREY color, RIGHT align, framed-only, shaded-only, and oversized (>1 page) block where whole==false
        seller.setTheme(dev.swirlit.indezy.model.enums.DocumentTheme.SIMPLE);
        seller.setBlockStyles("{\"NOTES\":{\"color\":\"GREY\",\"align\":\"RIGHT\",\"framed\":true,\"shaded\":false,\"size\":\"LARGE\"}," +
            "\"MENTIONS\":{\"color\":\"TEXT\",\"align\":\"LEFT\",\"framed\":false,\"shaded\":true,\"size\":\"SMALL\"}}");
        assertThat(quoteRenderer.render(quote, seller, buyer, null, null)).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));

        // Huge notes block taller than 1 page exercises whole == false on both shaded and framed guards
        seller.setBlockStyles("{\"NOTES\":{\"color\":\"GREY\",\"align\":\"RIGHT\",\"framed\":true,\"shaded\":true,\"size\":\"LARGE\"}}");
        quote.setNotes("Long legal note paragraph. ".repeat(350));
        assertThat(quoteRenderer.render(quote, seller, buyer, null, null)).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));

        // Cover BillingPage ACCENT color, CENTER align, and unboxed (framed=false, shaded=false) oversized block
        seller.setAccentColor("#1F4E79");
        seller.setBlockStyles("{\"NOTES\":{\"color\":\"ACCENT\",\"align\":\"CENTER\",\"framed\":false,\"shaded\":false,\"size\":\"NORMAL\"}}");
        quote.setNotes("Centered accent paragraph. ".repeat(350));
        assertThat(quoteRenderer.render(quote, seller, buyer, null, null)).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));

        // Cover BillingPage TEXT color, LEFT align, shaded-only short & oversized, and framed-only oversized
        seller.setBlockStyles("{\"NOTES\":{\"color\":\"TEXT\",\"align\":\"LEFT\",\"framed\":false,\"shaded\":true,\"size\":\"NORMAL\"}}");
        quote.setNotes("Short shaded note.");
        assertThat(quoteRenderer.render(quote, seller, buyer, null, null)).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));
        quote.setNotes("Oversized shaded note. ".repeat(350));
        assertThat(quoteRenderer.render(quote, seller, buyer, null, null)).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));
        seller.setBlockStyles("{\"NOTES\":{\"color\":\"TEXT\",\"align\":\"LEFT\",\"framed\":true,\"shaded\":false,\"size\":\"NORMAL\"}}");
        assertThat(quoteRenderer.render(quote, seller, buyer, null, null)).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));
    }

    @Test
    void companyHeaderCoversAccentColorBlankContactAndPackedLineOverflow() throws Exception {
        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument()) {
            var regular = org.apache.pdfbox.pdmodel.font.PDType0Font.load(doc, new java.io.ByteArrayInputStream(PdfFonts.read(PdfFonts.REGULAR)));
            var bold = org.apache.pdfbox.pdmodel.font.PDType0Font.load(doc, new java.io.ByteArrayInputStream(PdfFonts.read(PdfFonts.BOLD)));
            try (PdfPageWriter writer = new PdfPageWriter(doc, org.apache.pdfbox.pdmodel.common.PDRectangle.A4, regular, bold)) {
                ActivityReportDocument.Company company = new ActivityReportDocument.Company(
                    "Acme Conseil SAS",
                    List.of(
                        "123 Avenue des Champs-Élysées Bâtiment Principal",
                        "Escalier B — 4ème étage — Porte Droite",
                        "75008 Paris Cedex 08 France Métropolitaine",
                        "RCS Paris B 552 100 554 — Capital 50 000 €",
                        "TVA Intracommunautaire FR40552100554"),
                    List.of("SIRET 55210055400012"),
                    null,
                    "   ",
                    "#1F4E79", null, null, null, null, null, null);
                CompanyHeader.write(writer, company, null, List.of(
                    new CompanyHeader.Right("CRA OCTOBRE 2026", true, 12f, 12f),
                    new CompanyHeader.Right("Mission Java", false, 9f, 24f)), 40f);
            }
            assertThat(doc.getNumberOfPages()).isEqualTo(1);
        }
    }

    @Test
    void coversBatch26aCompanyHeaderOverflowReceiptEqualsPdfLanguageAndDocxTemplateDispatch() throws Exception {
        // CompanyHeader: > COMPANY_LINES (3) triggers overflow joining on L103
        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument()) {
            var regular = org.apache.pdfbox.pdmodel.font.PDType0Font.load(doc, new java.io.ByteArrayInputStream(PdfFonts.read(PdfFonts.REGULAR)));
            var bold = org.apache.pdfbox.pdmodel.font.PDType0Font.load(doc, new java.io.ByteArrayInputStream(PdfFonts.read(PdfFonts.BOLD)));
            try (PdfPageWriter writer = new PdfPageWriter(doc, org.apache.pdfbox.pdmodel.common.PDRectangle.A4, regular, bold)) {
                ActivityReportDocument.Company crowded = new ActivityReportDocument.Company(
                    "Acme", List.of("100000000000000000000000000000000000000000000000000000000000",
                        "200000000000000000000000000000000000000000000000000000000000",
                        "300000000000000000000000000000000000000000000000000000000000",
                        "400000000000000000000000000000000000000000000000000000000000"),
                    List.of(), null, "contact@acme.test", null, null, null, null, null, null, null);
                CompanyHeader.write(writer, crowded, null, List.of(new CompanyHeader.Right("CRA", true, 12f, 12f)), 40f);
            }
            // PdfLanguage with existing PDViewerPreferences
            doc.getDocumentCatalog().setViewerPreferences(
                new org.apache.pdfbox.pdmodel.interactive.viewerpreferences.PDViewerPreferences(new org.apache.pdfbox.cos.COSDictionary()));
            PdfLanguage.declare(doc, DocumentLanguage.EN);
            assertThat(doc.getDocumentCatalog().getLanguage()).isEqualTo("en");
        }

        // ExpenseReportDocument.Receipt.equals permutations
        var r1 = new ExpenseReportDocument.Receipt("image/png", new byte[] {1, 2});
        assertThat(r1.equals("not-a-receipt")).isFalse();
        assertThat(r1.equals(new ExpenseReportDocument.Receipt("image/jpeg", new byte[] {1, 2}))).isFalse();
        assertThat(r1.equals(new ExpenseReportDocument.Receipt("image/png", new byte[] {1, 3}))).isFalse();

        // InvoicePdfRenderer.renderDocx with a non-PDF Word template exercises DocxTemplate.fill branch
        DocxDocument tpl = new DocxDocument("Liberation Sans", (String) null);
        tpl.paragraph("Facture {{document.number}}", false, DocxDocument.BODY, DocxDocument.Align.LEFT);
        byte[] docxTemplate = tpl.save("Tpl", "Indezy", DocumentLanguage.FR);
        dev.swirlit.indezy.model.Invoice inv = new dev.swirlit.indezy.model.Invoice();
        inv.setNumber("F2026-0099");
        inv.setStatus(dev.swirlit.indezy.model.enums.InvoiceStatus.ISSUED);
        inv.setLanguage(DocumentLanguage.FR);
        inv.setIssueDate(LocalDate.of(2026, 11, 1));
        inv.setDueDate(LocalDate.of(2026, 12, 1));
        inv.setLines(List.of(new dev.swirlit.indezy.model.InvoiceLine("Audit", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO)));
        dev.swirlit.indezy.model.InvoiceSeller seller = new dev.swirlit.indezy.model.InvoiceSeller();
        seller.setName("Acme");
        dev.swirlit.indezy.model.InvoiceBuyer buyer = new dev.swirlit.indezy.model.InvoiceBuyer();
        buyer.setName("Client");
        assertThat(new InvoicePdfRenderer().renderDocx(inv, seller, buyer, docxTemplate)).isNotEmpty();
    }

    @Test
    void coversBatch29aBillingPageAndDossierPageBranches() throws Exception {
        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument()) {
            var regular = org.apache.pdfbox.pdmodel.font.PDType0Font.load(doc, new java.io.ByteArrayInputStream(PdfFonts.read(PdfFonts.REGULAR)));
            var bold = org.apache.pdfbox.pdmodel.font.PDType0Font.load(doc, new java.io.ByteArrayInputStream(PdfFonts.read(PdfFonts.BOLD)));
            try (PdfPageWriter writer = new PdfPageWriter(doc, org.apache.pdfbox.pdmodel.common.PDRectangle.A4, regular, bold)) {
                dev.swirlit.indezy.model.Quote quote = new dev.swirlit.indezy.model.Quote();
                quote.setLanguage(DocumentLanguage.FR);
                quote.setNumber("D2026-01");
                dev.swirlit.indezy.model.InvoiceSeller seller = new dev.swirlit.indezy.model.InvoiceSeller();
                seller.setName("Acme");
                dev.swirlit.indezy.model.InvoiceBuyer buyer = new dev.swirlit.indezy.model.InvoiceBuyer();
                buyer.setName("Client");
                QuotePage page = new QuotePage(writer, quote, seller, buyer, 30, null, false);
                assertThat(page.currencyCode()).isEqualTo("EUR");

                // Shaded-only (framed=false, shaded=true) + GREY color + RIGHT align
                var greyRightShaded = new dev.swirlit.indezy.model.BlockStyle(
                    dev.swirlit.indezy.model.BlockStyle.Size.SMALL,
                    dev.swirlit.indezy.model.BlockStyle.Align.RIGHT,
                    false, true,
                    dev.swirlit.indezy.model.BlockStyle.Color.GREY,
                    false,
                    dev.swirlit.indezy.model.BlockStyle.Family.DOCUMENT);
                org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                    page, "styled", "Notes", List.of("Mentions grises alignées à droite"), greyRightShaded);

                // Tall shaded+framed block exceeding page height (whole == false on L482 & L500)
                var tallBox = new dev.swirlit.indezy.model.BlockStyle(
                    dev.swirlit.indezy.model.BlockStyle.Size.LARGE,
                    dev.swirlit.indezy.model.BlockStyle.Align.LEFT,
                    true, true,
                    dev.swirlit.indezy.model.BlockStyle.Color.TEXT,
                    false,
                    dev.swirlit.indezy.model.BlockStyle.Family.DOCUMENT);
                List<String> manyLines = new java.util.ArrayList<>();
                for (int i = 0; i < 80; i++) {
                    manyLines.add("Ligne longue de conditions générales numéro " + i + " pour dépasser la hauteur d'une page A4.");
                }
                org.springframework.test.util.ReflectionTestUtils.invokeMethod(page, "styled", "CGV", manyLines, tallBox);
            }
            assertThat(doc.getNumberOfPages()).isGreaterThan(1);
        }

        // DossierPage: 3-arg constructor, MODERN multi-page with CONTACT + invalid photo bytes, capitalized("")
        List<dev.swirlit.indezy.dto.DossierDto.Mission> missions = new java.util.ArrayList<>();
        for (int i = 0; i < 14; i++) {
            missions.add(new dev.swirlit.indezy.dto.DossierDto.Mission(
                "Lead Java #" + i, "Client " + i, LocalDate.of(2024, 1, 1), LocalDate.of(2024, 6, 1),
                "Conception d'architecture distribuée haute disponibilité et optimisation JVM " + "x ".repeat(40),
                "Java, Spring, Kafka"));
        }
        var dossier = new dev.swirlit.indezy.dto.DossierDto(
            "Ada Lovelace", "Principal Engineer", "Paris", List.of("ada@example.com", "+33 6 00 00 00 00"),
            "Architecte Java expérimentée.", List.of(new dev.swirlit.indezy.dto.DossierDto.Skill("Java", null, null)),
            List.of("Français", "Anglais"), List.of("AWS Certified"), missions, List.of(),
            List.of(new dev.swirlit.indezy.dto.DossierDto.Education("Polytechnique", "Ingénieur", 2010, 2015)),
            "Immédiate", 800);

        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument()) {
            var regular = org.apache.pdfbox.pdmodel.font.PDType0Font.load(doc, new java.io.ByteArrayInputStream(PdfFonts.read(PdfFonts.REGULAR)));
            var bold = org.apache.pdfbox.pdmodel.font.PDType0Font.load(doc, new java.io.ByteArrayInputStream(PdfFonts.read(PdfFonts.BOLD)));
            try (PdfPageWriter writer = new PdfPageWriter(doc, org.apache.pdfbox.pdmodel.common.PDRectangle.A4, regular, bold)) {
                new DossierPage(writer, dossier, DocumentLanguage.FR).write(LocalDate.of(2026, 6, 15));
            }
            assertThat(doc.getNumberOfPages()).isGreaterThan(1);
        }

        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument()) {
            var regular = org.apache.pdfbox.pdmodel.font.PDType0Font.load(doc, new java.io.ByteArrayInputStream(PdfFonts.read(PdfFonts.REGULAR)));
            var bold = org.apache.pdfbox.pdmodel.font.PDType0Font.load(doc, new java.io.ByteArrayInputStream(PdfFonts.read(PdfFonts.BOLD)));
            try (PdfPageWriter writer = new PdfPageWriter(doc, org.apache.pdfbox.pdmodel.common.PDRectangle.A4, regular, bold)) {
                DossierLook modernBadPhoto = new DossierLook(
                    dev.swirlit.indezy.model.enums.DossierStyle.MODERN, "#1F4E79", new byte[] {1, 2, 3, 4});
                new DossierPage(writer, dossier, DocumentLanguage.FR, modernBadPhoto).write(LocalDate.of(2026, 6, 15));
            }
            assertThat(doc.getNumberOfPages()).isGreaterThan(1);
        }
        assertThat((String) org.springframework.test.util.ReflectionTestUtils.invokeMethod(
            DossierPage.class, "capitalized", "", DocumentLanguage.FR)).isEmpty();
    }
}
