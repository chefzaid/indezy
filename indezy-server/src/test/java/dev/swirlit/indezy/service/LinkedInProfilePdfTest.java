package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.PostingPdfTextTest;
import dev.swirlit.indezy.ai.ProfileImportAiService;
import dev.swirlit.indezy.exception.FieldRejectedException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class LinkedInProfilePdfTest {

    /** A line drawn at a column's left edge, in a size. */
    record Drawn(float x, float size, String text) {
    }

    static Drawn side(String text) {
        return new Drawn(30, 10, text);
    }

    static Drawn main(float size, String text) {
        return new Drawn(220, size, text);
    }

    /** Pages laid out as LinkedIn's Save to PDF: the left column drawn first, then the main one. */
    @SafeVarargs
    static byte[] pdf(List<Drawn>... pages) throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (List<Drawn> lines : pages) {
                PDPage page = new PDPage();
                document.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                    float sideY = 740;
                    float mainY = 740;
                    for (Drawn line : lines) {
                        boolean left = line.x() < 100;
                        float y = left ? sideY : mainY;
                        stream.beginText();
                        stream.setFont(font, line.size());
                        stream.newLineAtOffset(line.x(), y);
                        stream.showText(line.text());
                        stream.endText();
                        float next = y - line.size() * 1.8f;
                        if (left) {
                            sideY = next;
                        } else {
                            mainY = next;
                        }
                    }
                }
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    public static byte[] profile() throws IOException {
        return pdf(List.of(
                side("Contact"), side("alice@example.test"), side("+33 6 12 34 56 78 (Mobile)"), side("www.linkedin.com/in/alice-martin-"),
                side("1a2b3c (LinkedIn)"), side("alice.dev (Portfolio)"), side("github.com/alice (Other)"), side("Top Skills"), side("Kafka"),
                side("Spring Boot"), side("Angular"), side("Languages"), side("English (Full Professional)"), side("Français (Native or Bilingual)"),
                side("Certifications"), side("AWS Certified Solutions Architect"),
                main(26, "Alice Martin"), main(12, "Lead Java freelance | Kafka, Spring"), main(10, "Lyon, Auvergne-Rhône-Alpes, France"),
                main(16, "Summary"), main(10, "Dix ans de Java et de Kafka,"), main(10, "pour la banque et l'énergie."),
                main(16, "Experience"), main(12, "Alice Conseil"), main(11, "Lead Java"), main(10, "January 2024 - Present (2 years 11 months)"),
                main(10, "Lyon"), main(10, "Kafka et Java 21 pour une banque."), main(10, "Page 1 of 2")),
            List.of(main(12, "Banque Exemple"), main(10, "6 years 2 months"), main(11, "Développeuse Java"),
                main(10, "mars 2018 - December 2023 (5 years 10 months)"), main(10, "Spring Boot et Kafka."), main(11, "Stagiaire"),
                main(10, "2017 - 2018 (1 year)"), main(16, "Education"), main(12, "INSA Lyon"),
                main(10, "Diplôme d'ingénieur, Informatique · (2010 - 2015)"), main(12, "Lycée du Parc"), main(10, "(2010)"),
                main(12, "Coursera"), main(10, "Page 2 of 2")));
    }

    @Test
    void readsLinkedInsProfilePdf() throws IOException {
        ProfileImportAiService.Reading reading = LinkedInProfilePdf.read(profile(), LocalDate.of(2026, 11, 23));

        assertThat(reading.firstName()).isEqualTo("Alice");
        assertThat(reading.lastName()).isEqualTo("Martin");
        assertThat(reading.phone()).isEqualTo("+33 6 12 34 56 78");
        assertThat(reading.city()).isEqualTo("Lyon");
        assertThat(reading.position()).isEqualTo("Lead Java");
        assertThat(reading.company()).isEqualTo("Alice Conseil");
        assertThat(reading.bio()).isEqualTo("Dix ans de Java et de Kafka, pour la banque et l'énergie.");
        assertThat(reading.linkedin()).isEqualTo("https://www.linkedin.com/in/alice-martin-1a2b3c");
        assertThat(reading.website()).isEqualTo("https://alice.dev");
        assertThat(reading.github()).isEqualTo("https://github.com/alice");
        assertThat(reading.languages()).containsExactly("Anglais", "Français");
        // Kafka since March 2018 (both positions name it), Spring Boot in the bank's, Angular named nowhere.
        assertThat(reading.skills()).extracting(skill -> skill.name() + ":" + skill.years()).containsExactly("Kafka:8", "Spring Boot:5", "Angular:0");
        assertThat(reading.certifications()).extracting(ProfileImportAiService.Certification::name).containsExactly("AWS Certified Solutions Architect");
        assertThat(reading.positions()).containsExactly(
            new ProfileImportAiService.PastPosition("Alice Conseil", "Lead Java", "2024-01-01", null, "Lyon Kafka et Java 21 pour une banque."),
            new ProfileImportAiService.PastPosition("Banque Exemple", "Développeuse Java", "2018-03-01", "2023-12-01", "Spring Boot et Kafka."),
            new ProfileImportAiService.PastPosition("Banque Exemple", "Stagiaire", "2017-01-01", "2018-01-01", null));
        assertThat(reading.education()).containsExactly(
            new ProfileImportAiService.School("INSA Lyon", "Diplôme d'ingénieur, Informatique", 2010, 2015),
            new ProfileImportAiService.School("Lycée du Parc", null, 0, 2010), new ProfileImportAiService.School("Coursera", null, 0, 0));
    }

    private static LinkedInProfilePdf.Line company(String text) {
        return new LinkedInProfilePdf.Line(text, 12, false);
    }

    private static LinkedInProfilePdf.Line title(String text) {
        return new LinkedInProfilePdf.Line(text, 11, false);
    }

    private static LinkedInProfilePdf.Line text(String text) {
        return new LinkedInProfilePdf.Line(text, 10, false);
    }

    @Test
    void readsThePositionsUnderTheirCompany() {
        List<LinkedInProfileImport.Position> positions = LinkedInProfilePdf.positions(List.of(company("Banque Exemple"), text("6 years 2 months"),
            title("Lead"), text("Jan 2020 - Present (5 years)"), text("Paris"), text("Java"), title("Développeuse"), text("2018 - Dec 2019"),
            company("Autre"), title("Dev"), text("2016 - 2017")));
        assertThat(positions).extracting(position -> position.company() + "/" + position.title() + "/" + position.start() + "/" + position.end())
            .containsExactly("Banque Exemple/Lead/2020-01/null", "Banque Exemple/Développeuse/2018-01/2019-12", "Autre/Dev/2016-01/2017-01");
        assertThat(positions.getFirst().description()).isEqualTo("Paris Java");
        assertThat(positions.get(1).description()).isEmpty();
        assertThat(LinkedInProfilePdf.dates("janvier 2020 - aujourd’hui (4 ans)")).isEqualTo(new LinkedInProfilePdf.Period(YearMonth.of(2020, 1), null));
        assertThat(LinkedInProfilePdf.dates("Lyon - Paris")).isNull();
    }

    @Test
    void refusesWhatIsNotALinkedInProfile() throws IOException {
        byte[] posting = PostingPdfTextTest.pdf(false, "Mission Java Senior", "TJM 650 euros");
        assertThatThrownBy(() -> LinkedInProfilePdf.read(posting, LocalDate.now())).isInstanceOf(FieldRejectedException.class)
            .hasMessageContaining("not a LinkedIn profile");
        assertThatThrownBy(() -> LinkedInProfilePdf.read("%PDF-broken".getBytes(), LocalDate.now())).hasMessageContaining("not a PDF");
        byte[] locked = PostingPdfTextTest.pdf(true, "Secret");
        assertThatThrownBy(() -> LinkedInProfilePdf.read(locked, LocalDate.now())).hasMessageContaining("protected");
    }

    @Test
    void coversContactDatesEducationPositionsAndMinimalProfileEdgeCases() throws IOException {
        // contact(): https URLs, duplicates (first wins), non-dot link ignored, phone duplicates, wrapped linkedin ending with ')'
        LinkedInProfilePdf.Contact contact = LinkedInProfilePdf.contact(List.of(
            "https://www.linkedin.com/in/first (LinkedIn)",
            "www.linkedin.com/in/second (LinkedIn)",
            "https://github.com/first (Other)",
            "github.com/second (Other)",
            "https://site.dev (Portfolio)",
            "second.dev (Portfolio)",
            "nodot (Portfolio)",
            "+33 6 00 00 00 01 (Mobile)",
            "+33 6 00 00 00 02 (Home)",
            "Just text"
        ));
        assertThat(contact.linkedin()).isEqualTo("https://www.linkedin.com/in/first");
        assertThat(contact.github()).isEqualTo("https://github.com/first");
        assertThat(contact.website()).isEqualTo("https://site.dev");
        assertThat(contact.phone()).isEqualTo("+33 6 00 00 00 01");

        // dates(): en-dash, missing separator, trailing/leading separator, invalid end, parens at index 0
        assertThat(LinkedInProfilePdf.dates("Jan 2020 – Dec 2021")).isEqualTo(
            new LinkedInProfilePdf.Period(YearMonth.of(2020, 1), YearMonth.of(2021, 12)));
        assertThat(LinkedInProfilePdf.dates("January 2020")).isNull();
        assertThat(LinkedInProfilePdf.dates("Jan 2020 - ")).isNull();
        assertThat(LinkedInProfilePdf.dates(" - Dec 2021")).isNull();
        assertThat(LinkedInProfilePdf.dates("Jan 2020 - InvalidMonth")).isNull();
        assertThat(LinkedInProfilePdf.dates("(2020)")).isNull();

        // education(): detail without years, blank degree with years
        List<ProfileImportAiService.School> schools = LinkedInProfilePdf.education(List.of(
            company("Ecole A"), text("Master Informatique"),
            company("Ecole B"), text("· (2012 - 2015)"),
            company("Ecole C")
        ));
        assertThat(schools).containsExactly(
            new ProfileImportAiService.School("Ecole A", "Master Informatique", 0, 0),
            new ProfileImportAiService.School("Ecole B", null, 2012, 2015),
            new ProfileImportAiService.School("Ecole C", null, 0, 0));

        // positions(): odd duration words, non-digit count, unknown unit
        List<LinkedInProfileImport.Position> pos = LinkedInProfilePdf.positions(List.of(
            company("Co"), text("2 years 1"), title("Role 1"), text("2020 - 2021"),
            text("two years"), title("Role 2"), text("2018 - 2019"),
            text("2 weeks"), title("Role 3"), text("2016 - 2017")
        ));
        assertThat(pos).hasSize(3);

        // Minimal profile PDF: single-word name, single headline (no place), no Summary, no Experience, sidebar line before heading, empty language
        byte[] minimal = pdf(List.of(
            side("Orphan line"), side("Honors-Awards"), side("Prize"), side("Languages"), side("(Native)"),
            main(24, "Madonna"), main(12, "Independent Architect"),
            main(16, "Education"), main(12, "MIT")
        ));
        ProfileImportAiService.Reading reading = LinkedInProfilePdf.read(minimal, LocalDate.of(2026, 6, 15));
        assertThat(reading.firstName()).isEqualTo("Madonna");
        assertThat(reading.lastName()).isNull();
        assertThat(reading.city()).isNull();
        assertThat(reading.position()).isEqualTo("Independent Architect");
        assertThat(reading.bio()).isEqualTo("Independent Architect");
        assertThat(reading.languages()).isEmpty();
    }

    @Test
    void coversCrossColumnHeadingsEmptyUserPasswordEncryptedPdfWordSeparatorsAndDurationEdges() throws IOException {
        // Sidebar with a main heading ("Summary"), main with a sidebar heading ("Contact"), small line before larger name
        byte[] crossCol = pdf(List.of(
            side("Contact"), side("Summary"), side("+33 6 11 22 33 44"),
            main(10, "Header note"), main(26, "Jane Doe"), main(12, "Contact"), main(12, "Architect"),
            main(16, "Education"), main(12, "School One"), main(12, "School Two")
        ));
        ProfileImportAiService.Reading r = LinkedInProfilePdf.read(crossCol, LocalDate.of(2026, 6, 15));
        assertThat(r.firstName()).isEqualTo("Jane");
        assertThat(r.education()).hasSize(2);

        // Sidebar-only PDF (name == null) rejected as not a LinkedIn profile
        byte[] sidebarOnly = pdf(List.of(side("Contact"), side("alice@example.test")));
        assertThatThrownBy(() -> LinkedInProfilePdf.read(sidebarOnly, LocalDate.of(2026, 6, 15)))
            .isInstanceOf(FieldRejectedException.class).hasMessageContaining("not a LinkedIn profile");

        // Duration line at index 0 (above hits -1) and adjacent positions without company line (above <= previous)
        List<LinkedInProfileImport.Position> edgePos = LinkedInProfilePdf.positions(List.of(
            text("2 years"), title("Role A"), text("2022 - 2024"),
            title("Role B"), text("2020 - 2022")
        ));
        assertThat(edgePos).hasSize(2);

        // Empty-user-password encrypted PDF loads without InvalidPasswordException and hits document.isEncrypted()
        byte[] emptyPwdEncrypted;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.protect(new org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy("owner", "",
                new org.apache.pdfbox.pdmodel.encryption.AccessPermission()));
            doc.save(out);
            emptyPwdEncrypted = out.toByteArray();
        }
        assertThatThrownBy(() -> LinkedInProfilePdf.read(emptyPwdEncrypted, LocalDate.of(2026, 6, 15)))
            .isInstanceOf(FieldRejectedException.class).hasMessageContaining("protected");

        // Two words drawn with an explicit horizontal gap on the same baseline exercise writeWordSeparator()
        byte[] spaced;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 24);
                cs.newLineAtOffset(220, 740);
                cs.showText("Alice");
                cs.newLineAtOffset(90, 0);
                cs.showText("Smith");
                cs.endText();
                cs.beginText();
                cs.setFont(font, 16);
                cs.newLineAtOffset(220, 700);
                cs.showText("Education");
                cs.endText();
                cs.beginText();
                cs.setFont(font, 12);
                cs.newLineAtOffset(220, 675);
                cs.showText("MIT");
                cs.endText();
            }
            doc.save(out);
            spaced = out.toByteArray();
        }
        assertThat(LinkedInProfilePdf.read(spaced, LocalDate.of(2026, 6, 15)).lastName()).isEqualTo("Smith");
    }
}
