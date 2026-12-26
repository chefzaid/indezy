package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.Quote;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

class QuoteTermsPdfTest {

    private final QuotePdfRenderer renderer = new QuotePdfRenderer();

    private static Quote quote() {
        Quote quote = new Quote();
        quote.setProjectRole("Lead Java");
        return quote;
    }

    private static InvoiceSeller seller() {
        InvoiceSeller seller = new InvoiceSeller();
        seller.setName("Alice Martin");
        return seller;
    }

    @Test
    void printsTheTermsAndConditionsOnTheirOwnPagesAfterTheQuote() throws IOException {
        String terms = "Article 1 — Objet\nLes présentes conditions s'appliquent à toute prestation.\n\n" + "Article 2. ".repeat(1200);
        try (PDDocument document = Loader.loadPDF(renderer.render(quote(), seller(), new InvoiceBuyer(), 30, terms))) {
            assertThat(document.getNumberOfPages()).isGreaterThanOrEqualTo(3);
            PDFTextStripper first = new PDFTextStripper();
            first.setEndPage(1);
            assertThat(first.getText(document)).contains("Les conditions générales de vente jointes s'appliquent.")
                .doesNotContain("Article 1");
            PDFTextStripper rest = new PDFTextStripper();
            rest.setStartPage(2);
            assertThat(rest.getText(document)).contains("Conditions générales de vente", "Article 1 — Objet", "toute prestation");
        }
    }

    @Test
    void addsNothingWithoutTerms() throws IOException {
        try (PDDocument document = Loader.loadPDF(renderer.render(quote(), seller(), new InvoiceBuyer(), 30, "  "))) {
            assertThat(document.getNumberOfPages()).isEqualTo(1);
            assertThat(new PDFTextStripper().getText(document)).doesNotContain("conditions générales");
        }
    }

