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
                doc.protect(new StandardProtectionPolicy("owner", "user", new AccessPermission()));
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
}
