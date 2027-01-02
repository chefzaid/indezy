package dev.swirlit.indezy.pdf;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import java.io.IOException;

/**
 * Stamps footer and running-header zones (including optional {@code {{logo}}}, {@code {{page}}}, and {@code {{pages}}}
 * tokens and footer rule) across every page of a finished {@link PDDocument} for {@link PdfPageWriter}.
 */
final class PdfZoneStamper {

    /** The height of the logo in a zone, in points. */
    private static final float ZONE_LOGO_HEIGHT = 12;
    /** The size of the footer's and the header's zones. */
    private static final float ZONE_SIZE = 7.5f;

    record Config(PDDocument document, PDRectangle pageSize, PDFont regular, float keptTop, float keptBottom,
                  PdfPageWriter.Zones zones, byte[] zoneLogoBytes, boolean footerRule) {
    }

    private final PdfPageWriter writer;
    private final Config config;
    private PDImageXObject zoneImage;

    PdfZoneStamper(PdfPageWriter writer, Config config) {
        this.writer = writer;
        this.config = config;
    }

    void stampAll() throws IOException {
        PDDocument document = config.document();
        int pages = document.getNumberOfPages();
        PdfPageWriter.Zones zones = config.zones();
        if (zones.empty() && pages < 2 && !config.footerRule()) {
            return;
        }
        float size = ZONE_SIZE;
        float margin = PdfPageWriter.MARGIN;
        PDRectangle pageSize = config.pageSize();
        float baseline = config.keptBottom() - margin / 2;
        float top = pageSize.getHeight() - config.keptTop() + margin / 2;
        float third = (pageSize.getWidth() - 2 * margin) / 3 - 6;
        zoneImage = loadLogo(document, config.zoneLogoBytes());
        for (int index = 0; index < pages; index++) {
            try (PDPageContentStream stamp = new PDPageContentStream(document, document.getPage(index),
                PDPageContentStream.AppendMode.APPEND, true, true)) {
                stamp.setNonStrokingColor(0.35f, 0.35f, 0.35f);
                if (config.footerRule()) {
                    stamp.setStrokingColor(0.35f, 0.35f, 0.35f);
                    stamp.setLineWidth(0.4f);
                    stamp.moveTo(margin, baseline + size + 4);
                    stamp.lineTo(pageSize.getWidth() - margin, baseline + size + 4);
                    stamp.stroke();
                }
                boolean thirds = zones.footerCenter() != null || zones.footerRight() != null;
                String right = zones.footerRight() != null ? zones.footerRight() : pages > 1 ? "{{page}}/{{pages}}" : null;
                float leftWidth = thirds ? third : pageSize.getWidth() - 2 * margin - 40;
                stampRow(stamp, baseline, PdfPageWriter.Zones.paged(zones.footerLeft(), index + 1, pages), leftWidth,
                    PdfPageWriter.Zones.paged(zones.footerCenter(), index + 1, pages),
                    PdfPageWriter.Zones.paged(right, index + 1, pages), third);
                if (index > 0) {
                    float half = pageSize.getWidth() / 2 - margin - 6;
                    stampRow(stamp, top, PdfPageWriter.Zones.paged(zones.headerLeft(), index + 1, pages), half, null,
                        PdfPageWriter.Zones.paged(zones.headerRight(), index + 1, pages), half);
                }
            }
        }
    }

    private static PDImageXObject loadLogo(PDDocument document, byte[] logoBytes) {
        if (logoBytes == null) {
            return null;
        }
        try {
            return PDImageXObject.createFromByteArray(document, logoBytes, "logo");
        } catch (IOException | IllegalArgumentException unreadable) {
            return null;
        }
    }

    /** A row of zones: on the left, centred and on the right, each cut to its width. */
    private void stampRow(PDPageContentStream stamp, float baseline, String left, float leftWidth, String center, String right,
                          float width) throws IOException {
        if (left != null) {
            stampZone(stamp, baseline, left, leftWidth, -1);
        }
        if (center != null) {
            stampZone(stamp, baseline, center, width, 0);
        }
        if (right != null) {
            stampZone(stamp, baseline, right, width, 1);
        }
    }

    /** One zone: the logo when it holds {@code {{logo}}} and there is one, then its text, at the left (-1), centre (0) or right (1). */
    private void stampZone(PDPageContentStream stamp, float baseline, String zone, float width, int side) throws IOException {
        float size = ZONE_SIZE;
        boolean logo = zone.contains("{{logo}}") && zoneImage != null;
        float logoWidth = logo ? zoneImage.getWidth() * ZONE_LOGO_HEIGHT / zoneImage.getHeight() : 0;
        float gap = logo ? 4 : 0;
        String text = writer.ellipsize(zone.replace("{{logo}}", "").strip(), false, size, Math.max(0, width - logoWidth - gap));
        float total = logoWidth + gap + (text.isEmpty() ? 0 : writer.textWidth(text, false, size));
        float margin = PdfPageWriter.MARGIN;
        float pageWidth = config.pageSize().getWidth();
        float x = side < 0 ? margin : side == 0 ? (pageWidth - total) / 2 : pageWidth - margin - total;
        if (logo) {
            stamp.drawImage(zoneImage, x, baseline - 2, logoWidth, ZONE_LOGO_HEIGHT);
        }
        if (!text.isEmpty()) {
            writeAt(stamp, x + logoWidth + gap, baseline, text, size);
        }
    }

    private void writeAt(PDPageContentStream stamp, float x, float baseline, String text, float size) throws IOException {
        String drawable = writer.sanitize(text, false);
        if (drawable.isEmpty()) {
            return;
        }
        stamp.beginText();
        stamp.setFont(config.regular(), size);
        stamp.newLineAtOffset(x, baseline);
        stamp.showText(drawable);
        stamp.endText();
    }
}
