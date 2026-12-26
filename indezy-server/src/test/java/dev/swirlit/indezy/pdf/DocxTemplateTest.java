package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class DocxTemplateTest {

    /** A template laid out in a word processor (LibreOffice), lacking the legal mentions. */
    public static byte[] template() throws IOException {
        try (InputStream input = Objects.requireNonNull(DocxTemplateTest.class.getResourceAsStream("/documents/modele-facture.docx"))) {
            return input.readAllBytes();
        }
    }

    static Invoice invoice() {
        Invoice invoice = new Invoice();
        invoice.setStatus(InvoiceStatus.ISSUED);
        invoice.setLanguage(DocumentLanguage.FR);
        invoice.setNumber("F2026-0007");
        invoice.setIssueDate(LocalDate.of(2026, 12, 1));
        invoice.setDueDate(LocalDate.of(2026, 12, 31));
        invoice.setLines(List.of(new InvoiceLine("Développement Java", new BigDecimal("18.50"), new BigDecimal("650.00"), new BigDecimal("20.00")),
            new InvoiceLine("Frais <déplacement>", BigDecimal.ONE, new BigDecimal("120.00"), new BigDecimal("20.00"))));
        return invoice;
    }

    static InvoiceSeller seller() {
        InvoiceSeller seller = new InvoiceSeller();
        seller.setName("Martin Conseil");
        seller.setSiret("55210055400012");
        seller.setVatExempt(false);
        seller.setVatNumber("FR40552100554");
        seller.setAddress("18 rue du Sentier\n75002 Paris");
        return seller;
    }

    static InvoiceBuyer buyer() {
        InvoiceBuyer buyer = new InvoiceBuyer();
        buyer.setName("Société Générale & Fils");
        buyer.setAddress("29 boulevard Haussmann\nParis");
        return buyer;
    }

    @Test
    void readsTheTemplatesPlaceholdersAndTheMentionsItLacks() throws IOException {
        DocxTemplate.Analysis analysis = DocxTemplate.analyse(template());
        assertThat(analysis.found()).contains("invoice.number", "client.name", "#lines", "line.amount", "/lines", "totals.toPay", "logo");
        assertThat(analysis.unknown()).containsExactly("iban.inconnu");
        assertThat(analysis.missing()).containsExactly("mentions");
    }

    @Test
    void fillsTheTemplateRepeatingTheLinesAndAddingTheMissingMentions() throws IOException {
        InvoicePage page = new InvoicePage(null, invoice(), seller(), buyer());
        Map<String, byte[]> parts = BillingDocxTest.parts(DocxTemplate.fill(template(), page, null));
        String text = BillingDocxTest.text(parts);

        assertThat(text).contains("Facture F2026-0007", "1 décembre 2026", "31 décembre 2026", "Martin Conseil", "SIRET : 55210055400012",
            "Société Générale & Fils", "29 boulevard Haussmann", "Développement Java", "12 025,00 €", "Frais <déplacement>", "120,00 €",
            "14 574,00 €", "{{iban.inconnu}}");
        assertThat(text).doesNotContain("{{invoice.number}}", "{{#lines}}", "{{/lines}}", "{{line.description}}", "{{logo}}");
        // One table row per line.
        String document = new String(parts.get("word/document.xml"), StandardCharsets.UTF_8);
        assertThat(document.split("<w:tr[ >]", -1)).hasSize(4);
        // The mentions the template leaves out, added at its end.
        assertThat(text).contains("Pas d'escompte pour paiement anticipé", "40 €");
        assertThat(text.indexOf("Pas d'escompte")).isGreaterThan(text.indexOf("14 574,00 €"));
    }

    @Test
    void drawsTheLogoWhereTheTemplateAsks() throws IOException {
        java.awt.image.BufferedImage picture = new java.awt.image.BufferedImage(300, 100, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(picture, "png", png);
        InvoicePage page = new InvoicePage(null, invoice(), seller(), buyer());
        Map<String, byte[]> parts = BillingDocxTest.parts(DocxTemplate.fill(template(), page, png.toByteArray()));
        assertThat(parts).containsKey("word/media/indezy-logo.png");
        assertThat(new String(parts.get("word/document.xml"), StandardCharsets.UTF_8)).contains("<w:drawing>", "rIdIndezyLogo");
        assertThat(new String(parts.get("word/_rels/document.xml.rels"), StandardCharsets.UTF_8)).contains("media/indezy-logo.png");
        assertThat(new String(parts.get("[Content_Types].xml"), StandardCharsets.UTF_8)).contains("Extension=\"png\"");
    }

    @Test
    void readsAPlaceholderWordSplitAcrossRuns() {
        String paragraph = "<w:p><w:r><w:rPr><w:b/></w:rPr><w:t>N° {{inv</w:t></w:r><w:r><w:t>oice.num</w:t></w:r><w:r><w:t xml:space=\"preserve\">ber}} </w:t>" +
            "</w:r></w:p><w:p><w:r><w:t>Sans</w:t></w:r><w:r><w:t> rien</w:t></w:r></w:p>";
        String merged = DocxTemplate.merged(paragraph);
        assertThat(merged).contains("<w:b/></w:rPr><w:t xml:space=\"preserve\">N° {{invoice.number}} </w:t>")
            .contains("<w:t>Sans</w:t></w:r><w:r><w:t> rien</w:t>");
        assertThat(DocxTemplate.substitute(merged, Map.of("document.number", "F-1\nbis"))).contains("N° F-1</w:t><w:br/><w:t xml:space=\"preserve\">bis");
        assertThat(DocxTemplate.canonical("quote.validUntil")).isEqualTo("document.validUntil");
        // A break typed between the runs stays.
        assertThat(DocxTemplate.merged("<w:p><w:r><w:t>{{seller.name}}</w:t></w:r><w:r><w:br/></w:r><w:r><w:t>{{seller.details}}</w:t></w:r></w:p>"))
            .contains("{{seller.name}}</w:t><w:br/><w:t xml:space=\"preserve\">{{seller.details}}");
    }

    @Test
    void refusesWhatIsNotATemplate() {
        assertThatThrownBy(() -> DocxTemplate.analyse("hello".getBytes(StandardCharsets.UTF_8))).hasMessageContaining("not a Word document");
        assertThatThrownBy(() -> DocxTemplate.analyse(new DocxDocument("Liberation Sans", (String) null).save("t", "a", dev.swirlit.indezy.model.enums.DocumentLanguage.FR)))
            .hasMessageContaining("no placeholder");
    }

    @Test
    void showsAPartOnlyInItsCase() {
        String xml = "<w:p><w:r><w:t>{{#vatExempt}}TVA non applicable{{/vatExempt}}{{^vatExempt}}TVA {{seller.vatNumber}}{{/vatExempt}}</w:t></w:r></w:p>" +
            "<w:p><w:r><w:t>{{^vatExempt}}Taux</w:t></w:r></w:p><w:p><w:r><w:t>20 %{{/vatExempt}}</w:t></w:r></w:p>";
        assertThat(DocxTemplate.cases(xml, Map.of("vatExempt", true))).isEqualTo("<w:p><w:r><w:t>TVA non applicable</w:t></w:r></w:p>" +
            "<w:p><w:r><w:t></w:t></w:r></w:p><w:p><w:r><w:t></w:t></w:r></w:p>");
        assertThat(DocxTemplate.cases(xml, Map.of("vatExempt", false))).isEqualTo("<w:p><w:r><w:t>TVA {{seller.vatNumber}}</w:t></w:r></w:p>" +
            "<w:p><w:r><w:t>Taux</w:t></w:r></w:p><w:p><w:r><w:t>20 %</w:t></w:r></w:p>");
        // A case left open loses its marker only.
        assertThat(DocxTemplate.cases("<w:t>{{#vatExempt}}seul</w:t>", Map.of())).isEqualTo("<w:t>seul</w:t>");
    }

    /** A package of these parts, a minimal content types part added when absent. */
    static byte[] docx(Map<String, String> parts) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            if (!parts.containsKey("[Content_Types].xml")) {
                zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
                zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                    "<Default Extension=\"xml\" ContentType=\"application/xml\"/></Types>").getBytes(StandardCharsets.UTF_8));
            }
            for (Map.Entry<String, String> part : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }
        return bytes.toByteArray();
    }

    static String document(String body) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
            "<w:body>" + body + "<w:sectPr/></w:body></w:document>";
    }

    @Test
    void addsEveryMentionATemplateLeavesOutBeforeItsSectionProperties() throws IOException {
        byte[] template = docx(Map.of("word/document.xml", document("<w:p><w:r><w:t>Merci {{mentions}}</w:t></w:r></w:p>")));
        assertThat(DocxTemplate.analyse(template).missing()).containsExactly("number", "date", "seller", "client", "lines", "totals");

        Map<String, byte[]> parts = BillingDocxTest.parts(DocxTemplate.fill(template, new InvoicePage(null, invoice(), seller(), buyer()), null));
        String text = BillingDocxTest.text(parts);
        assertThat(text).contains("Facture F2026-0007", "1 décembre 2026", "Martin Conseil", "SIRET : 55210055400012", "Société Générale & Fils",
            "29 boulevard Haussmann", "Développement Java — 18,5 × 650,00 €", "Frais <déplacement> — 1 × 120,00 €", "14 574,00 €");
        assertThat(text.indexOf("Facture F2026-0007")).isGreaterThan(text.indexOf("Merci"));
        String xml = new String(parts.get("word/document.xml"), StandardCharsets.UTF_8);
        assertThat(xml.indexOf("Martin Conseil")).isLessThan(xml.indexOf("<w:sectPr/>"));
    }

    @Test
    void drawsAJpegLogoDeclaringItsTypeAndLeavesOutAnUnreadableOne() throws IOException {
        byte[] template = docx(Map.of("word/document.xml", document("<w:p><w:r><w:t>{{logo}} {{invoice.number}}</w:t></w:r></w:p>")));
        java.awt.image.BufferedImage picture = new java.awt.image.BufferedImage(200, 200, java.awt.image.BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(picture, "jpeg", jpeg);
        InvoicePage page = new InvoicePage(null, invoice(), seller(), buyer());

        Map<String, byte[]> parts = BillingDocxTest.parts(DocxTemplate.fill(template, page, jpeg.toByteArray()));
        assertThat(parts).containsKey("word/media/indezy-logo.jpeg");
        assertThat(new String(parts.get("[Content_Types].xml"), StandardCharsets.UTF_8)).contains("Extension=\"jpeg\" ContentType=\"image/jpeg\"");
        assertThat(new String(parts.get("word/_rels/document.xml.rels"), StandardCharsets.UTF_8)).contains("media/indezy-logo.jpeg");

        Map<String, byte[]> unreadable = BillingDocxTest.parts(DocxTemplate.fill(template, page, "not an image".getBytes(StandardCharsets.UTF_8)));
        assertThat(new String(unreadable.get("word/document.xml"), StandardCharsets.UTF_8)).doesNotContain("<w:drawing>", "{{logo}}").contains("F2026-0007");
    }

    @Test
    void refusesAnOversizedAMacroOrABrokenPackage() throws IOException {
        String document = document("<w:p><w:r><w:t>{{invoice.number}}</w:t></w:r></w:p>");
        assertThatThrownBy(() -> DocxTemplate.analyse(new byte[0])).hasMessageContaining("5 MB at most");
        assertThatThrownBy(() -> DocxTemplate.analyse(new byte[5 * 1024 * 1024 + 1])).hasMessageContaining("5 MB at most");
        assertThatThrownBy(() -> DocxTemplate.analyse(docx(Map.of("word/document.xml", document, "word/vbaProject.bin", "macro"))))
            .hasMessageContaining("holds macros");
        assertThatThrownBy(() -> DocxTemplate.analyse(docx(Map.of("word/styles.xml", "<w:styles/>")))).hasMessageContaining("not a Word document");
        // Highly compressible parts that unpack beyond the limit.
        String padding = " ".repeat(5 * 1024 * 1024 + 1);
        assertThatThrownBy(() -> DocxTemplate.analyse(docx(Map.of("word/document.xml", document, "word/padding.xml", padding))))
            .hasMessageContaining("too large once unpacked");
        Map<String, String> many = new java.util.HashMap<>(Map.of("word/document.xml", document));
        for (int part = 0; part < 1_000; part++) {
            many.put("word/part" + part + ".xml", "<a/>");
        }
        assertThatThrownBy(() -> DocxTemplate.analyse(docx(many))).hasMessageContaining("too many parts");
        // A truncated archive, as an upload cut short.
        byte[] whole = docx(Map.of("word/document.xml", document));
        assertThatThrownBy(() -> DocxTemplate.analyse(java.util.Arrays.copyOf(whole, whole.length / 2))).hasMessageContaining("not a Word document");
        assertThatThrownBy(() -> DocxTemplate.analyse(null)).hasMessageContaining("5 MB at most");
    }

    @Test
    void coversParagraphLinesMalformedLineTagsHeaderLogoExtraTypesAttrsAndValuesSemantics() throws IOException {
        // Paragraph-based {{#lines}} and malformed/unclosed {{#lines}} outside any <w:p> do not throw
        String paraLines = "<w:p><w:r><w:t>{{#lines}}{{line.description}}={{line.amount}}{{/lines}}</w:t></w:r></w:p>";
        String repeated = DocxTemplate.repeatLines(paraLines, List.of(
            Map.of("line.description", "A", "line.amount", "10 €"),
            Map.of("line.description", "B", "line.amount", "20 €")));
        assertThat(repeated).contains("A=10 €", "B=20 €");
        assertThat(DocxTemplate.repeatLines("{{#lines}}orphan{{/lines}}", List.of())).isEqualTo("orphan");
        assertThat(DocxTemplate.repeatLines("{{#lines}}unclosed", List.of())).isEqualTo("unclosed");

        // Tab & empty <w:t/> merging + drawing stripped when conditional section is hidden
        String withTab = "<w:p><w:r><w:t>{{invoice.</w:t></w:r><w:r><w:tab/></w:r><w:r><w:t>number}}</w:t><w:t/></w:r></w:p>";
        assertThat(DocxTemplate.merged(withTab)).contains("<w:tab/>", "<w:t></w:t>");
        String withDrawing = "<w:p><w:r><w:t>{{#vatExempt}}</w:t></w:r><w:r><w:drawing>img</w:drawing></w:r><w:r><w:t>{{/vatExempt}}</w:t></w:r></w:p>";
        assertThat(DocxTemplate.cases(withDrawing, Map.of("vatExempt", false))).doesNotContain("<w:drawing>");

        // Header logo + [Content_Types].xml with extra attribute on <Types> + pre-existing rels
        java.awt.image.BufferedImage pic = new java.awt.image.BufferedImage(10, 10, java.awt.image.BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(pic, "png", png);
        byte[] pkg = docx(Map.of(
            "[Content_Types].xml", "<?xml version=\"1.0\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\" xml:lang=\"fr\"></Types>",
            "word/document.xml", document("<w:p><w:r><w:t>{{invoice.number}}</w:t></w:r></w:p>"),
            "word/header1.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:hdr xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:p><w:r><w:t>{{logo}}</w:t></w:r></w:p></w:hdr>",
            "word/_rels/header1.xml.rels", "<?xml version=\"1.0\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"></Relationships>"));
        Map<String, byte[]> filled = BillingDocxTest.parts(DocxTemplate.fill(pkg, new InvoicePage(null, invoice(), seller(), buyer()), png.toByteArray()));
        assertThat(new String(filled.get("[Content_Types].xml"), StandardCharsets.UTF_8)).contains("Extension=\"png\"");
        assertThat(new String(filled.get("word/_rels/header1.xml.rels"), StandardCharsets.UTF_8)).contains("rIdIndezyLogo");

        // Values record equals/hashCode/toString + defensive clone
        DocxTemplate.Values v1 = new DocxTemplate.Values(Map.of("a", "b"), List.of(), new byte[] {1, 2}, null, null);
        DocxTemplate.Values v2 = new DocxTemplate.Values(Map.of("a", "b"), List.of(), new byte[] {1, 2}, null, Map.of());
        assertThat(v1).isEqualTo(v2).hasSameHashCodeAs(v2);
        assertThat(v1).isNotEqualTo("other");
        assertThat(v1).isNotEqualTo(new DocxTemplate.Values(Map.of("a", "c"), List.of(), new byte[] {1, 2}, null, null));
        assertThat(v1).isNotEqualTo(new DocxTemplate.Values(Map.of("a", "b"), List.of(Map.of("x", "y")), new byte[] {1, 2}, null, null));
        assertThat(v1).isNotEqualTo(new DocxTemplate.Values(Map.of("a", "b"), List.of(), new byte[] {1, 2},
            dev.swirlit.indezy.model.enums.LogoSize.LARGE, null));
        assertThat(v1).isNotEqualTo(new DocxTemplate.Values(Map.of("a", "b"), List.of(), new byte[] {1, 2}, null, Map.of("vatExempt", true)));
        assertThat(v1).isNotEqualTo(new DocxTemplate.Values(Map.of("a", "b"), List.of(), new byte[] {9}, null, null));
        assertThat(new DocxTemplate.Values(Map.of(), List.of(), null, null, null).toString()).contains("logo=0B");
        assertThat(v1.toString()).contains("logo=2B");
        byte[] copy = v1.logo();
        copy[0] = 9;
        assertThat(v1.logo()[0]).isEqualTo((byte) 1);

        // Foreign-currency credit note & VAT-exempt values + IBAN + explicit logoSize
        Invoice fxCredit = invoice();
        fxCredit.setKind(dev.swirlit.indezy.model.enums.InvoiceKind.CREDIT_NOTE);
        fxCredit.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        fxCredit.setExchangeRate(new BigDecimal("0.92"));
        InvoiceSeller vatExemptSeller = seller();
        vatExemptSeller.setVatExempt(true);
        vatExemptSeller.setIban("FR7630006000011234567890189");
        vatExemptSeller.setLogoSize(dev.swirlit.indezy.model.enums.LogoSize.SMALL);
        DocxTemplate.Values fxVals = DocxTemplate.values(new InvoicePage(null, fxCredit, vatExemptSeller, buyer()), null);
        assertThat(fxVals.fields().get("seller.vatNumber")).isEmpty();
        assertThat(fxVals.fields().get("seller.iban")).contains("FR76");
        assertThat(fxVals.fields().get("totals.toPayInEuros")).contains("-");

        // Foreign-currency positive invoice
        Invoice fxInv = invoice();
        fxInv.setCurrency(dev.swirlit.indezy.model.enums.InvoiceCurrency.USD);
        fxInv.setExchangeRate(new BigDecimal("0.92"));
        DocxTemplate.Values fxPos = DocxTemplate.values(new InvoicePage(null, fxInv, seller(), buyer()), null);
        assertThat(fxPos.fields().get("totals.toPayInEuros")).doesNotStartWith("-");

        // substitute keeps unknown & line.* when absent, clears known non-line placeholder when absent
        assertThat(DocxTemplate.substitute("{{line.amount}} {{notes}} {{unknown.x}}", Map.of()))
            .isEqualTo("{{line.amount}}  {{unknown.x}}");

        // Pre-existing rIdIndezyLogo & png content type not duplicated; body without <w:sectPr/> appends before </w:body>
        byte[] existingLogoPkg = docx(Map.of(
            "[Content_Types].xml", "<?xml version=\"1.0\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"png\" ContentType=\"image/png\"/></Types>",
            "word/document.xml", "<?xml version=\"1.0\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
                "<w:body><w:p><w:r><w:t>{{logo}} {{invoice.draft}}</w:t></w:r></w:p></w:body></w:document>",
            "word/_rels/document.xml.rels", "<?xml version=\"1.0\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rIdIndezyLogo\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/indezy-logo.png\"/>" +
                "</Relationships>"));
        Map<String, byte[]> filledExisting = BillingDocxTest.parts(DocxTemplate.fill(existingLogoPkg,
            new InvoicePage(null, invoice(), seller(), buyer()), png.toByteArray()));
        assertThat(new String(filledExisting.get("word/document.xml"), StandardCharsets.UTF_8)).contains("F2026-0007");
    }

    @Test
    void coversUnknownOnlyAnalyseStructureEdgesLogoTypesAndZipTotalAndMissingContentTypes() throws Exception {
        // 1. analyse() with ONLY an unknown placeholder succeeds (found empty, unknown non-empty)
        byte[] unknownOnly = docx(Map.of(
            "[Content_Types].xml", "<?xml version=\"1.0\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"></Types>",
            "word/document.xml", "<w:document><w:p><w:r><w:t>{{custom.unknown}}</w:t></w:r></w:p></w:document>"));
        DocxTemplate.Analysis unk = DocxTemplate.analyse(unknownOnly);
        assertThat(unk.found()).isEmpty();
        assertThat(unk.unknown()).containsExactly("custom.unknown");

        // 2. fill() on document without </w:body> or <w:sectPr> hits at < 0 fallback cleanly;
        //    and document with <w:tbl></w:tbl><w:sectPr/><w:p></w:p> hits section > </w:tbl> when section <= </w:p>
        assertThat(DocxTemplate.fill(unknownOnly, new InvoicePage(null, invoice(), seller(), buyer()), null)).isNotEmpty();
        byte[] tblSect = docx(Map.of(
            "[Content_Types].xml", "<?xml version=\"1.0\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"></Types>",
            "word/document.xml", "<w:document><w:body><w:tbl></w:tbl><w:sectPr/><w:p><w:r><w:t>{{logo}} {{custom.unknown}}</w:t></w:r></w:p></w:body></w:document>"));
        // Short logo (len <= 3) and 0x89 non-'P' logo exercise addLogo PNG magic branches
        assertThat(DocxTemplate.fill(tblSect, new InvoicePage(null, invoice(), seller(), buyer()), new byte[] {1, 2})).isNotEmpty();
        assertThat(DocxTemplate.fill(tblSect, new InvoicePage(null, invoice(), seller(), buyer()), new byte[] {(byte) 0x89, 'X', 0, 0})).isNotEmpty();

        // 3. keepStructure with '<' after '>' (lastTagEnd < firstTag); repeatLines with open in w:tr & close outside, and unclosed <w:p>
        assertThat(DocxTemplate.cases("{{#vatExempt}}<unclosed{{/vatExempt}}", Map.of("vatExempt", false))).isEmpty();
        assertThat(DocxTemplate.repeatLines("<w:tr>{{#lines}}</w:tr>{{/lines}}", List.of())).isEqualTo("<w:tr></w:tr>");
        assertThat(DocxTemplate.repeatLines("<w:p>{{#lines}}{{/lines}}", List.of())).isEqualTo("<w:p>");

        // 4. parts(): ZIP missing [Content_Types].xml (has word/document.xml) & ZIP exceeding 4*maxBytes total unpacked
        byte[] noTypes = DocxTemplate.zip(Map.of("word/document.xml", "<w:document/>".getBytes(StandardCharsets.UTF_8)));
        assertThatThrownBy(() -> DocxTemplate.parts(noTypes, 1024, "too big"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Word document");

        byte[] chunk = "x".repeat(1000).getBytes(StandardCharsets.UTF_8);
        byte[] hugeTotal = DocxTemplate.zip(Map.of(
            "[Content_Types].xml", chunk,
            "word/document.xml", chunk,
            "word/a.xml", chunk,
            "word/b.xml", chunk,
            "word/c.xml", chunk));
        assertThatThrownBy(() -> DocxTemplate.parts(hugeTotal, 1000, "too big"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unpacked");
    }
}
