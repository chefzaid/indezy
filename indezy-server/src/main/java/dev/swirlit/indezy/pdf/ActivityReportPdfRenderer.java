package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.DocumentLetterhead;
import dev.swirlit.indezy.model.DocumentLogo;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.enums.ActivityReportLayout;
import dev.swirlit.indezy.repository.DocumentFontFileRepository;
import dev.swirlit.indezy.repository.DocumentLetterheadRepository;
import dev.swirlit.indezy.repository.DocumentLogoRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

/**
 * Renders activity reports as PDF with Apache PDFBox (ADR 0008): A4 portrait for the daily table, A4 landscape for the
 * calendar grid. Respects the freelancer's billing branding (accent colour, uploaded font, logo, and optional A4
 * letterhead on portrait layouts).
 */
@Component
public final class ActivityReportPdfRenderer {

    private static final PDRectangle LANDSCAPE = new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth());

    private final BillingFonts fonts = new BillingFonts();
    private DocumentFontFileRepository uploadedFonts;
    private DocumentLetterheadRepository letterheads;
    private DocumentLogoRepository logos;

    /** Where the company logos are read, as for the invoices; without it, as in tests, reports print none. */
    @Autowired(required = false)
    public void setLogos(DocumentLogoRepository logos) {
        this.logos = logos;
    }

    /** Where the uploaded fonts are read; without it, as in tests, reports print in the bundled ones. */
    @Autowired(required = false)
    public void setFonts(DocumentFontFileRepository repository) {
        this.uploadedFonts = repository;
    }

    /** Where the letterheads are read; without it, as in tests, reports are drawn on blank pages. */
    @Autowired(required = false)
    public void setLetterheads(DocumentLetterheadRepository repository) {
        this.letterheads = repository;
    }

    public byte[] render(ActivityReportDocument report) {
        return render(report, List.of());
    }

    public byte[] render(ActivityReportDocument report, List<String> missionLogBullets) {
        boolean grid = report.template().layout() == ActivityReportLayout.CALENDAR_GRID;
        ActivityReportDocument.Company company = report.company();
        byte[] letterheadPdf = !grid ? letterheadOf(company) : null;
        try (PDDocument document = new PDDocument();
             Letterhead letterhead = letterheadPdf == null ? null : Letterhead.open(letterheadPdf, document)) {
            BillingFonts.Faces faces = facesOf(company);
            PDFont regular = PDType0Font.load(document, new ByteArrayInputStream(faces.regular()));
            PDFont bold = PDType0Font.load(document, new ByteArrayInputStream(faces.bold()));
            PdfPageWriter.Margins margins = letterhead != null && company != null ?
                PdfPageWriter.Margins.ofMillimetres(company.letterheadTopMm(), company.letterheadBottomMm()) :
                new PdfPageWriter.Margins(PdfPageWriter.MARGIN, PdfPageWriter.MARGIN);
            ActivityReportPage page;
            try (PdfPageWriter writer = new PdfPageWriter(document, grid ? LANDSCAPE : PDRectangle.A4, regular, bold, margins)) {
                page = new ActivityReportPage(writer, report, logoOf(company), missionLogBullets);
                writer.zones(page.zones());
                page.write();
            }
            if (letterhead != null) {
                letterhead.drawUnder(document);
            }
            PDDocumentInformation information = document.getDocumentInformation();
            information.setTitle(page.title() + " - " + page.monthTitle());
            PdfLanguage.declare(document, report.template().language());
            information.setAuthor(report.consultantName());
            information.setCreator("Indezy");
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.save(output);
            return output.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not render the activity report", e);
        }
    }

    private BillingFonts.Faces facesOf(ActivityReportDocument.Company company) {
        InvoiceSeller styling = new InvoiceSeller();
        if (company != null) {
            styling.setFont(company.font());
            styling.setFontFileId(company.fontFileId());
            styling.setTheme(company.theme());
        }
        return fonts.of(styling, uploadedFonts);
    }

    private byte[] letterheadOf(ActivityReportDocument.Company company) {
        return letterheads == null || company == null || company.letterheadId() == null ? null :
            letterheads.findById(company.letterheadId()).map(DocumentLetterhead::getContent).orElse(null);
    }

    private byte[] logoOf(ActivityReportDocument.Company company) {
        return logos == null || company == null || company.logoId() == null ? null :
            logos.findById(company.logoId()).map(DocumentLogo::getContent).orElse(null);
    }
}
