package dev.swirlit.indezy.pdf;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDCheckBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class PdfFormTemplateTest {

    /** A one-page form with a text field for each name, one under the other. */
    public static byte[] form(List<String> names) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            PDAcroForm form = new PDAcroForm(document);
            document.getDocumentCatalog().setAcroForm(form);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("Helv"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            form.setDefaultResources(resources);
            float y = 760;
            java.util.Map<String, org.apache.pdfbox.pdmodel.interactive.form.PDNonTerminalField> parents = new java.util.HashMap<>();
            for (String name : names) {
                PDTextField field = new PDTextField(form);
                int dot = name.indexOf('.');
                field.setPartialName(dot < 0 ? name : name.substring(dot + 1));
                field.setDefaultAppearance("/Helv 9 Tf 0 g");
                field.setMultiline(true);
                PDAnnotationWidget widget = field.getWidgets().getFirst();
                widget.setRectangle(new PDRectangle(50, y, 400, 60));
                widget.setPage(page);
                page.getAnnotations().add(widget);
                if (dot < 0) {
                    form.getFields().add(field);
                } else {
                    // A field inside another: invoice > number reads invoice.number.
                    org.apache.pdfbox.pdmodel.interactive.form.PDNonTerminalField parent = parents.computeIfAbsent(name.substring(0, dot), partial -> {
                        org.apache.pdfbox.pdmodel.interactive.form.PDNonTerminalField created = new org.apache.pdfbox.pdmodel.interactive.form.PDNonTerminalField(form);
                        created.setPartialName(partial);
                        form.getFields().add(created);
                        return created;
                    });
                    java.util.List<org.apache.pdfbox.pdmodel.interactive.form.PDField> kids = new java.util.ArrayList<>(parent.getChildren());
                    kids.add(field);
                    parent.setChildren(kids);
                    field.getCOSObject().setItem(COSName.PARENT, parent.getCOSObject());
                }
                y -= 70;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    private static String text(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    @Test
    void readsTheFormsFieldsAndTheMentionsItLacks() throws IOException {
        DocxTemplate.Analysis analysis = PdfFormTemplate.analyse(form(List.of("invoice.number", "client.name", "line_description_1",
            "line_amount_1", "totals_toPay", "Signature")));
        assertThat(analysis.found()).containsExactly("invoice.number", "client.name", "line_description_1", "line_amount_1", "totals_toPay");
        assertThat(analysis.unknown()).containsExactly("Signature");
        assertThat(analysis.missing()).containsExactly("date", "seller", "mentions");
        assertThat(PdfFormTemplate.isPdf(form(List.of("notes")))).isTrue();
    }

    @Test
    void fillsTheFieldsInItsFontFlattensThemAndPutsWhatHasNoRoomOnAPageAfter() throws IOException {
        byte[] form = form(List.of("invoice.number", "document_issueDate", "seller_details", "client.name", "line_description_1", "line_amount_1",
            "totals_toPay"));
        InvoicePage page = new InvoicePage(null, DocxTemplateTest.invoice(), DocxTemplateTest.seller(), DocxTemplateTest.buyer());

        byte[] filled = PdfFormTemplate.fill(form, page);

        try (PDDocument document = Loader.loadPDF(filled)) {
            assertThat(document.getDocumentCatalog().getAcroForm() == null || document.getDocumentCatalog().getAcroForm().getFields().isEmpty()).isTrue();
            assertThat(document.getNumberOfPages()).isEqualTo(2);
        }
        String text = text(filled);
        // Its fields, "€" and the narrow spaces of French amounts drawn in Indezy's font.
        assertThat(text).contains("F2026-0007", "1 décembre 2026", "Société Générale & Fils", "Développement Java", "12 025,00 €", "14 574,00 €");
        // The second line has no row: it goes after, with the mentions the form has no field for.
        assertThat(text.substring(text.indexOf("14 574,00"))).contains("Frais <déplacement>", "Pas d'escompte pour paiement anticipé");
    }

    @Test
    void refusesAPdfWithoutFields() throws IOException {
        assertThatThrownBy(() -> PdfFormTemplate.analyse(form(List.of()))).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("no form field");
        assertThatThrownBy(() -> PdfFormTemplate.analyse("%PDF-1.7 broken".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(PdfFormTemplate.key("line.amount")).isNull();
        assertThat(PdfFormTemplate.key("quote.validUntil")).isEqualTo("document.validUntil");
        assertThat(PdfFormTemplate.key("line.vatRate.12")).isEqualTo("line.vatRate");
        assertThat(PdfFormTemplate.key("client.name.2")).isNull();
    }

    /** The form changed by {@code change}, saved again. */
    private static byte[] changed(byte[] pdf, java.util.function.Consumer<PDDocument> change) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            change.accept(document);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    private static org.apache.pdfbox.cos.COSDictionary action(String type) {
        org.apache.pdfbox.cos.COSDictionary action = new org.apache.pdfbox.cos.COSDictionary();
        action.setName(COSName.S, type);
        if ("JavaScript".equals(type)) {
            action.setString(COSName.JS, "app.alert('hi')");
        }
        return action;
    }

    private static void link(PDDocument document, org.apache.pdfbox.cos.COSDictionary action) {
        try {
            org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink link = new org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink();
            link.setRectangle(new PDRectangle(50, 50, 100, 20));
            link.getCOSObject().setItem(COSName.A, action);
            document.getPage(0).getAnnotations().add(link);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void refusesAFormWhoseScriptsWouldStayInTheDocumentsItFills() throws IOException {
        byte[] form = form(List.of("invoice.number"));
        List<byte[]> scripted = List.of(
            changed(form, document -> document.getDocumentCatalog().getCOSObject().setItem(COSName.OPEN_ACTION, action("JavaScript"))),
            changed(form, document -> document.getDocumentCatalog().getCOSObject().setItem(COSName.AA, new org.apache.pdfbox.cos.COSDictionary())),
            changed(form, document -> document.getPage(0).getCOSObject().setItem(COSName.AA, new org.apache.pdfbox.cos.COSDictionary())),
            changed(form, document -> link(document, action("Launch"))),
            changed(form, document -> {
                org.apache.pdfbox.cos.COSDictionary goTo = action("GoTo");
                goTo.setItem(COSName.NEXT, action("JavaScript"));
                document.getDocumentCatalog().getCOSObject().setItem(COSName.OPEN_ACTION, goTo);
            }));
        for (byte[] pdf : scripted) {
            assertThatThrownBy(() -> PdfFormTemplate.analyse(pdf)).hasMessageContaining("holds scripts");
        }
        // Opening on a page, a web link and a field's own script, gone once flattened, are kept.
        byte[] kept = changed(form, document -> {
            org.apache.pdfbox.cos.COSArray destination = new org.apache.pdfbox.cos.COSArray();
            destination.add(document.getPage(0).getCOSObject());
            destination.add(COSName.getPDFName("Fit"));
            document.getDocumentCatalog().getCOSObject().setItem(COSName.OPEN_ACTION, destination);
            link(document, action("URI"));
            try {
                document.getPage(0).getAnnotations().getFirst().getCOSObject().setItem(COSName.AA, new org.apache.pdfbox.cos.COSDictionary());
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        assertThat(PdfFormTemplate.analyse(kept).found()).containsExactly("invoice.number");
        // For unflattened uploads (includeWidgets=true), widget /AA triggers ARE rejected.
        try (PDDocument doc = Loader.loadPDF(kept)) {
            assertThat(PdfFormTemplate.scripted(doc, true)).isTrue();
        }
        // Dangerous javascript: URI action is rejected, while https:// URI is allowed.
        byte[] jsUri = changed(form, document -> {
            org.apache.pdfbox.cos.COSDictionary uri = action("URI");
            uri.setString(COSName.URI, "javascript:alert(1)");
            link(document, uri);
        });
        assertThatThrownBy(() -> PdfFormTemplate.analyse(jsUri)).hasMessageContaining("holds scripts");

        byte[] safeUri = changed(form, document -> {
            org.apache.pdfbox.cos.COSDictionary uri = action("URI");
            uri.setString(COSName.URI, "https://swirlit.dev");
            link(document, uri);
        });
        assertThat(PdfFormTemplate.analyse(safeUri).found()).containsExactly("invoice.number");

        // Row 0 field does not crash fill() with IndexOutOfBoundsException(-1).
        byte[] zeroRow = form(List.of("line_description_0"));
        InvoicePage page = new InvoicePage(null, DocxTemplateTest.invoice(), DocxTemplateTest.seller(), DocxTemplateTest.buyer());
        assertThat(PdfFormTemplate.fill(zeroRow, page)).isNotEmpty();
    }

    @Test
    void refusesAProtectedForm() throws IOException {
        byte[] form = form(List.of("invoice.number"));
        byte[] protectedForm = changed(form, document -> {
            try {
                document.protect(new org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy("owner", "",
                    new org.apache.pdfbox.pdmodel.encryption.AccessPermission()));
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        assertThatThrownBy(() -> PdfFormTemplate.analyse(protectedForm)).hasMessageContaining("protected");
    }

    @Test
    void addsTheClientAndTheTotalAFormHasNoFieldForWithTheClientsName() throws IOException {
        InvoicePage page = new InvoicePage(null, DocxTemplateTest.invoice(), DocxTemplateTest.seller(), DocxTemplateTest.buyer());
        String text = text(PdfFormTemplate.fill(form(List.of("invoice.number", "document_issueDate", "seller_details", "line_description_1",
            "mentions")), page));
        assertThat(text.substring(text.indexOf("Développement Java"))).contains("Société Générale & Fils", "29 boulevard Haussmann", "14 574,00 €");
        // Without a field for the seller either, its name comes with its details.
        String noSeller = text(PdfFormTemplate.fill(form(List.of("invoice.number", "document_issueDate", "client.name", "line_description_1",
            "totals_toPay", "mentions")), page));
        assertThat(noSeller.substring(noSeller.indexOf("Développement Java"))).contains("Martin Conseil", "SIRET : 55210055400012");
    }

    @Test
    void ticksTheVatExemptionBoxOrLeavesItBlankAndFlattensTheForm() throws IOException {
        byte[] pdf;
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            PDAcroForm form = new PDAcroForm(document);
            document.getDocumentCatalog().setAcroForm(form);
            PDCheckBox box = new PDCheckBox(form);
            box.setPartialName("vatExempt");
            PDAnnotationWidget widget = box.getWidgets().getFirst();
            widget.setRectangle(new PDRectangle(50, 700, 12, 12));
            widget.setPage(page);
            page.getAnnotations().add(widget);
            form.getFields().add(box);
            document.save(out);
            pdf = out.toByteArray();
        }
        assertThat(PdfFormTemplate.key("vatExempt")).isEqualTo("vatExempt");

        for (boolean exempt : new boolean[] {true, false}) {
            byte[] filled = PdfFormTemplate.fill(pdf, new DocxTemplate.Values(Map.of(), List.of(), null, null, Map.of("vatExempt", exempt)));
            // Filled, the form is flattened: nothing is left for the client to change.
            try (PDDocument document = Loader.loadPDF(filled)) {
                PDAcroForm form = document.getDocumentCatalog().getAcroForm();
                assertThat(form == null || form.getFields().isEmpty()).isTrue();
            }
        }
    }

    @Test
    void drawsLogoWrapsOversizedTokensSpillsAcrossPagesAndChecksUriAndNamesScriptGuards() throws IOException {
        assertThat(PdfFormTemplate.isPdf(new byte[] {1, 2})).isFalse();
        assertThat(PdfFormTemplate.isPdf("not-a-pdf".getBytes(java.nio.charset.StandardCharsets.UTF_8))).isFalse();
        assertThat(PdfFormTemplate.key(null)).isNull();

        // PDF with no AcroForm at all rejected
        byte[] barePdf;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage(PDRectangle.A4));
            doc.save(out);
            barePdf = out.toByteArray();
        }
        assertThatThrownBy(() -> PdfFormTemplate.analyse(barePdf)).hasMessageContaining("no form field");

        // Logo field + oversized unbreakable token + emoji + enough lines to trigger second extra page
        byte[] logoForm = form(List.of("logo", "line_description_1", "line_description_2"));
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", png);

        java.util.List<Map<String, String>> manyLines = new java.util.ArrayList<>();
        for (int i = 0; i < 65; i++) {
            manyLines.add(Map.of(
                "line.description", (i == 1 ? "🚀 " + "X".repeat(120) : "Consulting item " + i + " with wrap text"),
                "line.quantity", "1", "line.unitPrice", "100 €", "line.amount", "100 €"));
        }
        DocxTemplate.Values vals = new DocxTemplate.Values(
            Map.of("document.title", "Facture", "document.number", "F2026-1", "document.issueDate", "2026-12-01",
                "seller.name", "S", "seller.details", "Addr", "client.name", "C", "client.details", "Addr",
                "totals.toPay", "100 €", "mentions", "Mentions"),
            manyLines, png.toByteArray(), null, Map.of());
        byte[] filled = PdfFormTemplate.fill(logoForm, vals);
        try (PDDocument outDoc = Loader.loadPDF(filled)) {
            assertThat(outDoc.getNumberOfPages()).isGreaterThanOrEqualTo(3);
        }

        // Scripted checks: JavaScript name tree, http://, mailto:, blank URI, unsafe file:// URI
        byte[] base = form(List.of("invoice.number"));
        byte[] mailtoPdf = changed(base, d -> {
            org.apache.pdfbox.cos.COSDictionary uri = action("URI");
            uri.setString(COSName.URI, "mailto:hi@swirlit.dev");
            link(d, uri);
        });
        assertThat(PdfFormTemplate.analyse(mailtoPdf).found()).containsExactly("invoice.number");

        byte[] httpPdf = changed(base, d -> {
            org.apache.pdfbox.cos.COSDictionary uri = action("URI");
            uri.setString(COSName.URI, "http://swirlit.dev");
            link(d, uri);
        });
        assertThat(PdfFormTemplate.analyse(httpPdf).found()).containsExactly("invoice.number");

        byte[] fileUriPdf = changed(base, d -> {
            org.apache.pdfbox.cos.COSDictionary uri = action("URI");
            uri.setString(COSName.URI, "file:///etc/passwd");
            link(d, uri);
        });
        assertThatThrownBy(() -> PdfFormTemplate.analyse(fileUriPdf)).hasMessageContaining("holds scripts");

        byte[] jsTreePdf = changed(base, d -> {
            org.apache.pdfbox.pdmodel.PDDocumentNameDictionary names = new org.apache.pdfbox.pdmodel.PDDocumentNameDictionary(d.getDocumentCatalog());
            org.apache.pdfbox.pdmodel.PDJavascriptNameTreeNode jsTree = new org.apache.pdfbox.pdmodel.PDJavascriptNameTreeNode();
            jsTree.setNames(Map.of("init", new org.apache.pdfbox.pdmodel.interactive.action.PDActionJavaScript("app.alert(1)")));
            names.setJavascript(jsTree);
            d.getDocumentCatalog().setNames(names);
        });
        assertThatThrownBy(() -> PdfFormTemplate.analyse(jsTreePdf)).hasMessageContaining("holds scripts");

        // Regression: multiline overflow line description on the extra page must NOT throw U+000A controlLF font error
        DocxTemplate.Values multiLineVals = new DocxTemplate.Values(
            Map.of("document.title", "Facture", "document.number", "F2026-2", "document.issueDate", "2026-12-01",
                "seller.name", "S", "seller.details", "Addr", "client.name", "C", "client.details", "Addr",
                "totals.toPay", "600 €", "mentions", "Mentions"),
            List.of(
                Map.of("line.description", "Line 1", "line.quantity", "1", "line.unitPrice", "100 €", "line.amount", "100 €"),
                Map.of("line.description", "Line 2", "line.quantity", "1", "line.unitPrice", "100 €", "line.amount", "100 €"),
                Map.of("line.description", "Architecture\nSprint 12\r\nAudit", "line.quantity", "1", "line.unitPrice", "400 €", "line.amount", "400 €")),
            null, null, Map.of());
        byte[] multiFilled = PdfFormTemplate.fill(logoForm, multiLineVals);
        assertThat(text(multiFilled)).contains("Architecture", "Sprint 12", "Audit");
    }

    @Test
    void handlesNullBytesZeroSizeLogoWidgetBlankUriMissingResourcesAndWrapEdges() throws IOException {
        assertThat(PdfFormTemplate.isPdf(null)).isFalse();

        // Form with zero-width logo widget, no default resources, no default appearance font size, and blank URI link
        byte[] customForm;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDAcroForm acro = new PDAcroForm(doc);
            doc.getDocumentCatalog().setAcroForm(acro);

            PDTextField logoField = new PDTextField(acro);
            logoField.setPartialName("logo");
            PDAnnotationWidget logoWidget = logoField.getWidgets().getFirst();
            logoWidget.setRectangle(new PDRectangle(50, 700, 0, 20));
            page.getAnnotations().add(logoWidget);
            acro.getFields().add(logoField);

            PDTextField unknownField = new PDTextField(acro);
            unknownField.setPartialName("custom_unmapped");
            unknownField.getWidgets().getFirst().setRectangle(new PDRectangle(50, 650, 100, 20));
            unknownField.getWidgets().getFirst().setPage(page);
            page.getAnnotations().add(unknownField.getWidgets().getFirst());
            acro.getFields().add(unknownField);

            PDTextField numField = new PDTextField(acro);
            numField.setPartialName("invoice_number");
            numField.getWidgets().getFirst().setRectangle(new PDRectangle(50, 600, 200, 20));
            numField.getWidgets().getFirst().setPage(page);
            page.getAnnotations().add(numField.getWidgets().getFirst());
            acro.getFields().add(numField);

            org.apache.pdfbox.cos.COSDictionary blankUri = action("URI");
            blankUri.setString(COSName.URI, "   ");
            link(doc, blankUri);

            doc.save(out);
            customForm = out.toByteArray();
        }

        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", png);

        DocxTemplate.Values vals = new DocxTemplate.Values(
            Map.of("document.number", "F2026-9"), List.of(), png.toByteArray(), null, Map.of());
        byte[] filled = PdfFormTemplate.fill(customForm, vals);
        assertThat(text(filled)).contains("F2026-9");

        // wrap() edge cases: empty string, short text, and oversized single token split across lines
        try (PDDocument doc = new PDDocument()) {
            org.apache.pdfbox.pdmodel.font.PDFont font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            assertThat(PdfFormTemplate.wrap(font, "", 100)).containsExactly("");
            assertThat(PdfFormTemplate.wrap(font, "Short", 200)).containsExactly("Short");
            assertThat(PdfFormTemplate.wrap(font, "   ", 1)).containsExactly("   ");
            List<String> split = PdfFormTemplate.wrap(font, "Hi " + "W".repeat(40) + " end", 50f);
            assertThat(split.size()).isGreaterThan(3);
            assertThat(String.join("", split)).contains("W".repeat(40));
        }

        // isPdf byte-prefix negative branches & non-widget annotation /AA & widget /A script detection
        assertThat(PdfFormTemplate.isPdf(new byte[] {'%', 'P', 'D', 'F'})).isFalse();
        assertThat(PdfFormTemplate.isPdf(new byte[] {'%', 'X', 'D', 'F', '-'})).isFalse();
        assertThat(PdfFormTemplate.isPdf(new byte[] {'%', 'P', 'X', 'F', '-'})).isFalse();
        assertThat(PdfFormTemplate.isPdf(new byte[] {'%', 'P', 'D', 'X', '-'})).isFalse();

        byte[] linkAa = changed(form(List.of("invoice.number")), d -> {
            try {
                org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink lnk =
                    new org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink();
                lnk.setRectangle(new PDRectangle(10, 10, 20, 20));
                lnk.getCOSObject().setItem(COSName.AA, new org.apache.pdfbox.cos.COSDictionary());
                d.getPage(0).getAnnotations().add(lnk);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        assertThatThrownBy(() -> PdfFormTemplate.analyse(linkAa)).hasMessageContaining("holds scripts");

        // Complete form with all required fields produces no extra page (extra.isEmpty()), plus out-of-range line row
        byte[] completeForm = form(List.of("invoice.number", "document_issueDate", "seller_details", "client_details",
            "line_description_1", "line_description_2", "totals_toPay", "mentions"));
        DocxTemplate.Values singleLine = new DocxTemplate.Values(
            Map.of("document.number", "F2026-10", "document.issueDate", "2026-12-01",
                "seller.details", "Seller", "client.details", "Client", "totals.toPay", "100 €", "mentions", "OK"),
            List.of(Map.of("line.description", "Only row", "line.quantity", "1", "line.unitPrice", "100 €", "line.amount", "100 €")),
            null, null, Map.of());
        byte[] singlePageFilled = PdfFormTemplate.fill(completeForm, singleLine);
        try (PDDocument outDoc = Loader.loadPDF(singlePageFilled)) {
            assertThat(outDoc.getNumberOfPages()).isEqualTo(1);
        }
    }

    @Test
    void coversCheckboxNonVatExemptWidgetActionGoToActionMissingDateOnlyAndWrapSpaces() throws IOException {
        // 1. GoTo OpenAction (without /Next) and URI without /URI string are allowed; widget /A rejected when includeWidgets=true
        byte[] base = form(List.of("invoice.number"));
        byte[] goToOnly = changed(base, d -> d.getDocumentCatalog().getCOSObject().setItem(COSName.OPEN_ACTION, action("GoTo")));
        assertThat(PdfFormTemplate.analyse(goToOnly).found()).containsExactly("invoice.number");

        byte[] widgetAction = changed(base, d -> {
            try {
                d.getPage(0).getAnnotations().getFirst().getCOSObject().setItem(COSName.A, action("JavaScript"));
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        try (PDDocument doc = Loader.loadPDF(widgetAction)) {
            assertThat(PdfFormTemplate.scripted(doc, false)).isFalse();
            assertThat(PdfFormTemplate.scripted(doc, true)).isTrue();
        }

        // 2. Non-vatExempt checkbox + logo checkbox (non-text field) + missing date only + extra whitespace in wrap()
        byte[] mixedPdf;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDAcroForm acro = new PDAcroForm(doc);
            doc.getDocumentCatalog().setAcroForm(acro);

            PDCheckBox otherBox = new PDCheckBox(acro);
            otherBox.setPartialName("notes");
            otherBox.getWidgets().getFirst().setRectangle(new PDRectangle(50, 700, 12, 12));
            otherBox.getWidgets().getFirst().setPage(page);
            page.getAnnotations().add(otherBox.getWidgets().getFirst());
            acro.getFields().add(otherBox);

            PDCheckBox logoBox = new PDCheckBox(acro);
            logoBox.setPartialName("logo");
            logoBox.getWidgets().getFirst().setRectangle(new PDRectangle(80, 700, 30, 30));
            page.getAnnotations().add(logoBox.getWidgets().getFirst());
            acro.getFields().add(logoBox);

            PDTextField numField = new PDTextField(acro);
            numField.setPartialName("invoice_number");
            numField.setDefaultAppearance("/Helv Tf 0 g");
            numField.getWidgets().getFirst().setRectangle(new PDRectangle(50, 640, 200, 20));
            numField.getWidgets().getFirst().setPage(page);
            page.getAnnotations().add(numField.getWidgets().getFirst());
            acro.getFields().add(numField);

            doc.save(out);
            mixedPdf = out.toByteArray();
        }

        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", png);

        DocxTemplate.Values vals = new DocxTemplate.Values(
            Map.of("document.title", "Facture", "document.number", "F2026-11", "document.issueDate", "2026-12-01",
                "seller.name", "S", "seller.details", "Addr", "client.name", "C", "client.details", "Addr",
                "totals.toPay", "100 €", "mentions", "M"),
            List.of(), png.toByteArray(), null, Map.of());
        assertThat(text(PdfFormTemplate.fill(mixedPdf, vals))).contains("F2026-11");

        // Logo passed when form has NO logo field still succeeds cleanly
        assertThat(text(PdfFormTemplate.fill(base, vals))).contains("F2026-11");

        // wrap() skips empty words created by leading spaces
        try (PDDocument doc = new PDDocument()) {
            org.apache.pdfbox.pdmodel.font.PDFont font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            assertThat(PdfFormTemplate.wrap(font, "  alpha   beta   gamma   delta  ", 40f)).isNotEmpty();
            // Single character wider than maxWidth exercises chunk.isEmpty() guard
            assertThat(PdfFormTemplate.wrap(font, "AB", 1f)).containsExactly("A", "B");
        }

        // Names dictionary without JavaScript entry is safe
        byte[] namesNoJs = changed(base, d ->
            d.getDocumentCatalog().setNames(new org.apache.pdfbox.pdmodel.PDDocumentNameDictionary(d.getDocumentCatalog())));
        assertThat(PdfFormTemplate.analyse(namesNoJs).found()).containsExactly("invoice.number");

        // Missing number only (has issueDate) + zero-height logo widget + unknown line placeholder key
        assertThat(PdfFormTemplate.key("line.unknown.1")).isNull();
        byte[] noNumberForm;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDAcroForm acro = new PDAcroForm(doc);
            doc.getDocumentCatalog().setAcroForm(acro);

            PDTextField dateField = new PDTextField(acro);
            dateField.setPartialName("document_issueDate");
            dateField.getWidgets().getFirst().setRectangle(new PDRectangle(50, 700, 100, 20));
            dateField.getWidgets().getFirst().setPage(page);
            page.getAnnotations().add(dateField.getWidgets().getFirst());
            acro.getFields().add(dateField);

            PDTextField zeroHeightLogo = new PDTextField(acro);
            zeroHeightLogo.setPartialName("logo");
            zeroHeightLogo.getWidgets().getFirst().setRectangle(new PDRectangle(50, 650, 40, 0));
            zeroHeightLogo.getWidgets().getFirst().setPage(page);
            page.getAnnotations().add(zeroHeightLogo.getWidgets().getFirst());
            acro.getFields().add(zeroHeightLogo);

            doc.save(out);
            noNumberForm = out.toByteArray();
        }
        assertThat(text(PdfFormTemplate.fill(noNumberForm, vals))).contains("F2026-11");
    }

    @Test
    void coversNullResourcesMissingLogoRectZeroPageFormCrStrippingSizeNullAndCorruptLogoIoError() throws IOException {
        assertThat(PdfFormTemplate.size(null)).isEqualTo("0");
        assertThat(PdfFormTemplate.size("/Helv Tf 0 g")).isEqualTo("0");
        assertThat(PdfFormTemplate.size("/Helv 11.5 Tf 0 g")).isEqualTo("11.5");

        // Form without default resources (null DR), a logo widget without a /Rect, and CRLF text inside a form field
        byte[] noDrForm;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDAcroForm acro = new PDAcroForm(doc);
            acro.getCOSObject().removeItem(COSName.DR);
            doc.getDocumentCatalog().setAcroForm(acro);

            PDTextField logoNoRect = new PDTextField(acro);
            logoNoRect.setPartialName("logo");
            PDAnnotationWidget w = logoNoRect.getWidgets().getFirst();
            w.getCOSObject().removeItem(COSName.RECT);
            w.setPage(page);
            page.getAnnotations().add(w);
            acro.getFields().add(logoNoRect);

            PDTextField numField = new PDTextField(acro);
            numField.setPartialName("invoice_number");
            numField.setMultiline(true);
            numField.getWidgets().getFirst().setRectangle(new PDRectangle(50, 700, 200, 40));
            numField.getWidgets().getFirst().setPage(page);
            page.getAnnotations().add(numField.getWidgets().getFirst());
            acro.getFields().add(numField);

            doc.save(out);
            noDrForm = out.toByteArray();
        }
        DocxTemplate.Values crVals = new DocxTemplate.Values(
            Map.of("document.number", "F2026-CR\r\nOK"), List.of(), null, null, Map.of());
        assertThat(text(PdfFormTemplate.fill(noDrForm, crVals))).contains("F2026-CR", "OK");

        // Zero-page PDF with a logo widget exercises document.getNumberOfPages() == 0 -> page == null
        byte[] zeroPageForm;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDAcroForm acro = new PDAcroForm(doc);
            doc.getDocumentCatalog().setAcroForm(acro);
            PDTextField logoField = new PDTextField(acro);
            logoField.setPartialName("logo");
            logoField.getWidgets().getFirst().setRectangle(new PDRectangle(10, 10, 40, 20));
            acro.getFields().add(logoField);
            doc.save(out);
            zeroPageForm = out.toByteArray();
        }
        assertThat(PdfFormTemplate.fill(zeroPageForm, crVals)).isNotEmpty();

        // Corrupt PNG bytes (>=16 bytes so PDFBox detects PNG header) trigger IOException wrapped in UncheckedIOException
        byte[] logoForm = form(List.of("logo"));
        byte[] corruptPng = new byte[] {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01
        };
        DocxTemplate.Values badLogo = new DocxTemplate.Values(Map.of(), List.of(), corruptPng, null, Map.of());
        assertThatThrownBy(() -> PdfFormTemplate.fill(logoForm, badLogo))
            .isInstanceOf(java.io.UncheckedIOException.class)
            .hasMessageContaining("Could not fill the PDF form");
    }
}
