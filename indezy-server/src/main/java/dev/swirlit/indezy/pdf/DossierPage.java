package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.util.Plural;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Lays out a dossier de compétences: who, a summary, skills, languages, certifications, then the missions; in the modern
 * layout, the contact, skills, languages, certifications and education in a tinted column on the left of the first page
 * (what does not fit there follows the missions), who and the missions on the right.
 */
final class DossierPage {

    /** A compact dossier shows at most this many missions, and of each this many characters. */
    static final int COMPACT_MISSIONS = 8;
    static final int COMPACT_DESCRIPTION = 300;
    /** The modern layout's left column, from the page's edge, and the room between it and the main column. */
    static final float SIDEBAR = 182;
    private static final float SIDEBAR_PADDING = 22;
    /** The photo's box: at the top right of the classic and compact layouts, at the top of the modern one's column. */
    private static final float PHOTO = 64;
    private static final float PHOTO_COMPACT = 52;
    private static final float PHOTO_SIDE = 120;
    private static final float PHOTO_GAP = 12;
    private static final float COLUMN_GAP = 22;

    private final float title;
    private final float headingSize;
    private final float body;
    private final float small;
    private final float gap;
    private final PdfPageWriter writer;
    private final DossierDto dossier;
    private final DocumentLanguage language;
    private final DossierLook look;
    /** Where the main column starts, and how wide it is. */
    private final float x;
    private final float width;

    DossierPage(PdfPageWriter writer, DossierDto dossier, DocumentLanguage language) {
        this(writer, dossier, language, DossierLook.CLASSIC);
    }

    DossierPage(PdfPageWriter writer, DossierDto dossier, DocumentLanguage language, DossierLook look) {
        this.writer = writer;
        this.dossier = dossier;
        this.language = language;
        this.look = look == null ? DossierLook.CLASSIC : look;
        boolean compact = this.look.compact();
        this.title = compact ? 16 : 20;
        this.headingSize = compact ? 11 : 12.5f;
        this.body = compact ? 8.5f : 9.5f;
        this.small = compact ? 7.5f : 8;
        this.gap = compact ? 9 : 14;
        this.x = this.look.modern() ? SIDEBAR + COLUMN_GAP : writer.left();
        this.width = writer.right() - this.x;
    }

    String title() {
        return DossierLabel.TITLE.in(language) + " – " + dossier.name();
    }

    void write(LocalDate today) throws IOException {
        if (look.modern()) {
            modern();
        } else {
            header();
            section(DossierLabel.SUMMARY, dossier.summary());
            section(DossierLabel.SKILLS, String.join(" · ", dossier.skills().stream().map(this::skill).toList()));
            section(DossierLabel.LANGUAGES, String.join(", ", dossier.languages()));
            section(DossierLabel.CERTIFICATIONS, String.join(" · ", dossier.certifications()));
            missions();
            positions();
            education();
        }
        writer.ensureSpace(gap * 2);
        writer.moveDown(gap * 2);
        writer.text(x, writer.cursor(), DossierLabel.FOOTER.format(language,
            today.format(DateTimeFormatter.ofPattern("d MMMM yyyy", language.locale()))), false, small);
    }

    /** A block of the left column: its heading and its lines. */
    private record Side(DossierLabel heading, List<String> lines) {
    }

    /**
     * The modern layout: the tinted column drawn on every page, filled on the first one with the blocks that fit whole,
     * in order; the main column with who, the summary and the missions, then the blocks the column had no room for.
     */
    private void modern() throws IOException {
        writer.fill(0, 0, SIDEBAR, writer.pageHeight(), look.tint());
        writer.onPageStart(() -> writer.fill(0, 0, SIDEBAR, writer.pageHeight(), look.tint()));
        List<Side> blocks = new ArrayList<>();
        List<String> contact = new ArrayList<>();
        if (dossier.city() != null) {
            contact.add(dossier.city());
        }
        contact.addAll(dossier.contact());
        blocks.add(new Side(DossierLabel.CONTACT, contact));
        blocks.add(new Side(DossierLabel.SKILLS, dossier.skills().stream().map(this::skill).toList()));
        blocks.add(new Side(DossierLabel.LANGUAGES, dossier.languages()));
        blocks.add(new Side(DossierLabel.CERTIFICATIONS, dossier.certifications()));
        blocks.add(new Side(DossierLabel.EDUCATION, dossier.education().stream().map(DossierPage::school).toList()));
        List<Side> left = sidebar(blocks.stream().filter(block -> !block.lines().isEmpty()).toList());

        writer.moveDown(title);
        writer.color(look.accent());
        writer.text(x, writer.cursor(), dossier.name(), true, title);
        writer.color(null);
        if (dossier.position() != null) {
            writer.paragraph(dossier.position(), false, 11, x, width);
        }
        String terms = terms(dossier, language);
        if (terms != null) {
            writer.paragraph(terms, false, 10, x, width);
        }
        writer.paragraph(DossierLabel.TITLE.in(language), false, small, x, width);
        writer.moveDown(8);
        writer.color(look.accent());
        writer.line(x, writer.cursor(), writer.right(), writer.cursor());
        writer.color(null);
        section(DossierLabel.SUMMARY, dossier.summary());
        missions();
        positions();
        for (Side block : left) {
            if (block.heading() == DossierLabel.CONTACT) {
                continue;
            }
            section(block.heading(), String.join(block.heading() == DossierLabel.EDUCATION ? "\n" : " · ", block.lines()));
        }
    }

