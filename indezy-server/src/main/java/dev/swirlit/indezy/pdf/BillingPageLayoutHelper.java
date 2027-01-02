package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.BlockStyle;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.enums.BodyBlock;
import dev.swirlit.indezy.model.enums.DocumentTheme;
import dev.swirlit.indezy.model.enums.LogoPlacement;
import dev.swirlit.indezy.model.enums.LogoSize;

import java.io.IOException;
import java.util.List;

/**
 * PDF layout primitives (modern top band, header/logo placement, heading/seller/buyer blocks, line table, totals)
 * extracted from {@link BillingPage}.
 */
final class BillingPageLayoutHelper {

    private static final float BAND = 72;
    private static final float BAND_LOGO = 44;

    private BillingPageLayoutHelper() {
    }

    static boolean drawBand(BillingPage page, byte[] logo) throws IOException {
        PdfPageWriter writer = page.writer;
        float top = writer.pageHeight();
        writer.fill(0, top - BAND, writer.pageWidth(), BAND, page.bandColor());
        if (logo != null) {
            writer.image(logo, writer.left(), top - (BAND - BAND_LOGO) / 2, BAND_LOGO * 3, BAND_LOGO);
        }
        writer.white();
        writer.textRight(writer.right(), top - BAND / 2 - BillingPage.TITLE_SIZE / 3, page.heading(), true, BillingPage.TITLE_SIZE);
        writer.color(null);
        writer.moveDown(writer.cursor() - (top - BAND - BillingPage.LINE));
        return true;
    }

    static void headingBlock(BillingPage page, String heading, List<String> lines, String draftMark) throws IOException {
        PdfPageWriter writer = page.writer;
        float right = writer.right();
        if (heading != null) {
            writer.moveDown(BillingPage.TITLE_SIZE);
            writer.color(page.accent());
            writer.textRight(right, writer.cursor(), heading, true, BillingPage.TITLE_SIZE);
            writer.color(null);
        }
        for (String line : lines) {
            writer.moveDown(BillingPage.LINE);
            writer.textRight(right, writer.cursor(), line, false, BillingPage.BODY);
        }
        if (draftMark != null) {
            writer.moveDown(BillingPage.LINE);
            writer.color("#B71C1C");
            writer.textRight(right, writer.cursor(), draftMark, true, BillingPage.BODY);
            writer.color(null);
        }
    }

    static void header(BillingPage page, byte[] logo, boolean logoDrawn, BillingPage.HeadingWriter heading, String buyerLabel) throws IOException {
        PdfPageWriter writer = page.writer;
        float top = writer.cursor();
        if (logo != null && !logoDrawn) {
            LogoSize size = page.seller.getLogoSize() == null ? LogoSize.MEDIUM : page.seller.getLogoSize();
            LogoPlacement placement = page.theme() == DocumentTheme.CLASSIC ? LogoPlacement.CENTER :
                page.seller.getLogoPlacement() == null ? LogoPlacement.LEFT : page.seller.getLogoPlacement();
            float x = switch (placement) {
                case LEFT -> writer.left();
                case CENTER -> writer.left() + (writer.width() - writer.imageWidth(logo, size.width(), size.height())) / 2;
                case RIGHT -> writer.right() - writer.imageWidth(logo, size.width(), size.height());
            };
            float height = writer.image(logo, x, top, size.width(), size.height()) + BillingPage.LINE;
            writer.moveDown(height);
            if (placement != LogoPlacement.LEFT) {
                top -= height;
            }
        }
        page.sellerBlock();
        float afterSeller = writer.cursor();
        moveTo(writer, top);
        heading.write();
        moveTo(writer, Math.min(afterSeller, writer.cursor()));
        writer.moveDown(BillingPage.LINE * 1.5f);
        page.buyerBlock(buyerLabel);
        writer.moveDown(BillingPage.LINE);
    }

