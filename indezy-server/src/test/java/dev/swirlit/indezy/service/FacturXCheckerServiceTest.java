package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.media.MalwareScanner;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDMetadata;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FacturXCheckerServiceTest {

    @Mock
    private MalwareScanner malwareScanner;

    private FacturXCheckerService service;

    @BeforeEach
    void setUp() {
        service = new FacturXCheckerService(malwareScanner);
        lenient().when(malwareScanner.scan(any())).thenReturn(Optional.empty());
    }

    private static byte[] buildPdf(int pages, boolean pdfA3, String embeddedName, String xml, String text) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                PDPage page = new PDPage();
                doc.addPage(page);
                if (i == 0 && text != null && !text.isEmpty()) {
                    try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                        cs.beginText();
                        cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
                        cs.newLineAtOffset(40, 700);
                        cs.showText(text);
                        cs.endText();
                    }
                }
            }
            if (pdfA3) {
                String xmp = "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><pdfaid:part>3</pdfaid:part></x:xmpmeta>";
                doc.getDocumentCatalog().setMetadata(new PDMetadata(doc,
                    new ByteArrayInputStream(xmp.getBytes(StandardCharsets.UTF_8))));
            }
            if (embeddedName != null && xml != null) {
                PDComplexFileSpecification fs = new PDComplexFileSpecification();
                fs.setFile(embeddedName);
                PDEmbeddedFile ef = new PDEmbeddedFile(doc, new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
                fs.setEmbeddedFile(ef);
                PDEmbeddedFilesNameTreeNode tree = new PDEmbeddedFilesNameTreeNode();
                tree.setNames(Map.of(embeddedName, fs));
                PDDocumentNameDictionary names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
                names.setEmbeddedFiles(tree);
                doc.getDocumentCatalog().setNames(names);
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static String ciiXml(String profileUrn, String ht, String vat, String ttc) {
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <rsm:CrossIndustryInvoice
              xmlns:rsm="urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100"
              xmlns:ram="urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100"
              xmlns:udt="urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100">
              <rsm:ExchangedDocumentContext>
                <ram:GuidelineSpecifiedDocumentContextParameter>
                  <ram:ID>%s</ram:ID>
                </ram:GuidelineSpecifiedDocumentContextParameter>
              </rsm:ExchangedDocumentContext>
              <rsm:ExchangedDocument>
                <ram:ID>F2026-0042</ram:ID>
                <ram:IssueDateTime><udt:DateTimeString>20260615</udt:DateTimeString></ram:IssueDateTime>
              </rsm:ExchangedDocument>
              <rsm:SupplyChainTradeTransaction>
                <ram:ApplicableHeaderTradeAgreement>
                  <ram:SellerTradeParty>
                    <ram:Name>Swirl SASU</ram:Name>
                    <ram:SpecifiedTaxRegistration><ram:ID>FR12345678901</ram:ID></ram:SpecifiedTaxRegistration>
                  </ram:SellerTradeParty>
                  <ram:BuyerTradeParty><ram:Name>Client SA</ram:Name></ram:BuyerTradeParty>
                </ram:ApplicableHeaderTradeAgreement>
                <ram:ApplicableHeaderTradeSettlement>
                  <ram:InvoiceCurrencyCode>EUR</ram:InvoiceCurrencyCode>
                  <ram:SpecifiedTradePaymentTerms>
                    <ram:DueDateDateTime><udt:DateTimeString>20260715</udt:DateTimeString></ram:DueDateDateTime>
                  </ram:SpecifiedTradePaymentTerms>
                  <ram:SpecifiedTradeSettlementHeaderMonetarySummation>
                    <ram:TaxBasisTotalAmount>%s</ram:TaxBasisTotalAmount>
                    <ram:TaxTotalAmount>%s</ram:TaxTotalAmount>
                    <ram:GrandTotalAmount>%s</ram:GrandTotalAmount>
                  </ram:SpecifiedTradeSettlementHeaderMonetarySummation>
                </ram:ApplicableHeaderTradeSettlement>
              </rsm:SupplyChainTradeTransaction>
            </rsm:CrossIndustryInvoice>
            """.formatted(profileUrn, ht, vat, ttc);
    }

    @Test
    void rejectsInvalidInputsMalwareCorruptAndTooManyPages() throws Exception {
        assertThatThrownBy(() -> service.check(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.check(new byte[0])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.check(new byte[FacturXCheckerService.MAX_BYTES + 1]))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.check("NOTPDF".getBytes(StandardCharsets.UTF_8)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.check("%PDF-corrupted".getBytes(StandardCharsets.UTF_8)))
            .isInstanceOf(IllegalArgumentException.class);

        byte[] tooMany = buildPdf(FacturXCheckerService.MAX_PAGES + 1, false, null, null, null);
        assertThatThrownBy(() -> service.check(tooMany)).isInstanceOf(IllegalArgumentException.class);

        byte[] valid = buildPdf(1, false, null, null, "Hello");
        when(malwareScanner.scan(any())).thenReturn(Optional.of("EICAR"));
        assertThatThrownBy(() -> service.check(valid)).isInstanceOf(InvalidStateException.class);
    }

    @Test
    void checksCompliantFacturXAllProfilesMathMismatchXxeAndPlainPdf() throws Exception {
        String mentions = "TVA 20% - Penalite retard de paiement L441-10 - Indemnite forfaitaire 40 EUR recouvrement";
        byte[] okPdf = buildPdf(1, true, "factur-x.xml",
            ciiXml("urn:cen.eu:en16931:2017", "1000.00", "200.00", "1200.00"), mentions);
        FacturXCheckerService.CheckReport ok = service.check(okPdf);
        assertThat(ok.overallStatus()).isEqualTo("PASS");
        assertThat(ok.pdfA3()).isTrue();
        assertThat(ok.hasFacturXml()).isTrue();
        assertThat(ok.detectedProfile()).isEqualTo("EN 16931");
        assertThat(ok.extracted().invoiceNumber()).isEqualTo("F2026-0042");
        assertThat(ok.extracted().toString()).contains("EUR");

        // Other profiles: EXTENDED, BASIC WL, BASIC, MINIMUM, custom URN + math mismatch
        assertThat(service.check(buildPdf(1, false, "zugferd-invoice.xml",
            ciiXml("urn:factur-x.eu:1p0:extended", "100", "20", "999"), "")).overallStatus()).isEqualTo("FAIL");
        assertThat(service.check(buildPdf(1, false, "factur-x.xml",
            ciiXml("urn:factur-x.eu:1p0:basicwl", "100", "", "100"), mentions)).detectedProfile()).isEqualTo("BASIC WL");
        assertThat(service.check(buildPdf(1, false, "factur-x.xml",
            ciiXml("urn:factur-x.eu:1p0:basic", "bad", "0", "100"), mentions)).detectedProfile()).isEqualTo("BASIC");
        assertThat(service.check(buildPdf(1, false, "factur-x.xml",
            ciiXml("urn:factur-x.eu:1p0:minimum", "100", "0", "100"), mentions)).detectedProfile()).isEqualTo("MINIMUM");
        assertThat(service.check(buildPdf(1, false, "custom.xml",
            ciiXml("urn:custom:profile", "100", "0", "100"), mentions)).detectedProfile()).isEqualTo("urn:custom:profile");

        // XXE / malformed XML blocked safely
        String xxe = "<!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><root>&xxe;</root>";
        FacturXCheckerService.CheckReport xxeReport = service.check(buildPdf(1, false, "factur-x.xml", xxe, ""));
        assertThat(xxeReport.overallStatus()).isEqualTo("FAIL");
        assertThat(xxeReport.checks()).anyMatch(c -> "XML_WELL_FORMED".equals(c.code()) && "FAIL".equals(c.status()));

        // Plain PDF without embedded XML
        FacturXCheckerService.CheckReport plain = service.check(buildPdf(1, false, null, null, "Plain document"));
        assertThat(plain.overallStatus()).isEqualTo("FAIL");
        assertThat(plain.hasFacturXml()).isFalse();
    }

    @Test
    void extractsFacturXmlFromMultiLevelEmbeddedFilesNameTree() throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            PDComplexFileSpecification fs = new PDComplexFileSpecification();
            fs.setFile("factur-x.xml");
            fs.setEmbeddedFile(new PDEmbeddedFile(doc, new ByteArrayInputStream(
                ciiXml("urn:cen.eu:en16931:2017", "500.00", "100.00", "600.00").getBytes(StandardCharsets.UTF_8))));
            PDEmbeddedFilesNameTreeNode child = new PDEmbeddedFilesNameTreeNode();
            child.setNames(Map.of("factur-x.xml", fs));
            PDEmbeddedFilesNameTreeNode root = new PDEmbeddedFilesNameTreeNode();
            root.setKids(java.util.List.of(child));
            PDDocumentNameDictionary names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
            names.setEmbeddedFiles(root);
            doc.getDocumentCatalog().setNames(names);
            doc.save(out);

            FacturXCheckerService.CheckReport report = service.check(out.toByteArray());
            assertThat(report.hasFacturXml()).isTrue();
            assertThat(report.detectedProfile()).isEqualTo("EN 16931");
            assertThat(report.extracted().totalTtc()).isEqualTo("600.00");
        }
    }

    @Test
    void coversWarnOverallAttributePdfA3UnknownProfileMissingFieldsAndNonXmlAttachments() throws Exception {
        // Valid XML + math, but no PDF/A-3 and missing French legal mentions -> overall WARN
        byte[] warnPdf = buildPdf(1, false, "factur-x.xml",
            ciiXml("urn:cen.eu:en16931:2017", "200.00", "40.00", "240.00"), "Invoice without mentions");
        FacturXCheckerService.CheckReport warn = service.check(warnPdf);
        assertThat(warn.overallStatus()).isEqualTo("WARN");
        assertThat(warn.checks()).anyMatch(c -> "FR_LATE_PENALTIES".equals(c.code()) && "WARN".equals(c.status()));
        assertThat(warn.checks()).anyMatch(c -> "FR_RECOVERY_40".equals(c.code()) && "WARN".equals(c.status()));
        assertThat(warn.checks()).anyMatch(c -> "FR_VAT_MENTION".equals(c.code()) && "WARN".equals(c.status()));

        // Alternative legal keywords (late payment, d441-5, autoliquidation) + attribute-style pdfaid:part="3" + empty profile/fields
        String minimalXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rsm:CrossIndustryInvoice
              xmlns:rsm="urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100"
              xmlns:ram="urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100">
              <rsm:ExchangedDocument><ram:ID></ram:ID></rsm:ExchangedDocument>
            </rsm:CrossIndustryInvoice>
            """;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
                cs.newLineAtOffset(40, 700);
                cs.showText("Autoliquidation - Late payment - 40 EUR D441-5");
                cs.endText();
            }
            String attrXmp = "<rdf:Description pdfaid:part=\"3\"/>";
            doc.getDocumentCatalog().setMetadata(new PDMetadata(doc,
                new ByteArrayInputStream(attrXmp.getBytes(StandardCharsets.UTF_8))));
            PDComplexFileSpecification txtFs = new PDComplexFileSpecification();
            txtFs.setFile("readme.txt");
            txtFs.setEmbeddedFile(new PDEmbeddedFile(doc, new ByteArrayInputStream("hi".getBytes(StandardCharsets.UTF_8))));
            PDComplexFileSpecification xmlFs = new PDComplexFileSpecification();
            xmlFs.setFile("factur-x.xml");
            xmlFs.setEmbeddedFile(new PDEmbeddedFile(doc, new ByteArrayInputStream(minimalXml.getBytes(StandardCharsets.UTF_8))));
            PDEmbeddedFilesNameTreeNode emptyChild = new PDEmbeddedFilesNameTreeNode();
            emptyChild.setNames(Map.of("readme.txt", txtFs));
            PDEmbeddedFilesNameTreeNode xmlChild = new PDEmbeddedFilesNameTreeNode();
            xmlChild.setNames(Map.of("factur-x.xml", xmlFs));
            PDEmbeddedFilesNameTreeNode root = new PDEmbeddedFilesNameTreeNode();
            root.setKids(java.util.List.of(emptyChild, xmlChild));
            PDDocumentNameDictionary names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
            names.setEmbeddedFiles(root);
            doc.getDocumentCatalog().setNames(names);
            doc.save(out);

            FacturXCheckerService.CheckReport report = service.check(out.toByteArray());
            assertThat(report.pdfA3()).isTrue();
            assertThat(report.detectedProfile()).isEqualTo("UNKNOWN");
            assertThat(report.checks()).anyMatch(c -> "XML_CORE_FIELDS".equals(c.code()) && "WARN".equals(c.status()));
            assertThat(report.checks()).anyMatch(c -> "MATH_CONSISTENCY".equals(c.code()) && "FAIL".equals(c.status()));
            assertThat(report.checks()).anyMatch(c -> "FR_LATE_PENALTIES".equals(c.code()) && "PASS".equals(c.status()));
            assertThat(report.checks()).anyMatch(c -> "FR_RECOVERY_40".equals(c.code()) && "PASS".equals(c.status()));
            assertThat(report.checks()).anyMatch(c -> "FR_VAT_MENTION".equals(c.code()) && "PASS".equals(c.status()));
        }
    }

    @Test
    void matchesInvoiceCurrencyTaxTotalAndPrefersFacturXmlOverOtherXmlAttachments() throws Exception {
        // Foreign-currency USD invoice with EUR accounting tax listed BEFORE USD invoice tax
        String usdXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rsm:CrossIndustryInvoice
              xmlns:rsm="urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100"
              xmlns:ram="urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100"
              xmlns:udt="urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100">
              <rsm:ExchangedDocumentContext>
                <ram:GuidelineSpecifiedDocumentContextParameter>
                  <ram:ID>urn:cen.eu:en16931:2017</ram:ID>
                </ram:GuidelineSpecifiedDocumentContextParameter>
              </rsm:ExchangedDocumentContext>
              <rsm:ExchangedDocument>
                <ram:ID>F2026-USD1</ram:ID>
                <ram:IssueDateTime><udt:DateTimeString>20260615</udt:DateTimeString></ram:IssueDateTime>
              </rsm:ExchangedDocument>
              <rsm:SupplyChainTradeTransaction>
                <ram:ApplicableHeaderTradeAgreement>
                  <ram:SellerTradeParty><ram:Name>Swirl</ram:Name></ram:SellerTradeParty>
                  <ram:BuyerTradeParty><ram:Name>US Corp</ram:Name></ram:BuyerTradeParty>
                </ram:ApplicableHeaderTradeAgreement>
                <ram:ApplicableHeaderTradeSettlement>
                  <ram:InvoiceCurrencyCode>USD</ram:InvoiceCurrencyCode>
                  <ram:SpecifiedTradeSettlementHeaderMonetarySummation>
                    <ram:TaxBasisTotalAmount>1000.00</ram:TaxBasisTotalAmount>
                    <ram:TaxTotalAmount currencyID="EUR">180.00</ram:TaxTotalAmount>
                    <ram:TaxTotalAmount currencyID="USD">200.00</ram:TaxTotalAmount>
                    <ram:GrandTotalAmount>1200.00</ram:GrandTotalAmount>
                  </ram:SpecifiedTradeSettlementHeaderMonetarySummation>
                </ram:ApplicableHeaderTradeSettlement>
              </rsm:SupplyChainTradeTransaction>
            </rsm:CrossIndustryInvoice>
            """;

        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            // Put an unrelated XML attachment alphabetically BEFORE factur-x.xml
            PDComplexFileSpecification otherXml = new PDComplexFileSpecification();
            otherXml.setFile("aaa-metadata.xml");
            otherXml.setEmbeddedFile(new PDEmbeddedFile(doc, new ByteArrayInputStream("<meta/>".getBytes(StandardCharsets.UTF_8))));
            PDComplexFileSpecification facturXml = new PDComplexFileSpecification();
            facturXml.setFile("factur-x.xml");
            facturXml.setEmbeddedFile(new PDEmbeddedFile(doc, new ByteArrayInputStream(usdXml.getBytes(StandardCharsets.UTF_8))));

            java.util.Map<String, PDComplexFileSpecification> entries = new java.util.LinkedHashMap<>();
            entries.put("aaa-metadata.xml", otherXml);
            entries.put("factur-x.xml", facturXml);
            PDEmbeddedFilesNameTreeNode tree = new PDEmbeddedFilesNameTreeNode();
            tree.setNames(entries);
            PDDocumentNameDictionary names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
            names.setEmbeddedFiles(tree);
            doc.getDocumentCatalog().setNames(names);
            doc.save(out);

            FacturXCheckerService.CheckReport report = service.check(out.toByteArray());
            assertThat(report.detectedProfile()).isEqualTo("EN 16931");
            assertThat(report.extracted().currency()).isEqualTo("USD");
            assertThat(report.extracted().totalVat()).isEqualTo("200.00");
            assertThat(report.checks()).anyMatch(c -> "MATH_CONSISTENCY".equals(c.code()) && "PASS".equals(c.status()));
        }
    }

    @Test
    void detectsFacturXmlWhenNameTreeKeyIsGenericAliasLikeAF1() throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            PDComplexFileSpecification fs = new PDComplexFileSpecification();
            fs.setFile("factur-x.xml");
            fs.setFileUnicode("factur-x.xml");
            fs.setEmbeddedFile(new PDEmbeddedFile(doc, new ByteArrayInputStream(
                ciiXml("urn:cen.eu:en16931:2017:compliant:factur-x:comfort", "300.00", "60.00", "360.00")
                    .getBytes(StandardCharsets.UTF_8))));
            PDEmbeddedFilesNameTreeNode tree = new PDEmbeddedFilesNameTreeNode();
            tree.setNames(Map.of("AF1", fs));
            PDDocumentNameDictionary names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
            names.setEmbeddedFiles(tree);
            doc.getDocumentCatalog().setNames(names);
            doc.save(out);

            FacturXCheckerService.CheckReport report = service.check(out.toByteArray());
            assertThat(report.hasFacturXml()).isTrue();
            assertThat(report.detectedProfile()).isEqualTo("EN 16931");
            assertThat(report.extracted().totalTtc()).isEqualTo("360.00");
        }
    }

    @Test
    void detectsOfficialBasicProfileContainingEn16931AndRejectsZeroPagePdf() throws Exception {
        // Official Factur-X 1.0 BASIC URN includes "en16931" and must resolve to BASIC (not EN 16931)
        byte[] basicPdf = buildPdf(1, true, "xrechnung.xml",
            ciiXml("urn:cen.eu:en16931:2017#compliant#urn:factur-x.eu:1p0:basic", "100.00", "20.00", "120.00"),
            "TVA 20% - retard de paiement - 40 EUR indemnite");
        FacturXCheckerService.CheckReport basicReport = service.check(basicPdf);
        assertThat(basicReport.detectedProfile()).isEqualTo("BASIC");
        assertThat(basicReport.overallStatus()).isEqualTo("PASS");

        byte[] extendedPdf = buildPdf(1, true, "factur-x.xml",
            ciiXml("urn:cen.eu:en16931:2017#conformant#urn:factur-x.eu:1p0:extended", "100.00", "20.00", "120.00"),
            "TVA 20% - retard de paiement - 40 EUR indemnite");
        assertThat(service.check(extendedPdf).detectedProfile()).isEqualTo("EXTENDED");

        // 0-page PDF rejected cleanly
        byte[] emptyDoc = buildPdf(0, false, null, null, null);
        assertThatThrownBy(() -> service.check(emptyDoc))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("pages");
    }

    @Test
    void coversHeaderPrefixChecksNonPdfA3XmpMissingEmbeddedTreeAndLegalKeywordVariants() throws Exception {
        // Header magic byte negative branches
        for (byte[] bad : java.util.List.of(
            new byte[] {'%', 'P', 'D', 'F'},
            new byte[] {'%', 'X', 'D', 'F', '-'},
            new byte[] {'%', 'P', 'X', 'F', '-'},
            new byte[] {'%', 'P', 'D', 'X', '-'},
            new byte[] {'%', 'P', 'D', 'F', 'X'})) {
            assertThatThrownBy(() -> service.check(bad)).isInstanceOf(IllegalArgumentException.class);
        }

        // XMP metadata without pdfaid:part=3, names dict without embedded files, and alternative legal keywords (293 B, recovery, L441-10)
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
                cs.newLineAtOffset(40, 700);
                cs.showText("Art. 293 B - L441-10 - 40 EUR recovery");
                cs.endText();
            }
            doc.getDocumentCatalog().setMetadata(new PDMetadata(doc,
                new ByteArrayInputStream("<x:xmpmeta><pdfaid:part>1</pdfaid:part></x:xmpmeta>".getBytes(StandardCharsets.UTF_8))));
            doc.getDocumentCatalog().setNames(new PDDocumentNameDictionary(doc.getDocumentCatalog()));
            doc.save(out);

            FacturXCheckerService.CheckReport report = service.check(out.toByteArray());
            assertThat(report.pdfA3()).isFalse();
            assertThat(report.hasFacturXml()).isFalse();
            assertThat(report.checks()).anyMatch(c -> "FR_LATE_PENALTIES".equals(c.code()) && "PASS".equals(c.status()));
            assertThat(report.checks()).anyMatch(c -> "FR_RECOVERY_40".equals(c.code()) && "PASS".equals(c.status()));
            assertThat(report.checks()).anyMatch(c -> "FR_VAT_MENTION".equals(c.code()) && "PASS".equals(c.status()));
        }

        // Invalid currency code falls back to first TaxTotalAmount; missing TTC fails math; non-XML attachment + null embedded file skipped
        String badCurrencyMissingTtc = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rsm:CrossIndustryInvoice
              xmlns:rsm="urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100"
              xmlns:ram="urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100"
              xmlns:udt="urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100">
              <rsm:ExchangedDocument>
                <ram:ID>F1</ram:ID>
                <ram:IssueDateTime><udt:DateTimeString>20260615</udt:DateTimeString></ram:IssueDateTime>
              </rsm:ExchangedDocument>
              <rsm:SupplyChainTradeTransaction>
                <ram:ApplicableHeaderTradeAgreement>
                  <ram:SellerTradeParty><ram:Name>Seller</ram:Name></ram:SellerTradeParty>
                </ram:ApplicableHeaderTradeAgreement>
                <ram:ApplicableHeaderTradeSettlement>
                  <ram:InvoiceCurrencyCode>INVALID</ram:InvoiceCurrencyCode>
                  <ram:SpecifiedTradeSettlementHeaderMonetarySummation>
                    <ram:TaxBasisTotalAmount>100.00</ram:TaxBasisTotalAmount>
                    <ram:TaxTotalAmount>20.00</ram:TaxTotalAmount>
                  </ram:SpecifiedTradeSettlementHeaderMonetarySummation>
                </ram:ApplicableHeaderTradeSettlement>
              </rsm:SupplyChainTradeTransaction>
            </rsm:CrossIndustryInvoice>
            """;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            PDComplexFileSpecification emptySpec = new PDComplexFileSpecification();
            emptySpec.setFile("factur-x.xml");
            PDComplexFileSpecification xmlSpec = new PDComplexFileSpecification();
            xmlSpec.setFileUnicode("factur-x.xml");
            xmlSpec.setEmbeddedFile(new PDEmbeddedFile(doc, new ByteArrayInputStream(badCurrencyMissingTtc.getBytes(StandardCharsets.UTF_8))));
            java.util.Map<String, PDComplexFileSpecification> map = new java.util.LinkedHashMap<>();
            map.put("empty", emptySpec);
            map.put("other", xmlSpec);
            PDEmbeddedFilesNameTreeNode tree = new PDEmbeddedFilesNameTreeNode();
            tree.setNames(map);
            PDDocumentNameDictionary names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
            names.setEmbeddedFiles(tree);
            doc.getDocumentCatalog().setNames(names);
            doc.save(out);

            FacturXCheckerService.CheckReport report = service.check(out.toByteArray());
            assertThat(report.hasFacturXml()).isTrue();
            assertThat(report.extracted().totalVat()).isEqualTo("20.00");
            assertThat(report.checks()).anyMatch(c -> "XML_CORE_FIELDS".equals(c.code()) && "WARN".equals(c.status()));
            assertThat(report.checks()).anyMatch(c -> "MATH_CONSISTENCY".equals(c.code()) && "FAIL".equals(c.status()));
        }
    }

    @Test
    void coversCoreFieldCombinationsLegalKeywordsAndFileNameMatchingFallbacks() throws Exception {
        // Legal keyword variants: vat, 283-2, 259-1, pénalité, indemnité (accented), and 40 without recovery keyword
        assertThat(service.check(buildPdf(1, false, null, null, "VAT 20% - 40 EUR only"))
            .checks()).anyMatch(c -> "FR_VAT_MENTION".equals(c.code()) && "PASS".equals(c.status()))
            .anyMatch(c -> "FR_RECOVERY_40".equals(c.code()) && "WARN".equals(c.status()));
        assertThat(service.check(buildPdf(1, false, null, null, "Art 283-2 - penalite"))
            .checks()).anyMatch(c -> "FR_VAT_MENTION".equals(c.code()) && "PASS".equals(c.status()))
            .anyMatch(c -> "FR_LATE_PENALTIES".equals(c.code()) && "PASS".equals(c.status()));
        assertThat(service.check(buildPdf(1, false, null, null, "Art 259-1"))
            .checks()).anyMatch(c -> "FR_VAT_MENTION".equals(c.code()) && "PASS".equals(c.status()));

        // XML missing only buyerName (covers coreFields short-circuit on buyerName), plus attachment matched via spec.getFile() only
        String missingBuyer = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rsm:CrossIndustryInvoice
              xmlns:rsm="urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100"
              xmlns:ram="urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100"
              xmlns:udt="urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100">
              <rsm:ExchangedDocument>
                <ram:ID>F2</ram:ID>
                <ram:IssueDateTime><udt:DateTimeString>20260615</udt:DateTimeString></ram:IssueDateTime>
              </rsm:ExchangedDocument>
              <rsm:SupplyChainTradeTransaction>
                <ram:ApplicableHeaderTradeAgreement>
                  <ram:SellerTradeParty><ram:Name>Seller</ram:Name></ram:SellerTradeParty>
                </ram:ApplicableHeaderTradeAgreement>
                <ram:ApplicableHeaderTradeSettlement>
                  <ram:SpecifiedTradeSettlementHeaderMonetarySummation>
                    <ram:TaxBasisTotalAmount>100.00</ram:TaxBasisTotalAmount>
                    <ram:GrandTotalAmount>100.00</ram:GrandTotalAmount>
                  </ram:SpecifiedTradeSettlementHeaderMonetarySummation>
                </ram:ApplicableHeaderTradeSettlement>
              </rsm:SupplyChainTradeTransaction>
            </rsm:CrossIndustryInvoice>
            """;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            PDComplexFileSpecification fs = new PDComplexFileSpecification();
            fs.setFile("factur-x.xml");
            fs.setEmbeddedFile(new PDEmbeddedFile(doc, new ByteArrayInputStream(missingBuyer.getBytes(StandardCharsets.UTF_8))));
            PDEmbeddedFilesNameTreeNode tree = new PDEmbeddedFilesNameTreeNode();
            tree.setNames(Map.of("   ", fs));
            PDDocumentNameDictionary names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
            names.setEmbeddedFiles(tree);
            doc.getDocumentCatalog().setNames(names);
            doc.save(out);

            FacturXCheckerService.CheckReport report = service.check(out.toByteArray());
            assertThat(report.hasFacturXml()).isTrue();
            assertThat(report.checks()).anyMatch(c -> "XML_CORE_FIELDS".equals(c.code()) && "WARN".equals(c.status()));
        }

        // Deeply nested embedded file tree > 16 levels returns empty gracefully (depth guard)
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            PDEmbeddedFilesNameTreeNode current = new PDEmbeddedFilesNameTreeNode();
            for (int i = 0; i < 18; i++) {
                PDEmbeddedFilesNameTreeNode parent = new PDEmbeddedFilesNameTreeNode();
                parent.setKids(java.util.List.of(current));
                current = parent;
            }
            PDDocumentNameDictionary names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
            names.setEmbeddedFiles(current);
            doc.getDocumentCatalog().setNames(names);
            doc.save(out);
            assertThat(service.check(out.toByteArray()).hasFacturXml()).isFalse();
        }
    }

    @Test
    void coversRemainingCoreFieldsShortCircuitsAccentedIndemnityAndComfortProfile() throws Exception {
        // Accented "indemnité" + comfort-only URN without "en16931"
        byte[] comfortPdf = buildPdf(1, true, "factur-x.xml",
            ciiXml("urn:factur-x.eu:1p0:comfort", "100.00", "20.00", "120.00"),
            "TVA 20% - retard de paiement - 40 EUR indemnité");
        FacturXCheckerService.CheckReport comfort = service.check(comfortPdf);
        assertThat(comfort.detectedProfile()).isEqualTo("EN 16931");
        assertThat(comfort.checks()).anyMatch(c -> "FR_RECOVERY_40".equals(c.code()) && "PASS".equals(c.status()));

        // Missing issueDate only, missing sellerName only, and missing ttc only
        String noDate = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rsm:CrossIndustryInvoice xmlns:rsm="urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100"
              xmlns:ram="urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100">
              <rsm:ExchangedDocument><ram:ID>F1</ram:ID></rsm:ExchangedDocument>
            </rsm:CrossIndustryInvoice>""";
        String noSeller = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rsm:CrossIndustryInvoice xmlns:rsm="urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100"
              xmlns:ram="urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100"
              xmlns:udt="urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100">
              <rsm:ExchangedDocument><ram:ID>F1</ram:ID>
                <ram:IssueDateTime><udt:DateTimeString>20260615</udt:DateTimeString></ram:IssueDateTime>
              </rsm:ExchangedDocument>
            </rsm:CrossIndustryInvoice>""";
        String noTtc = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rsm:CrossIndustryInvoice xmlns:rsm="urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100"
              xmlns:ram="urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100"
              xmlns:udt="urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100">
              <rsm:ExchangedDocument><ram:ID>F1</ram:ID>
                <ram:IssueDateTime><udt:DateTimeString>20260615</udt:DateTimeString></ram:IssueDateTime>
              </rsm:ExchangedDocument>
              <rsm:SupplyChainTradeTransaction><ram:ApplicableHeaderTradeAgreement>
                <ram:SellerTradeParty><ram:Name>S</ram:Name></ram:SellerTradeParty>
                <ram:BuyerTradeParty><ram:Name>B</ram:Name></ram:BuyerTradeParty>
              </ram:ApplicableHeaderTradeAgreement></rsm:SupplyChainTradeTransaction>
            </rsm:CrossIndustryInvoice>""";
        for (String xml : java.util.List.of(noDate, noSeller, noTtc)) {
            assertThat(service.check(buildPdf(1, false, "factur-x.xml", xml, "")).checks())
                .anyMatch(c -> "XML_CORE_FIELDS".equals(c.code()) && "WARN".equals(c.status()));
        }
    }

    @Test
    void readBoundedRejectsOversizedDecompressedStream() throws Exception {
        byte[] small = "hello".getBytes(StandardCharsets.UTF_8);
        assertThat(FacturXCheckerService.readBounded(new ByteArrayInputStream(small), 10)).isEqualTo(small);
        assertThatThrownBy(() -> FacturXCheckerService.readBounded(new ByteArrayInputStream(new byte[32]), 16))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("maximum allowed size");
    }
}