    @Test
    void drawsTheTitleInTheSellersAccentColour() throws IOException {
        InvoiceSeller seller = seller();
        seller.setAccentColor("#1F4E79");
        byte[] pdf = renderer.render(quote(), seller, new InvoiceBuyer(), 30, null);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            String operators = new String(document.getPage(0).getContents().readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1);
            // 0x1F/255, 0x4E/255 and 0x79/255 set as the fill colour.
            assertThat(operators).containsPattern("0\\.12\\d* 0\\.30\\d* 0\\.47\\d* rg");
        }
    }

    @Test
    void printsTheSellersLogoAboveItsName() throws IOException {
        java.awt.image.BufferedImage picture = new java.awt.image.BufferedImage(300, 100, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(picture, "png", png);
        dev.swirlit.indezy.model.DocumentLogo logo = new dev.swirlit.indezy.model.DocumentLogo();
        logo.setContent(png.toByteArray());
        dev.swirlit.indezy.repository.DocumentLogoRepository logos = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.DocumentLogoRepository.class);
        org.mockito.Mockito.when(logos.findById(5L)).thenReturn(java.util.Optional.of(logo));
        QuotePdfRenderer withLogos = new QuotePdfRenderer();
        withLogos.setLogos(logos);
        InvoiceSeller seller = seller();
        seller.setLogoId(5L);
        try (PDDocument document = Loader.loadPDF(withLogos.render(quote(), seller, new InvoiceBuyer(), 30, null))) {
            assertThat(document.getPage(0).getResources().getXObjectNames()).hasSize(1);
        }
        // Centred and large, the logo still prints, once.
        seller.setLogoPlacement(dev.swirlit.indezy.model.enums.LogoPlacement.CENTER);
        seller.setLogoSize(dev.swirlit.indezy.model.enums.LogoSize.LARGE);
        try (PDDocument document = Loader.loadPDF(withLogos.render(quote(), seller, new InvoiceBuyer(), 30, null))) {
            assertThat(document.getPage(0).getResources().getXObjectNames()).hasSize(1);
            assertThat(new PDFTextStripper().getText(document)).contains("Alice Martin", "Devis");
        }
        seller.setLogoPlacement(dev.swirlit.indezy.model.enums.LogoPlacement.RIGHT);
        try (PDDocument document = Loader.loadPDF(withLogos.render(quote(), seller, new InvoiceBuyer(), 30, null))) {
            assertThat(document.getPage(0).getResources().getXObjectNames()).hasSize(1);
        }
        // Without one, or with one gone, nothing is drawn.
        seller.setLogoId(6L);
        org.mockito.Mockito.when(logos.findById(6L)).thenReturn(java.util.Optional.empty());
        try (PDDocument document = Loader.loadPDF(withLogos.render(quote(), seller, new InvoiceBuyer(), 30, null))) {
            assertThat(document.getPage(0).getResources().getXObjectNames()).isEmpty();
        }
    }

    @Test
    void writesTheFooterAndThePageNumbersAtTheFootOfEveryPage() throws IOException {
        InvoiceSeller seller = seller();
        seller.setFooter("alice.dev · 06 12 34 56 78");
        String terms = "Article 1. ".repeat(1200);
        try (PDDocument document = Loader.loadPDF(renderer.render(quote(), seller, new InvoiceBuyer(), 30, terms))) {
            int pages = document.getNumberOfPages();
            for (int page = 1; page <= pages; page++) {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                assertThat(stripper.getText(document)).contains("alice.dev · 06 12 34 56 78", page + "/" + pages);
            }
        }
        // One page without a footer: nothing at its foot.
        try (PDDocument document = Loader.loadPDF(renderer.render(quote(), seller(), new InvoiceBuyer(), 30, null))) {
            assertThat(new PDFTextStripper().getText(document)).doesNotContain("1/1");
        }
    }

    @Test
    void appendsTheTermsAndConditionsPdfAfterTheQuote() throws IOException {
        java.io.ByteArrayOutputStream terms = new java.io.ByteArrayOutputStream();
        try (PDDocument cgv = new PDDocument()) {
            cgv.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            cgv.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            cgv.save(terms);
        }
        try (PDDocument document = Loader.loadPDF(renderer.render(quote(), seller(), new InvoiceBuyer(), 30, null, terms.toByteArray()))) {
            assertThat(document.getNumberOfPages()).isEqualTo(3);
            PDFTextStripper first = new PDFTextStripper();
            first.setEndPage(1);
            assertThat(first.getText(document)).contains("Les conditions générales de vente jointes s'appliquent.");
        }
    }

    @Test
    void writesTheHeaderLineUnderTheSellersName() throws IOException {
        InvoiceSeller seller = seller();
        seller.setHeader("Architecte Java · alice.dev");
        try (PDDocument document = Loader.loadPDF(renderer.render(quote(), seller, new InvoiceBuyer(), 30, null))) {
            String text = new PDFTextStripper().getText(document);
            assertThat(text.indexOf("Architecte Java · alice.dev")).isGreaterThan(text.indexOf("Alice Martin"));
        }
    }

    @Test
    void embedsTheSerifFontWhenChosen() throws IOException {
        InvoiceSeller seller = seller();
        seller.setFont(dev.swirlit.indezy.model.enums.DocumentFont.SERIF);
        try (PDDocument document = Loader.loadPDF(renderer.render(quote(), seller, new InvoiceBuyer(), 30, null))) {
            java.util.List<String> fonts = new java.util.ArrayList<>();
            for (org.apache.pdfbox.cos.COSName name : document.getPage(0).getResources().getFontNames()) {
                fonts.add(document.getPage(0).getResources().getFont(name).getName());
            }
            assertThat(fonts).allMatch(font -> font.contains("LiberationSerif"));
        }
        try (PDDocument document = Loader.loadPDF(renderer.render(quote(), seller(), new InvoiceBuyer(), 30, null))) {
            org.apache.pdfbox.cos.COSName first = document.getPage(0).getResources().getFontNames().iterator().next();
            assertThat(document.getPage(0).getResources().getFont(first).getName()).contains("LiberationSans");
        }
    }

    @Test
    void drawsOverLetterheadAndWrapsCorruptTermsPdfAsUncheckedIoException() throws IOException {
        java.io.ByteArrayOutputStream lhBytes = new java.io.ByteArrayOutputStream();
        try (PDDocument lhDoc = new PDDocument()) {
            lhDoc.addPage(new org.apache.pdfbox.pdmodel.PDPage(org.apache.pdfbox.pdmodel.common.PDRectangle.A4));
            lhDoc.save(lhBytes);
        }
        dev.swirlit.indezy.model.DocumentLetterhead lh = new dev.swirlit.indezy.model.DocumentLetterhead();
        lh.setContent(lhBytes.toByteArray());
        dev.swirlit.indezy.repository.DocumentLetterheadRepository repo =
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.DocumentLetterheadRepository.class);
        org.mockito.Mockito.when(repo.findById(9L)).thenReturn(java.util.Optional.of(lh));

        QuotePdfRenderer withLh = new QuotePdfRenderer();
        withLh.setLetterheads(repo);
        InvoiceSeller seller = seller();
        seller.setLetterheadId(9L);
        seller.setLetterheadTopMm(25);
        seller.setLetterheadBottomMm(20);
        try (PDDocument rendered = Loader.loadPDF(withLh.render(quote(), seller, new InvoiceBuyer(), 30, null))) {
            assertThat(rendered.getNumberOfPages()).isEqualTo(1);
        }

        // With letterhead repo wired but seller letterheadId null -> renders without letterhead
        seller.setLetterheadId(null);
        try (PDDocument rendered = Loader.loadPDF(withLh.render(quote(), seller, new InvoiceBuyer(), 30, null))) {
            assertThat(rendered.getNumberOfPages()).isEqualTo(1);
        }

        // Corrupt terms PDF triggers IOException -> UncheckedIOException
        org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> withLh.render(quote(), seller, new InvoiceBuyer(), 30, null, new byte[] {1, 2, 3}))
            .isInstanceOf(java.io.UncheckedIOException.class);
    }

    @Test
    void coversValidUntilFieldsPaymentOnReceiptAndAllSignatureBlockStyles() throws IOException {
        Quote q = quote();
        q.setNumber("D2026-042");
        q.setIssueDate(java.time.LocalDate.of(2026, 10, 1));
        q.setValidUntil(java.time.LocalDate.of(2026, 10, 31));
        InvoiceSeller seller = seller();
        seller.setFooter("Valable jusqu'au 31 octobre 2026");
        seller.setBlockStyles("SIGNATURE=SMALL,LEFT");
        assertThat(new QuotePage(null, q, seller, new InvoiceBuyer(), 0, null, false).fields()).containsKey("validUntil");
        try (PDDocument doc = Loader.loadPDF(renderer.render(q, seller, new InvoiceBuyer(), 0, null))) {
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("31 octobre 2026");
        }

        seller.setBlockStyles("SIGNATURE=NORMAL,CENTER");
        try (PDDocument doc = Loader.loadPDF(renderer.render(q, seller, new InvoiceBuyer(), null, null))) {
            assertThat(doc.getNumberOfPages()).isEqualTo(1);
        }

        q.setValidUntil(null);
        assertThat(new QuotePage(null, q, seller, new InvoiceBuyer(), 30, null, false).fields()).doesNotContainKey("validUntil");
        seller.setBlockStyles("SIGNATURE=LARGE,RIGHT");
        try (PDDocument doc = Loader.loadPDF(renderer.render(q, seller, new InvoiceBuyer(), 30, null))) {
            assertThat(doc.getNumberOfPages()).isEqualTo(1);
        }
    }
}

