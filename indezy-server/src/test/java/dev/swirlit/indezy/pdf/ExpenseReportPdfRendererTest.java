package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.DocumentLogo;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.DocumentLogoRepository;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExpenseReportPdfRendererTest {

    private static byte[] pngBytes() throws Exception {
        BufferedImage img = new BufferedImage(32, 24, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static byte[] pdfBytes(boolean encrypted) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            if (encrypted) {
                // Empty user password loads cleanly with source.isEncrypted() == true.
                doc.protect(new StandardProtectionPolicy("owner", "", new AccessPermission()));
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void rendersReportWithPdfImageCorruptEncryptedAndWebpReceiptsPlusLogo() throws Exception {
        byte[] png = pngBytes();
        byte[] validPdf = pdfBytes(false);
        byte[] encryptedPdf = pdfBytes(true);
        byte[] badPdf = "not a pdf".getBytes(StandardCharsets.UTF_8);
        byte[] badImage = "not an image".getBytes(StandardCharsets.UTF_8);
        byte[] fakeWebp = "RIFF\0\0\0\0WEBPcorrupt".getBytes(StandardCharsets.ISO_8859_1);

        var r1 = new ExpenseReportDocument.Receipt("application/pdf", validPdf);
        assertThat(r1).isEqualTo(new ExpenseReportDocument.Receipt("application/pdf", validPdf));
        assertThat(r1.hashCode()).isEqualTo(new ExpenseReportDocument.Receipt("application/pdf", validPdf).hashCode());
        assertThat(r1.toString()).contains("application/pdf");

        List<ExpenseReportDocument.Line> lines = List.of(
            new ExpenseReportDocument.Line(1, LocalDate.of(2026, 6, 2), "Train", "Paris-Lyon",
                new BigDecimal("100.00"), BigDecimal.ZERO, new BigDecimal("100.00"), true, false, r1),
            new ExpenseReportDocument.Line(2, LocalDate.of(2026, 6, 3), "Repas", "Déjeuner",
                new BigDecimal("16.67"), new BigDecimal("3.33"), new BigDecimal("20.00"), false, false,
                new ExpenseReportDocument.Receipt("image/png", png)),
            new ExpenseReportDocument.Line(3, LocalDate.of(2026, 6, 4), "Hotel", "Locked PDF",
                new BigDecimal("100.00"), BigDecimal.ZERO, new BigDecimal("100.00"), false, false,
                new ExpenseReportDocument.Receipt("application/pdf", encryptedPdf)),
            new ExpenseReportDocument.Line(4, LocalDate.of(2026, 6, 5), "Taxi", "Corrupt PDF",
                new BigDecimal("30.00"), BigDecimal.ZERO, new BigDecimal("30.00"), false, false,
                new ExpenseReportDocument.Receipt("application/pdf", badPdf)),
            new ExpenseReportDocument.Line(5, LocalDate.of(2026, 6, 6), "Logiciel", "Bad image",
                new BigDecimal("15.00"), BigDecimal.ZERO, new BigDecimal("15.00"), false, false,
                new ExpenseReportDocument.Receipt("image/jpeg", badImage)),
            new ExpenseReportDocument.Line(6, LocalDate.of(2026, 6, 7), "Divers", "Bad WebP",
                new BigDecimal("10.00"), BigDecimal.ZERO, new BigDecimal("10.00"), false, false,
                new ExpenseReportDocument.Receipt("image/webp", fakeWebp)),
            new ExpenseReportDocument.Line(7, LocalDate.of(2026, 6, 8), "IK", "50 km",
                new BigDecimal("30.00"), BigDecimal.ZERO, new BigDecimal("30.00"), false, true, null)
        );

        DocumentLogoRepository logos = mock(DocumentLogoRepository.class);
        DocumentLogo logo = new DocumentLogo();
        logo.setContent(png);
        when(logos.findById(7L)).thenReturn(Optional.of(logo));

        ActivityReportDocument.Company company = new ActivityReportDocument.Company(
            "Swirl SASU", List.of("1 rue de Paris"), List.of("SIRET 12345678901234"), 7L, "#112233");
        ExpenseReportDocument doc = new ExpenseReportDocument(
            DocumentLanguage.FR, "Zaid Dev", YearMonth.of(2026, 6), "Architecte Java", lines, company);

        ExpenseReportPdfRenderer renderer = new ExpenseReportPdfRenderer();
        renderer.setLogos(logos);
        byte[] rendered = renderer.render(doc);

        try (PDDocument out = Loader.loadPDF(rendered)) {
            // 1 summary page + 6 receipt pages (1 PDF + 1 PNG + 4 unreadable fallbacks)
            assertThat(out.getNumberOfPages()).isEqualTo(7);
        }
    }

    @Test
    void coversEmptyPdfScaledAndBmpImagesOversizedImageShortHeaderAndMissingLogos() throws Exception {
        // 0-page PDF
        byte[] emptyPdf;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.save(out);
            emptyPdf = out.toByteArray();
        }
        // Large PNG that needs scaling to fit A4 printable area
        BufferedImage bigImg = new BufferedImage(1000, 1200, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream bigOut = new ByteArrayOutputStream();
        ImageIO.write(bigImg, "png", bigOut);
        byte[] bigPng = bigOut.toByteArray();

        // WBMP image is unsupported by PDFBox createFromByteArray, triggering the ImageIO + LosslessFactory fallback
        BufferedImage wbmpImg = new BufferedImage(16, 16, BufferedImage.TYPE_BYTE_BINARY);
        ByteArrayOutputStream wbmpOut = new ByteArrayOutputStream();
        ImageIO.write(wbmpImg, "wbmp", wbmpOut);
        byte[] wbmp = wbmpOut.toByteArray();

        // PNG header declaring 10000x10000 pixels (> MAX_PIXELS) so ImageDimensions.checkMaxPixels rejects it
        byte[] hugePngHeader = new byte[] {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x27, 0x10, 0x00, 0x00, 0x27, 0x10,
            0x08, 0x02, 0x00, 0x00, 0x00
        };
        byte[] emptyBytes = new byte[0];
        byte[] riffVariants1 = "RXFF\0\0\0\0WEBP".getBytes(StandardCharsets.ISO_8859_1);
        byte[] riffVariants2 = "RIXF\0\0\0\0WEBP".getBytes(StandardCharsets.ISO_8859_1);
        byte[] riffVariants3 = "RIFX\0\0\0\0WEBP".getBytes(StandardCharsets.ISO_8859_1);
        byte[] riffVariants4 = "RIFF\0\0\0\0WAVE".getBytes(StandardCharsets.ISO_8859_1);
        byte[] riffVariants4b = "RIFF\0\0\0\0XEBP".getBytes(StandardCharsets.ISO_8859_1);
        byte[] riffVariants5 = "RIFF\0\0\0\0WXBP".getBytes(StandardCharsets.ISO_8859_1);
        byte[] riffVariants6 = "RIFF\0\0\0\0WEXP".getBytes(StandardCharsets.ISO_8859_1);
        byte[] riffVariants7 = "RIFF\0\0\0\0WEBX".getBytes(StandardCharsets.ISO_8859_1);

        List<ExpenseReportDocument.Line> lines = List.of(
            new ExpenseReportDocument.Line(1, LocalDate.of(2026, 6, 1), "Travel", "Empty PDF",
                new BigDecimal("10.00"), BigDecimal.ZERO, new BigDecimal("10.00"), false, false,
                new ExpenseReportDocument.Receipt("application/pdf", emptyPdf)),
            new ExpenseReportDocument.Line(2, LocalDate.of(2026, 6, 2), "Meals", "Big PNG",
                new BigDecimal("20.00"), BigDecimal.ZERO, new BigDecimal("20.00"), false, false,
                new ExpenseReportDocument.Receipt("image/png", bigPng)),
            new ExpenseReportDocument.Line(3, LocalDate.of(2026, 6, 3), "Hardware", "WBMP",
                new BigDecimal("30.00"), BigDecimal.ZERO, new BigDecimal("30.00"), false, false,
                new ExpenseReportDocument.Receipt("image/vnd.wap.wbmp", wbmp)),
            new ExpenseReportDocument.Line(4, LocalDate.of(2026, 6, 4), "Other", "Huge",
                new BigDecimal("40.00"), BigDecimal.ZERO, new BigDecimal("40.00"), false, false,
                new ExpenseReportDocument.Receipt("image/png", hugePngHeader)),
            new ExpenseReportDocument.Line(5, LocalDate.of(2026, 6, 5), "Other", "Empty",
                new BigDecimal("5.00"), BigDecimal.ZERO, new BigDecimal("5.00"), false, false,
                new ExpenseReportDocument.Receipt("image/png", emptyBytes)),
            new ExpenseReportDocument.Line(6, LocalDate.of(2026, 6, 6), "Other", "RXFF",
                new BigDecimal("6.00"), BigDecimal.ZERO, new BigDecimal("6.00"), false, false,
                new ExpenseReportDocument.Receipt("image/webp", riffVariants1)),
            new ExpenseReportDocument.Line(7, LocalDate.of(2026, 6, 7), "Other", "RIXF",
                new BigDecimal("6.00"), BigDecimal.ZERO, new BigDecimal("6.00"), false, false,
                new ExpenseReportDocument.Receipt("image/webp", riffVariants2)),
            new ExpenseReportDocument.Line(8, LocalDate.of(2026, 6, 8), "Other", "RIFX",
                new BigDecimal("6.00"), BigDecimal.ZERO, new BigDecimal("6.00"), false, false,
                new ExpenseReportDocument.Receipt("image/webp", riffVariants3)),
            new ExpenseReportDocument.Line(9, LocalDate.of(2026, 6, 9), "Other", "WAVE",
                new BigDecimal("6.00"), BigDecimal.ZERO, new BigDecimal("6.00"), false, false,
                new ExpenseReportDocument.Receipt("image/webp", riffVariants4)),
            new ExpenseReportDocument.Line(10, LocalDate.of(2026, 6, 9), "Other", "XEBP",
                new BigDecimal("6.00"), BigDecimal.ZERO, new BigDecimal("6.00"), false, false,
                new ExpenseReportDocument.Receipt("image/webp", riffVariants4b)),
            new ExpenseReportDocument.Line(11, LocalDate.of(2026, 6, 10), "Other", "WXBP",
                new BigDecimal("6.00"), BigDecimal.ZERO, new BigDecimal("6.00"), false, false,
                new ExpenseReportDocument.Receipt("image/webp", riffVariants5)),
            new ExpenseReportDocument.Line(12, LocalDate.of(2026, 6, 11), "Other", "WEXP",
                new BigDecimal("6.00"), BigDecimal.ZERO, new BigDecimal("6.00"), false, false,
                new ExpenseReportDocument.Receipt("image/webp", riffVariants6)),
            new ExpenseReportDocument.Line(13, LocalDate.of(2026, 6, 12), "Other", "WEBX",
                new BigDecimal("6.00"), BigDecimal.ZERO, new BigDecimal("6.00"), false, false,
                new ExpenseReportDocument.Receipt("image/webp", riffVariants7))
        );

        // Without logos repository (null) and null company
        ExpenseReportPdfRenderer noLogos = new ExpenseReportPdfRenderer();
        byte[] renderedNoLogo = noLogos.render(new ExpenseReportDocument(
            DocumentLanguage.EN, "Zaid Dev", YearMonth.of(2026, 6), null, lines, null));
        try (PDDocument out = Loader.loadPDF(renderedNoLogo)) {
            assertThat(out.getNumberOfPages()).isEqualTo(14);
        }

        // With logos repository set, company without logoId and company with missing logoId
        DocumentLogoRepository logos = mock(DocumentLogoRepository.class);
        when(logos.findById(99L)).thenReturn(Optional.empty());
        noLogos.setLogos(logos);
        ActivityReportDocument.Company noLogoId = new ActivityReportDocument.Company("Co", List.of(), List.of(), null, null);
        assertThat(noLogos.render(new ExpenseReportDocument(DocumentLanguage.EN, "Zaid", YearMonth.of(2026, 6), null, List.of(), noLogoId)))
            .isNotEmpty();
        ActivityReportDocument.Company missingLogo = new ActivityReportDocument.Company("Co", List.of(), List.of(), 99L, null);
        assertThat(noLogos.render(new ExpenseReportDocument(DocumentLanguage.EN, "Zaid", YearMonth.of(2026, 6), null, List.of(), missingLogo)))
            .isNotEmpty();
        // logos repo set with null company & short (<12 bytes) receipt triggering isWebp short-length branch
        ExpenseReportDocument.Line shortReceipt = new ExpenseReportDocument.Line(1, LocalDate.of(2026, 6, 1), "Other", "Short",
            BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, false, false,
            new ExpenseReportDocument.Receipt("image/webp", "RIFF".getBytes(StandardCharsets.ISO_8859_1)));
        assertThat(noLogos.render(new ExpenseReportDocument(DocumentLanguage.EN, "Zaid", YearMonth.of(2026, 6), null, List.of(shortReceipt), null)))
            .isNotEmpty();

        // runTranscoder: happy stdout pass-through, non-zero exit returns empty, missing binary returns empty, interrupted returns empty
        byte[] echoed = ExpenseReportPdfRenderer.runTranscoder(new String[] {"sh", "-c", "cat"}, "png-bytes-ok".getBytes(StandardCharsets.UTF_8));
        assertThat(echoed).isEqualTo("png-bytes-ok".getBytes(StandardCharsets.UTF_8));
        assertThat(ExpenseReportPdfRenderer.runTranscoder(new String[] {"sh", "-c", "exit 1"}, new byte[] {1})).isEmpty();
        assertThat(ExpenseReportPdfRenderer.runTranscoder(new String[] {"/nonexistent-binary-indezy"}, new byte[] {1})).isEmpty();
        Thread.currentThread().interrupt();
        assertThat(ExpenseReportPdfRenderer.runTranscoder(new String[] {"sh", "-c", "sleep 2"}, new byte[0])).isEmpty();
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void expenseReportPageCoversLongWrappedDetailBlankDetailMultiPageAndNullAmountCaption() throws Exception {
        java.util.List<ExpenseReportDocument.Line> many = new java.util.ArrayList<>();
        many.add(new ExpenseReportDocument.Line(1, LocalDate.of(2026, 6, 1), "Déplacement",
            "Billet TGV Paris-Lyon aller-retour première classe pour atelier architecture et revue technique avec toute l'équipe client",
            new BigDecimal("120.00"), BigDecimal.ZERO, new BigDecimal("120.00"), true, false, null));
        many.add(new ExpenseReportDocument.Line(2, LocalDate.of(2026, 6, 2), "Repas", "   ",
            new BigDecimal("15.00"), BigDecimal.ZERO, new BigDecimal("15.00"), false, false, null));
        many.add(new ExpenseReportDocument.Line(3, LocalDate.of(2026, 6, 3), "Divers", null,
            new BigDecimal("10.00"), BigDecimal.ZERO, new BigDecimal("10.00"), false, false, null));
        for (int i = 4; i <= 60; i++) {
            many.add(new ExpenseReportDocument.Line(i, LocalDate.of(2026, 6, ((i - 1) % 28) + 1), "Repas", "Déjeuner mission #" + i,
                new BigDecimal("18.00"), new BigDecimal("2.00"), new BigDecimal("20.00"), false, false, null));
        }

        ExpenseReportPdfRenderer renderer = new ExpenseReportPdfRenderer();
        byte[] rendered = renderer.render(new ExpenseReportDocument(
            DocumentLanguage.FR, "Zaid Dev", YearMonth.of(2026, 6), "Lead Java", many, null));
        try (PDDocument out = Loader.loadPDF(rendered)) {
            assertThat(out.getNumberOfPages()).isGreaterThanOrEqualTo(2);
        }

        ExpenseReportDocument.Line nullAmount = new ExpenseReportDocument.Line(
            1, LocalDate.of(2026, 6, 1), "Divers", null, null, null, null, false, false, null);
        assertThat(ExpenseReportPage.caption(nullAmount, DocumentLanguage.FR)).contains("0,00");
    }
}