    /** Writes the blocks that fit whole in the first page's column, in order; returns those left for the main column. */
    private List<Side> sidebar(List<Side> blocks) throws IOException {
        float sideX = SIDEBAR_PADDING;
        float sideWidth = SIDEBAR - SIDEBAR_PADDING * 2 + 6;
        float y = writer.cursor();
        float lineHeight = small * 1.45f;
        // The photo at the top of the column, centred.
        float pictured = look.hasPhoto() ? photoWidth(sideWidth, PHOTO_SIDE) : 0;
        if (pictured > 0) {
            y -= photo((SIDEBAR - pictured) / 2, y, sideWidth, PHOTO_SIDE, false)[1] + gap;
        }
        for (int index = 0; index < blocks.size(); index++) {
            Side block = blocks.get(index);
            List<String> lines = new ArrayList<>();
            for (String line : block.lines()) {
                lines.addAll(writer.wrap(line, false, small + 0.5f, sideWidth));
            }
            float height = (index == 0 ? 0 : gap) + headingSize + 4 + lines.size() * lineHeight;
            if (y - height < writer.bottom()) {
                return blocks.subList(index, blocks.size());
            }
            y -= (index == 0 ? 0 : gap) + headingSize;
            writer.color(look.accent());
            writer.text(sideX, y, block.heading().in(language).toUpperCase(language.locale()), true, small + 1);
            writer.color(null);
            y -= 4;
            for (String line : lines) {
                y -= lineHeight;
                writer.text(sideX, y, line, false, small + 0.5f);
            }
        }
        return List.of();
    }

    /**
     * Draws the look's photo with its top left corner at the point, fitted into the box (to its right edge when
     * {@code rightAligned}); its width and height, none without a photo or when it cannot be read.
     */
    private float[] photo(float left, float top, float maxWidth, float maxHeight, boolean rightAligned) {
        if (!look.hasPhoto()) {
            return new float[] {0, 0};
        }
        try {
            float fitted = writer.imageWidth(look.photo(), maxWidth, maxHeight);
            float height = writer.image(look.photo(), rightAligned ? left + maxWidth - fitted : left, top, maxWidth, maxHeight);
            return new float[] {fitted, height};
        } catch (IOException | IllegalArgumentException e) {
            return new float[] {0, 0};
        }
    }

    private float photoWidth(float maxWidth, float maxHeight) {
        try {
            return writer.imageWidth(look.photo(), maxWidth, maxHeight);
        } catch (IOException | IllegalArgumentException e) {
            return 0;
        }
    }

    /** "Master · École (2010 – 2012)": a school with its degree and years. */
    static String school(DossierDto.Education school) {
        String years = school.startYear() != null && school.endYear() != null ? school.startYear() + " – " + school.endYear() :
            school.endYear() != null ? String.valueOf(school.endYear()) : school.startYear() != null ? String.valueOf(school.startYear()) : null;
        String line = school.degree() != null ? school.degree() + " · " + school.school() : school.school();
        return years == null ? line : line + " (" + years + ")";
    }

    private void header() throws IOException {
        // The photo at the top right, the title and the lines beside it kept clear of it.
        float top = writer.cursor();
        float size = look.compact() ? PHOTO_COMPACT : PHOTO;
        float[] photo = photo(writer.right() - size, top, size, size, true);
        float beside = photo[0] == 0 ? 0 : photo[0] + PHOTO_GAP;
        writer.moveDown(title);
        writer.color(look.accent());
        writer.text(writer.left(), writer.cursor(), dossier.name(), true, title);
        writer.color(null);
        writer.textRight(writer.right() - beside, writer.cursor(), DossierLabel.TITLE.in(language), false, 11);
        List<String> subtitle = new ArrayList<>();
        if (dossier.position() != null) {
            subtitle.add(dossier.position());
        }
        if (dossier.city() != null) {
            subtitle.add(dossier.city());
        }
        if (!subtitle.isEmpty()) {
            writer.paragraph(String.join(" · ", subtitle), false, 11, writer.width() - beside);
        }
        String terms = terms(dossier, language);
        if (terms != null) {
            writer.paragraph(terms, false, 10, writer.width() - beside);
        }
        if (!dossier.contact().isEmpty()) {
            writer.paragraph(String.join(" · ", dossier.contact()), false, small, writer.width() - beside);
        }
        float below = top - photo[1];
        if (writer.cursor() > below) {
            writer.moveDown(writer.cursor() - below);
        }
        writer.moveDown(8);
        writer.color(look.accent());
        writer.line(writer.left(), writer.cursor(), writer.right(), writer.cursor());
        writer.color(null);
    }