    static void lines(BillingPage page, List<InvoiceLine> lines) throws IOException {
        PdfPageWriter writer = page.writer;
        float[] columns = {0, 0.50f, 0.59f, 0.74f, 0.84f};
        BlockStyle style = BlockStyle.of(page.blockStyles(), BodyBlock.LINES);
        BillingPageBlocks.drawLinesHeader(page, columns, style);
        int index = 0;
        for (InvoiceLine line : lines) {
            List<String> description = writer.wrap(line.getDescription(), false, BillingPage.BODY, writer.width() * (columns[1] - 0.02f));
            if (writer.ensureSpace(BillingPage.ROW + BillingPage.LINE * (description.size() - 1))) {
                BillingPageBlocks.drawLinesHeader(page, columns, style);
            }
            writer.moveDown(BillingPage.ROW);
            if ((page.theme() == DocumentTheme.CLASSIC || style.shaded()) && index++ % 2 != 0) {
                writer.shade(writer.left() - 4, writer.cursor() - 5 - BillingPage.LINE * (description.size() - 1), writer.width() + 8,
                    BillingPage.ROW + BillingPage.LINE * (description.size() - 1) - 1);
            }
            String[] cells = page.cells(line);
            cells[0] = description.getFirst();
            row(writer, columns, cells, false);
            for (String more : description.subList(1, description.size())) {
                writer.moveDown(BillingPage.LINE);
                writer.text(writer.left(), writer.cursor(), more, false, BillingPage.BODY);
            }
        }
        writer.color(page.accent());
        writer.line(writer.left(), writer.cursor() - 6, writer.right(), writer.cursor() - 6);
        writer.color(null);
    }

    static void totals(BillingPage page) throws IOException {
        PdfPageWriter writer = page.writer;
        writer.ensureSpace(BillingPage.ROW * 4);
        float labelX = writer.left() + writer.width() * 0.6f;
        List<String[]> rows = page.totalRows();
        for (int index = 0; index < rows.size(); index++) {
            boolean last = index == rows.size() - 1;
            if (last && page.theme() == DocumentTheme.MODERN) {
                writer.fill(labelX - 8, writer.cursor() - BillingPage.ROW - 6, writer.right() - labelX + 12,
                    BillingPage.ROW + 4, page.bandColor());
                writer.white();
                total(writer, labelX, rows.get(index)[0], rows.get(index)[1], true);
                writer.color(null);
            } else {
                total(writer, labelX, rows.get(index)[0], rows.get(index)[1], last);
            }
        }
    }

    static void block(PdfPageWriter writer, String title, List<String> lines, float width) throws IOException {
        writer.moveDown(BillingPage.LINE);
        writer.text(writer.left(), writer.cursor(), writer.ellipsize(title == null ? "" : title, true, 11, width), true, 11);
        for (String line : lines) {
            writer.moveDown(BillingPage.LINE);
            writer.text(writer.left(), writer.cursor(), writer.ellipsize(line, false, BillingPage.BODY, width), false, BillingPage.BODY);
        }
    }

    static void row(PdfPageWriter writer, float[] columns, String[] cells, boolean bold) throws IOException {
        for (int index = 0; index < cells.length; index++) {
            float x = writer.left() + writer.width() * columns[index];
            if (index == 0) {
                writer.text(x, writer.cursor(), cells[index], bold, BillingPage.BODY);
            } else {
                float end = index + 1 < columns.length ? writer.left() + writer.width() * columns[index + 1] - 6 : writer.right();
                writer.textRight(end, writer.cursor(), cells[index], bold, BillingPage.BODY);
            }
        }
    }

    private static void total(PdfPageWriter writer, float labelX, String label, String amount, boolean strong) throws IOException {
        writer.moveDown(BillingPage.ROW);
        writer.text(labelX, writer.cursor(), label, strong, strong ? 11 : BillingPage.BODY);
        writer.textRight(writer.right(), writer.cursor(), amount, strong, strong ? 11 : BillingPage.BODY);
    }

    private static void moveTo(PdfPageWriter writer, float cursor) {
        writer.moveDown(writer.cursor() - cursor);
    }
}
