package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.DocumentLogo;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.DocumentLogoRepository;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.multipdf.PDFMergerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Renders a month's expense report as an A4 PDF with Apache PDFBox (ADR 0008), the receipts appended after it in the
 * order of the expenses: a PDF receipt's pages as they are, an image on a page of its own, each under a caption naming
 * its expense; one that cannot be read (a protected PDF, an image format PDFBox does not draw) a page saying so.
 */
@Component
public final class ExpenseReportPdfRenderer {

    private static final float MARGIN = 36;
    private static final float CAPTION = 9;
    private final byte[] regularFont = PdfFonts.read(PdfFonts.REGULAR);
    private final byte[] boldFont = PdfFonts.read(PdfFonts.BOLD);
    private DocumentLogoRepository logos;

    /** Where the company logos are read, as for the invoices; without it, as in tests, reports print none. */
    @Autowired(required = false)
    public void setLogos(DocumentLogoRepository logos) {
        this.logos = logos;
    }

    public byte[] render(ExpenseReportDocument report) {
        List<PDDocument> appended = new ArrayList<>();
        try (PDDocument document = new PDDocument()) {
            PDFont regular = PDType0Font.load(document, new ByteArrayInputStream(regularFont));
            PDFont bold = PDType0Font.load(document, new ByteArrayInputStream(boldFont));
            ExpenseReportPage page;
            try (PdfPageWriter writer = new PdfPageWriter(document, PDRectangle.A4, regular, bold)) {
                page = new ExpenseReportPage(writer, report, logoOf(report.company()));
                writer.zones(page.zones());
                page.write();
            }
            for (ExpenseReportDocument.Line line : report.lines()) {
                if (line.receipt() != null) {
                    appendReceipt(document, line, report.language(), new PDFont[] {regular, bold}, appended);
                }
            }
            PDDocumentInformation information = document.getDocumentInformation();
            information.setTitle(ExpenseReportLabel.TITLE.in(report.language()) + " - " + page.monthTitle());
            PdfLanguage.declare(document, report.language());
            information.setAuthor(report.consultantName());
            information.setCreator("Indezy");
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.save(output);
            return output.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not render the expense report", e);
        } finally {
            appended.forEach(ExpenseReportPdfRenderer::closeQuietly);
        }
    }

    /** The receipt after the pages before, captioned; kept open in {@code appended} until the report is saved. */
    private static void appendReceipt(PDDocument document, ExpenseReportDocument.Line line, DocumentLanguage language, PDFont[] fonts,
                                      List<PDDocument> appended) throws IOException {
        ExpenseReportDocument.Receipt receipt = line.receipt();
        String caption = ExpenseReportPage.caption(line, language);
        PDFont bold = fonts[1];
        if (receipt.pdf()) {
            PDDocument source;
            try {
                source = Loader.loadPDF(receipt.content());
            } catch (IOException unreadable) {
                unreadable(document, caption, language, fonts);
                return;
            }
            appended.add(source);
            if (source.isEncrypted() || source.getNumberOfPages() == 0) {
                unreadable(document, caption, language, fonts);
                return;
            }
            int first = document.getNumberOfPages();
            new PDFMergerUtility().appendDocument(document, source);
            PDPage page = document.getPage(first);
            try (PDPageContentStream stream = new PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                PDRectangle box = page.getMediaBox();
                // On a band of its own along the page's top edge, so that it stays readable over the receipt.
                stream.setNonStrokingColor(1f, 1f, 1f);
                stream.addRect(box.getLowerLeftX(), box.getUpperRightY() - 16, box.getWidth(), 16);
                stream.fill();
                caption(stream, caption, bold, box.getLowerLeftX() + 12, box.getUpperRightY() - 11);
            }
            return;
        }
        PDImageXObject image = image(document, receipt.content());
        if (image == null) {
            unreadable(document, caption, language, fonts);
            return;
        }
        PDPage page = captioned(document, caption, bold);
        PDRectangle box = page.getMediaBox();
        float maxWidth = box.getWidth() - 2 * MARGIN;
        float maxHeight = box.getHeight() - 2 * MARGIN - 20;
        float scale = Math.min(1f, Math.min(maxWidth / image.getWidth(), maxHeight / image.getHeight()));
        float width = image.getWidth() * scale;
        float height = image.getHeight() * scale;
        try (PDPageContentStream stream = new PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
            stream.drawImage(image, MARGIN, box.getHeight() - MARGIN - 20 - height, width, height);
        }
    }

    /** The image as PDFBox draws it (PNG, JPEG, GIF), or read by the JDK first; null when neither can. */
    private static PDImageXObject image(PDDocument document, byte[] content) {
        try {
            dev.swirlit.indezy.media.ImageDimensions.checkMaxPixels(content, dev.swirlit.indezy.media.ImageDimensions.MAX_PIXELS);
        } catch (IllegalArgumentException tooLarge) {
            return null;
        }
        try {
            return PDImageXObject.createFromByteArray(document, content, "receipt");
        } catch (IOException | IllegalArgumentException notDrawn) {
            try {
                BufferedImage read = ImageIO.read(new ByteArrayInputStream(content));
                return read == null ? null : LosslessFactory.createFromImage(document, read);
            } catch (IOException unreadable) {
                return null;
            }
        }
    }

    private static PDPage captioned(PDDocument document, String caption, PDFont bold) throws IOException {
        PDPage page = new PDPage(PDRectangle.A4);
        document.addPage(page);
        try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
            caption(stream, caption, bold, MARGIN, page.getMediaBox().getHeight() - MARGIN);
        }
        return page;
    }

    private static void unreadable(PDDocument document, String caption, DocumentLanguage language, PDFont[] fonts) throws IOException {
        PDPage page = captioned(document, caption, fonts[1]);
        try (PDPageContentStream stream = new PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
            stream.beginText();
            stream.setFont(fonts[0], CAPTION);
            stream.newLineAtOffset(MARGIN, page.getMediaBox().getHeight() - MARGIN - 20);
            stream.showText(ExpenseReportLabel.RECEIPT_UNREADABLE.in(language));
            stream.endText();
        }
    }

    private static void caption(PDPageContentStream stream, String caption, PDFont bold, float x, float baseline) throws IOException {
        stream.setNonStrokingColor(0f, 0f, 0f);
        stream.beginText();
        stream.setFont(bold, CAPTION);
        stream.newLineAtOffset(x, baseline);
        stream.showText(caption);
        stream.endText();
    }

    private byte[] logoOf(ActivityReportDocument.Company company) {
        return logos == null || company == null || company.logoId() == null ? null :
            logos.findById(company.logoId()).map(DocumentLogo::getContent).orElse(null);
    }

    private static void closeQuietly(PDDocument document) {
        try {
            document.close();
        } catch (IOException ignored) {
            // Only its memory is let go.
        }
    }
}