    /** A heading and its text, left out when there is nothing to say. */
    private void section(DossierLabel heading, String text) throws IOException {
        if (text == null || text.isBlank()) {
            return;
        }
        heading(heading);
        writer.paragraph(text, false, body, x, width);
    }

    private void heading(DossierLabel heading) throws IOException {
        writer.ensureSpace(gap + headingSize * 3);
        writer.moveDown(gap + headingSize);
        writer.color(look.accent());
        writer.text(x, writer.cursor(), heading.in(language), true, headingSize);
        writer.color(null);
        writer.moveDown(2);
    }

    private void missions() throws IOException {
        if (dossier.missions().isEmpty() && !dossier.positions().isEmpty()) {
            return;
        }
        heading(DossierLabel.MISSIONS);
        if (dossier.missions().isEmpty()) {
            writer.paragraph(DossierLabel.NO_MISSIONS.in(language), false, body, x, width);
            return;
        }
        entries(dossier.missions());
    }

    /** The positions held before or outside Indezy, after the won missions. */
    private void positions() throws IOException {
        if (dossier.positions().isEmpty()) {
            return;
        }
        heading(dossier.missions().isEmpty() ? DossierLabel.MISSIONS : DossierLabel.POSITIONS);
        entries(dossier.positions());
    }

    private void education() throws IOException {
        if (dossier.education().isEmpty()) {
            return;
        }
        heading(DossierLabel.EDUCATION);
        for (DossierDto.Education school : dossier.education()) {
            writer.ensureSpace(body * 3);
            writer.paragraph(school(school), false, body, x, width);
        }
    }

    private void entries(List<DossierDto.Mission> entries) throws IOException {
        for (DossierDto.Mission mission : look.compact() ? entries.stream().limit(COMPACT_MISSIONS).toList() : entries) {
            writer.ensureSpace(body * 6);
            writer.moveDown(look.compact() ? 3 : 6);
            writer.paragraph(mission.role() + " · " + (mission.client() != null ? mission.client() : DossierLabel.CLIENT_HIDDEN.in(language)),
                true, body, x, width);
            String period = period(mission);
            if (!period.isEmpty()) {
                writer.paragraph(period, false, small, x, width);
            }
            if (mission.description() != null) {
                writer.paragraph(look.compact() ? cut(mission.description()) : mission.description(), false, body, x, width);
            }
            if (mission.stack() != null) {
                writer.paragraph(DossierLabel.STACK.format(language, mission.stack()), false, small, x, width);
            }
        }
    }

    /** A description cut at a word past {@value #COMPACT_DESCRIPTION} characters, with an ellipsis. */
    static String cut(String description) {
        if (description.length() <= COMPACT_DESCRIPTION) {
            return description;
        }
        int at = description.lastIndexOf(' ', COMPACT_DESCRIPTION);
        return description.substring(0, at > COMPACT_DESCRIPTION / 2 ? at : COMPACT_DESCRIPTION).strip() + "…";
    }

    private String period(DossierDto.Mission mission) {
        return period(mission, language);
    }

    /** "mars 2025 – février 2026", or "depuis mars 2025" while it runs open-ended; empty without a start. */
    static String period(DossierDto.Mission mission, DocumentLanguage language) {
        if (mission.startsOn() == null) {
            return "";
        }
        DateTimeFormatter monthYear = DateTimeFormatter.ofPattern("MMMM yyyy", language.locale());
        String start = capitalized(mission.startsOn().format(monthYear), language);
        return mission.endsOn() == null ? DossierLabel.SINCE.format(language, start) : start + " – " + mission.endsOn().format(monthYear);
    }

    private String skill(DossierDto.Skill skill) {
        return skill(skill, language);
    }

    /** "Dès le 5 janvier · TJM : 650 € HT": the availability and the daily rate a CV profile states; none when it states neither. */
    static String terms(DossierDto dossier, DocumentLanguage language) {
        List<String> terms = new ArrayList<>();
        if (dossier.availability() != null) {
            terms.add(dossier.availability());
        }
        if (dossier.dailyRate() != null) {
            terms.add(DossierLabel.RATE.format(language, String.valueOf(dossier.dailyRate())));
        }
        return terms.isEmpty() ? null : String.join(" · ", terms);
    }

    /** "Java (Expert, 8 ans)": the skill with its level and years. */
    static String skill(DossierDto.Skill skill, DocumentLanguage language) {
        List<String> details = new ArrayList<>();
        if (skill.level() != null) {
            details.add(DossierLabel.level(skill.level(), language));
        }
        if (skill.years() != null) {
            details.add(DossierLabel.YEARS.format(language, Plural.count(language, skill.years(), "an", "ans", "year", "years")));
        }
        return details.isEmpty() ? skill.name() : skill.name() + " (" + String.join(", ", details) + ")";
    }

    private static String capitalized(String text, DocumentLanguage language) {
        return text.isEmpty() ? text : text.substring(0, 1).toUpperCase(language.locale()) + text.substring(1).toLowerCase(Locale.ROOT);
    }
}
