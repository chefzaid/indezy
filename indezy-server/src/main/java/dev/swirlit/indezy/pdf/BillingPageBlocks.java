package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.BlockStyle;
import dev.swirlit.indezy.model.enums.BodyBlock;
import dev.swirlit.indezy.model.enums.DocumentTheme;
import dev.swirlit.indezy.util.BillingText;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Styled text blocks, table headers, mentions and notes layout helpers shared by invoices and quotes via
 * {@link BillingPage}.
 */
final class BillingPageBlocks {

    private BillingPageBlocks() {
    }

    static void drawLinesHeader(BillingPage page, float[] columns, BlockStyle style) throws IOException {
        PdfPageWriter writer = page.writer;
        writer.moveDown(BillingPage.ROW);
        if (page.theme() == DocumentTheme.MODERN || style.framed()) {
            writer.fill(writer.left() - 4, writer.cursor() - 6, writer.width() + 8, BillingPage.ROW, page.bandColor());
            writer.white();
            page.row(columns, page.columnHeadings(), true);
        } else {
            writer.color(page.accent());
            page.row(columns, page.columnHeadings(), true);
            writer.line(writer.left(), writer.cursor() - 5, writer.right(), writer.cursor() - 5);
        }
        writer.color(null);
    }

    /**
     * A text block in its own style: an optional bold title, then the paragraphs, each wrapped, at the style's size and
     * alignment, shaded under and framed around when asked (as one piece when it fits a page, line by line otherwise).
     */
    static void styled(BillingPage page, String title, List<String> paragraphs, BlockStyle style) throws IOException {
        page.writer.use(style.family() == BlockStyle.Family.DOCUMENT ? null : style.family().name());
        try {
            styledIn(page, title, paragraphs, style);
        } finally {
            page.writer.use(null);
        }
    }

    private static void styledIn(BillingPage page, String title, List<String> paragraphs, BlockStyle style) throws IOException {
        PdfPageWriter writer = page.writer;
        float size = BillingPage.sizeOf(style);
        float leading = size * 1.35f;
        boolean boxed = style.framed() || style.shaded();
        float pad = boxed ? 6 : 0;
        float width = writer.width() - 2 * pad;
        List<String[]> lines = new ArrayList<>();
        if (title != null) {
            lines.add(new String[] {title, "bold"});
        }
        for (String paragraph : paragraphs) {
            for (String line : writer.wrap(paragraph, false, size, width)) {
                lines.add(new String[] {line, null});
            }
        }
        float height = lines.size() * leading + 2 * pad + (boxed ? 3 : 0);
        String color = switch (style.color()) {
            case TEXT -> null;
            case ACCENT -> page.accent();
            case GREY -> BillingPage.GREY;
        };
        writer.ensureSpace(height);
        boolean whole = writer.fits(height);
        float top = writer.cursor();
        if (whole && style.shaded()) {
            writer.shade(writer.left(), top - height, writer.width(), height);
        }
        writer.moveDown(pad);
        for (String[] line : lines) {
            writer.ensureSpace(leading);
            writer.moveDown(leading);
            boolean bold = line[1] != null || style.bold();
            float x = switch (style.align()) {
                case LEFT -> writer.left() + pad;
                case CENTER -> writer.left() + (writer.width() - writer.textWidth(line[0], bold, size)) / 2;
                case RIGHT -> writer.right() - pad - writer.textWidth(line[0], bold, size);
            };
            writer.color(color);
            writer.text(x, writer.cursor(), line[0], bold, size);
            writer.color(null);
        }
        writer.moveDown(pad + (boxed ? 3 : 0));
        if (whole && style.framed()) {
            writer.box(writer.left(), writer.cursor(), writer.width(), top - writer.cursor());
        }
    }

    /** The mentions in small letters, or in their own style. */
    static void mentions(BillingPage page, List<String> mentions) throws IOException {
        PdfPageWriter writer = page.writer;
        writer.moveDown(BillingPage.LINE * 2);
        BlockStyle style = BlockStyle.of(page.blockStyles(), BodyBlock.MENTIONS);
        if (!style.equals(BlockStyle.USUAL)) {
            styled(page, null, mentions, style);
            return;
        }
        String bank = page.seller.getIban() == null ? null : BillingText.groupIban(page.seller.getIban());
        for (String mention : mentions) {
            writer.ensureSpace(BillingPage.LINE * 2);
            float before = writer.cursor();
            boolean framed = page.theme() == DocumentTheme.CLASSIC && bank != null && mention.contains(bank);
            if (framed) {
                writer.moveDown(4);
            }
            writer.paragraph(mention, false, BillingPage.SMALL, writer.width());
            if (framed) {
                writer.box(writer.left() - 4, writer.cursor() - 4, writer.width() + 8, before - writer.cursor() + 2);
                writer.moveDown(4);
            }
            writer.moveDown(3);
        }
    }

    /** The notes under their title, right after the mentions or further down after another block. */
    static void notes(BillingPage page, String notes, boolean afterMentions) throws IOException {
        if (notes != null) {
            PdfPageWriter writer = page.writer;
            writer.ensureSpace(BillingPage.LINE * 3);
            writer.moveDown(afterMentions ? BillingPage.LINE : BillingPage.LINE * 2);
            BlockStyle style = BlockStyle.of(page.blockStyles(), BodyBlock.NOTES);
            if (!style.equals(BlockStyle.USUAL)) {
                styled(page, InvoiceLabel.NOTES.in(page.language), List.of(notes), style);
                return;
            }
            writer.text(writer.left(), writer.cursor(), InvoiceLabel.NOTES.in(page.language), true, BillingPage.SMALL);
            writer.moveDown(4);
            writer.paragraph(notes, false, BillingPage.SMALL, writer.width());
        }
    }
}
