package dev.swirlit.indezy.pdf;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * The header of an activity report or an expense report, laid out as the invoices lay theirs out: the freelancer's
 * company on the left (its logo, then its name, header line, address and contact) and the document's title lines
 * right-aligned beside it. The legal mentions go in the footer zone, printed on every page.
 */
final class CompanyHeader {

    static final String SEPARATOR = " · ";
    private static final float SMALL = 8;
    /** The company block: its logo's box, its name's size, its lines' height and how many it takes at most. */
    private static final float LOGO_WIDTH = 90;
    private static final float LOGO_HEIGHT = 48;
    private static final float COMPANY_NAME = 10.5f;
    private static final float COMPANY_LINE = 9.5f;
    private static final int COMPANY_LINES = 3;

    private CompanyHeader() {
    }

    /** A line right-aligned beside the company, its baseline {@code drop} points under the header's top. */
    record Right(String text, boolean bold, float size, float drop) {
    }

    /**
     * Writes the header from the writer's cursor and moves under it, {@code minHeight} at least, a rule drawn there.
     * {@code logo}: the company's logo, null for none.
     */
    static void write(PdfPageWriter writer, ActivityReportDocument.Company company, byte[] logo, List<Right> right, float minHeight)
        throws IOException {
        float top = writer.cursor();
        float rightWidth = 0;
        String accent = company.accentColor();
        for (int index = 0; index < right.size(); index++) {
            Right line = right.get(index);
            if (index == 0 && accent != null) {
                writer.color(accent);
            }
            writer.textRight(writer.right(), top - line.drop(), line.text(), line.bold(), line.size());
            if (index == 0 && accent != null) {
                writer.color(null);
            }
            rightWidth = Math.max(rightWidth, writer.textWidth(line.text(), line.bold(), line.size()));
        }
        float x = writer.left();
        float logoHeight = 0;
        if (logo != null) {
            float logoWidth = writer.imageWidth(logo, LOGO_WIDTH, LOGO_HEIGHT);
            logoHeight = writer.image(logo, x, top, LOGO_WIDTH, LOGO_HEIGHT);
            x += logoWidth + 10;
        }
        float maxWidth = writer.right() - rightWidth - 20 - x;
        List<String> parts = new ArrayList<>(company.addressLines());
        if (company.contact() != null && !company.contact().isBlank()) {
            parts.add(company.contact().strip());
        }
        float baseline = top - COMPANY_NAME;
        writer.text(x, baseline, writer.ellipsize(company.name(), true, COMPANY_NAME, maxWidth), true, COMPANY_NAME);
        for (String line : packed(writer, parts, maxWidth)) {
            baseline -= COMPANY_LINE;
            writer.text(x, baseline, line, false, SMALL);
        }
        writer.moveDown(Math.max(Math.max(logoHeight, top - baseline + 3), minHeight) + 6);
        if (accent != null) {
            writer.color(accent);
        }
        writer.line(writer.left(), writer.cursor(), writer.right(), writer.cursor());
        if (accent != null) {
            writer.color(null);
        }
    }

    /** What a document prints small on every page: the company's legal mentions, as on the invoices; null for none. */
    static PdfPageWriter.Zones zones(ActivityReportDocument.Company company) {
        String legal = company == null ? null : String.join(SEPARATOR, company.legalLines());
        return new PdfPageWriter.Zones(legal, null, null, null, null);
    }

    /**
     * The parts on as few lines as they take, side by side when they fit, each cut to the width, and the last line
     * ellipsized when there are more than {@link #COMPANY_LINES}.
     */
    private static List<String> packed(PdfPageWriter writer, List<String> parts, float maxWidth) throws IOException {
        List<String> lines = new ArrayList<>();
        String line = null;
        for (String part : parts) {
            String joined = line == null ? part : line + SEPARATOR + part;
            if (line != null && writer.textWidth(joined, false, SMALL) > maxWidth) {
                lines.add(line);
                line = part;
            } else {
                line = joined;
            }
        }
        if (line != null) {
            lines.add(line);
        }
        if (lines.size() > COMPANY_LINES) {
            List<String> kept = new ArrayList<>(lines.subList(0, COMPANY_LINES - 1));
            kept.add(String.join(SEPARATOR, lines.subList(COMPANY_LINES - 1, lines.size())));
            lines = kept;
        }
        List<String> fitted = new ArrayList<>();
        for (String each : lines) {
            fitted.add(writer.ellipsize(each, false, SMALL, maxWidth));
        }
        return fitted;
    }
}
