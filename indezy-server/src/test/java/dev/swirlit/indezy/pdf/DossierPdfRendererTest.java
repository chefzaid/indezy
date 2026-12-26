package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.SkillLevel;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class DossierPdfRendererTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 14);
    private final DossierPdfRenderer renderer = new DossierPdfRenderer();

    private static DossierDto dossier(String client, List<DossierDto.Mission> missions) {
        return new DossierDto("Alice Martin", "Lead Java", "Paris", List.of("alice@example.com", "06 12 34 56 78"),
            "Quinze ans de Java et de Kafka.", List.of(new DossierDto.Skill("Java", SkillLevel.EXPERT, 15),
            new DossierDto.Skill("Kafka", null, null)), List.of("Français", "Anglais"), List.of("CKA"),
            missions == null ? List.of(new DossierDto.Mission("Lead Java", client, LocalDate.of(2025, 3, 1), LocalDate.of(2026, 2, 28),
                "Java 21, Kafka", "Refonte du SI de paiement."), new DossierDto.Mission("Architecte", client, LocalDate.of(2026, 3, 2), null,
                null, null)) : missions, List.of(), List.of(), null, null);
    }

    private static String text(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    @Test
    void saysTheDossiersLanguageAndShowsItsTitle() throws IOException {
        try (PDDocument french = Loader.loadPDF(renderer.render(dossier("Banque Exemple", null), DocumentLanguage.FR, TODAY));
             PDDocument english = Loader.loadPDF(renderer.render(dossier("Banque Exemple", null), DocumentLanguage.EN, TODAY))) {
            assertThat(french.getDocumentCatalog().getLanguage()).isEqualTo("fr");
            assertThat(english.getDocumentCatalog().getLanguage()).isEqualTo("en");
            assertThat(english.getDocumentCatalog().getViewerPreferences().displayDocTitle()).isTrue();
            assertThat(english.getDocumentInformation().getTitle()).isNotBlank();
        }
    }

    @Test
    void writesTheProfileSkillsCertificationsAndMissionsInFrench() throws IOException {
        String text = text(renderer.render(dossier("Banque Exemple", null), DocumentLanguage.FR, TODAY));

        assertThat(text).contains("Alice Martin", "Dossier de compétences", "Lead Java · Paris", "alice@example.com",
            "Java (expert, 15 ans) · Kafka", "Français, Anglais", "CKA", "Lead Java · Banque Exemple", "Mars 2025 – février 2026",
            "depuis Mars 2026", "Environnement : Java 21, Kafka", "Généré par Indezy le 14 novembre 2026");
    }

    @Test
    void hidesTheClientsInEnglishAndSaysWhenNoMissionIsRecorded() throws IOException {
        String text = text(renderer.render(dossier(null, null), DocumentLanguage.EN, TODAY));
        assertThat(text).contains("Skills profile", "Client disclosed on request", "Environment: Java 21, Kafka");

        DossierDto empty = new DossierDto("A. M.", null, null, List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, null);
        assertThat(text(renderer.render(empty, DocumentLanguage.EN, TODAY))).contains("No signed mission recorded.")
            .doesNotContain("Summary", "Languages", "Education");
    }

    @Test
    void printsThePastPositionsAndSchoolsAfterTheMissions() throws IOException {
        DossierDto.Mission bank = new DossierDto.Mission("Développeuse Java", "Banque Exemple", LocalDate.of(2015, 9, 1),
            LocalDate.of(2019, 6, 30), "Java 8", "Paie.");
        DossierDto withHistory = new DossierDto("Alice Martin", null, null, List.of(), null, List.of(), List.of(), List.of(),
            dossier("Banque", null).missions(), List.of(bank), List.of(new DossierDto.Education("INSA Lyon", "Ingénieure", 2010, 2015),
            new DossierDto.Education("Lycée du Parc", null, null, 2010)), null, null);
        String text = text(renderer.render(withHistory, DocumentLanguage.FR, TODAY));
        assertThat(text).contains("Expériences antérieures", "Développeuse Java · Banque Exemple", "Septembre 2015 – juin 2019", "Formation",
            "Ingénieure · INSA Lyon (2010 – 2015)", "Lycée du Parc (2010)");
        assertThat(text.indexOf("Expériences antérieures")).isGreaterThan(text.indexOf("Lead Java · Banque"));

        // Without a won mission, the past positions are the experience, with no word of missing missions.
        DossierDto onlyHistory = new DossierDto("A. M.", null, null, List.of(), null, List.of(), List.of(), List.of(), List.of(),
            List.of(bank), List.of(), null, null);
        assertThat(text(renderer.render(onlyHistory, DocumentLanguage.EN, TODAY))).contains("Experience", "Développeuse Java")
            .doesNotContain("No signed mission", "Earlier experience");
    }

    @Test
    void goesOnToAnotherPageForManyMissions() throws IOException {
        List<DossierDto.Mission> missions = IntStream.range(0, 40).mapToObj(index -> new DossierDto.Mission("Mission " + index, "Client",
            LocalDate.of(2020, 1, 1), LocalDate.of(2020, 6, 30), "Java", "Une mission longue décrite sur plusieurs lignes. ".repeat(4)))
            .toList();
        try (PDDocument document = Loader.loadPDF(renderer.render(dossier("Client", missions), DocumentLanguage.FR, TODAY))) {
            assertThat(document.getNumberOfPages()).isGreaterThan(1);
            assertThat(document.getDocumentInformation().getTitle()).isEqualTo("Dossier de compétences – Alice Martin");
            assertThat(new PDFTextStripper().getText(document)).contains("Mission 39");
        }
    }

    @Test
    void writesTheSameDossierAsAnEditableWordDocument() throws IOException {
        java.util.Map<String, byte[]> parts = BillingDocxTest.parts(renderer.docx(dossier(null, null), DocumentLanguage.FR, TODAY));
        String document = new String(parts.get("word/document.xml"), java.nio.charset.StandardCharsets.UTF_8);
        String text = document.replaceAll("<[^>]+>", "");

        assertThat(text).contains("Alice Martin", "Dossier de compétences", "Lead Java · Paris", "alice@example.com",
            "Java (expert, 15 ans) · Kafka", "Français, Anglais", "CKA", "Lead Java · Client communiqué sur demande",
            "Mars 2025 – février 2026", "Refonte du SI de paiement.", "Environnement : Java 21, Kafka", "Généré par Indezy le 14 novembre 2026");
        assertThat(new String(parts.get("docProps/core.xml"), java.nio.charset.StandardCharsets.UTF_8)).contains("Alice Martin");
    }

    @Test
    void laysTheDossierOutCompactWithItsAccentAndPreviewsItsFirstPage() throws IOException {
        List<DossierDto.Mission> many = IntStream.range(0, 12).mapToObj(index -> new DossierDto.Mission("Mission " + index, "Client",
            LocalDate.of(2020 + index / 6, 1 + index % 6, 1), null, "Java", "Description longue de la mission ".repeat(20).strip())).toList();
        DossierLook compact = new DossierLook(dev.swirlit.indezy.model.enums.DossierStyle.COMPACT, "#1a73e8");
        assertThat(compact.accent()).isEqualTo("#1A73E8");
        assertThat(new DossierLook(null, "blue")).isEqualTo(DossierLook.CLASSIC);

        String text = text(renderer.render(dossier("Client", many), DocumentLanguage.FR, TODAY, compact));
        // The 8 latest missions only, each description cut with an ellipsis.
        assertThat(text).contains("Mission 7", "…").doesNotContain("Mission 8", "Mission 11");
        try (PDDocument classic = Loader.loadPDF(renderer.render(dossier("Client", many), DocumentLanguage.FR, TODAY));
             PDDocument tight = Loader.loadPDF(renderer.render(dossier("Client", many), DocumentLanguage.FR, TODAY, compact))) {
            assertThat(tight.getNumberOfPages()).isLessThan(classic.getNumberOfPages());
        }

        byte[] png = renderer.preview(dossier("Client", null), DocumentLanguage.FR, TODAY, compact, 50);
        assertThat(png).startsWith((byte) 0x89, (byte) 'P', (byte) 'N', (byte) 'G');
        java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
        assertThat(image.getWidth()).isBetween(400, 420);

        // Each page previews apart, with the count; a page past the last shows the last.
        PagePreview second = renderer.preview(dossier("Client", many), DocumentLanguage.FR, TODAY, DossierLook.CLASSIC, 2, 50);
        assertThat(second.pages()).isGreaterThan(1);
        assertThat(second.png()).isNotEqualTo(renderer.preview(dossier("Client", many), DocumentLanguage.FR, TODAY, DossierLook.CLASSIC, 1, 50).png());
        assertThat(renderer.preview(dossier("Client", many), DocumentLanguage.FR, TODAY, DossierLook.CLASSIC, 99, 50).png())
            .isEqualTo(renderer.preview(dossier("Client", many), DocumentLanguage.FR, TODAY, DossierLook.CLASSIC, second.pages(), 50).png());
    }

    @Test
    void laysTheDossierOutInTwoColumnsTheSideColumnTintedAndWhatItCannotHoldAfterTheMissions() throws IOException {
        DossierLook modern = new DossierLook(dev.swirlit.indezy.model.enums.DossierStyle.MODERN, "#1A73E8");
        assertThat(modern.tint()).isEqualTo("#E4EEFC");
        assertThat(new DossierLook(dev.swirlit.indezy.model.enums.DossierStyle.MODERN, null).tint()).isEqualTo("#EEF1F4");

        byte[] pdf = renderer.render(dossier("Banque Exemple", null), DocumentLanguage.FR, TODAY, modern);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            org.apache.pdfbox.text.PDFTextStripperByArea areas = new org.apache.pdfbox.text.PDFTextStripperByArea();
            areas.addRegion("side", new java.awt.geom.Rectangle2D.Float(0, 0, DossierPage.SIDEBAR, 842));
            areas.addRegion("main", new java.awt.geom.Rectangle2D.Float(DossierPage.SIDEBAR, 0, 595 - DossierPage.SIDEBAR, 842));
            areas.extractRegions(document.getPage(0));
            assertThat(areas.getTextForRegion("side")).contains("CONTACT", "alice@example.com", "Paris", "COMPÉTENCES", "Java (expert, 15 ans)",
                "LANGUES", "Anglais", "CKA").doesNotContain("Refonte");
            assertThat(areas.getTextForRegion("main")).contains("Alice Martin", "Lead Java", "Profil", "Quinze ans de Java", "Expériences",
                "Lead Java · Banque Exemple", "Refonte du SI de paiement.", "Généré par Indezy").doesNotContain("alice@example.com");
        }

        // A column too long for the first page: its blocks from the first that does not fit go after the missions.
        DossierDto crowded = dossier("Client", null);
        crowded = new DossierDto(crowded.name(), crowded.position(), crowded.city(), crowded.contact(), crowded.summary(),
            IntStream.range(0, 90).mapToObj(index -> new DossierDto.Skill("Compétence " + index, null, null)).toList(), crowded.languages(),
            crowded.certifications(), crowded.missions(), crowded.positions(), crowded.education(), null, null);
        try (PDDocument document = Loader.loadPDF(renderer.render(crowded, DocumentLanguage.FR, TODAY, modern))) {
            org.apache.pdfbox.text.PDFTextStripperByArea areas = new org.apache.pdfbox.text.PDFTextStripperByArea();
            areas.addRegion("side", new java.awt.geom.Rectangle2D.Float(0, 0, DossierPage.SIDEBAR, 842));
            areas.addRegion("main", new java.awt.geom.Rectangle2D.Float(DossierPage.SIDEBAR, 0, 595 - DossierPage.SIDEBAR, 842));
            areas.extractRegions(document.getPage(0));
            assertThat(areas.getTextForRegion("side")).contains("alice@example.com").doesNotContain("Compétence 0", "CKA");
            String all = new PDFTextStripper().getText(document);
            assertThat(all).contains("Compétence 0 · Compétence 1", "Compétence 89", "CKA");
            assertThat(all.indexOf("Compétence 0")).isGreaterThan(all.indexOf("Refonte du SI de paiement."));
        }

        java.util.Map<String, byte[]> parts = BillingDocxTest.parts(renderer.docx(dossier(null, null), DocumentLanguage.EN, TODAY, modern));
        String document = new String(parts.get("word/document.xml"), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(document).contains("w:fill=\"E4EEFC\"", "<w:tbl>");
        // Marked as English, for its spelling and a screen reader; a French one as French.
        assertThat(new String(parts.get("word/styles.xml"), java.nio.charset.StandardCharsets.UTF_8)).contains("<w:lang w:val=\"en-GB\"/>");
        assertThat(new String(parts.get("docProps/core.xml"), java.nio.charset.StandardCharsets.UTF_8)).contains("<dc:language>en-GB</dc:language>");
        assertThat(new String(BillingDocxTest.parts(renderer.docx(dossier(null, null), DocumentLanguage.FR, TODAY, modern)).get("word/styles.xml"),
            java.nio.charset.StandardCharsets.UTF_8)).contains("<w:lang w:val=\"fr-FR\"/>");
        assertThat(document.replaceAll("<[^>]+>", "")).contains("CONTACT", "alice@example.com", "SKILLS", "Alice Martin", "Skills profile", "Summary",
            "Refonte du SI de paiement.", "Generated by Indezy");
    }

    private static String docxText(byte[] docx) throws IOException {
        java.util.Map<String, byte[]> parts = BillingDocxTest.parts(docx);
        return new String(parts.get("word/document.xml"), java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    void writesWordDossiersWithOnlyPastPositionsOrNothingAndEveryWayOfDatingASchool() throws IOException {
        DossierDto base = dossier("Client", null);
        List<DossierDto.Education> schools = List.of(new DossierDto.Education("INSA Lyon", "Ingénieure", 2010, 2015),
            new DossierDto.Education("IUT Paris", null, null, 2008), new DossierDto.Education("Lycée Hoche", "Bac S", 2005, null),
            new DossierDto.Education("École du soir", null, null, null));
        DossierDto.Mission past = new DossierDto.Mission("Développeuse", null, LocalDate.of(2015, 9, 1), LocalDate.of(2020, 6, 30), "Java",
            "Paie en Java.\n\nMigration vers Kafka.");
        DossierDto positionsOnly = new DossierDto(base.name(), base.position(), base.city(), base.contact(), base.summary(), base.skills(),
            base.languages(), base.certifications(), List.of(), List.of(past), schools, null, null);
        DossierDto nothing = new DossierDto(base.name(), null, null, List.of(), "  ", List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, null);

        DossierLook compact = new DossierLook(dev.swirlit.indezy.model.enums.DossierStyle.COMPACT, "#0F766E");
        String classic = docxText(renderer.docx(positionsOnly, DocumentLanguage.FR, TODAY, compact)).replaceAll("<[^>]+>", "");
        // Past positions alone come under "Expériences", the client hidden; schools dated whichever way they are known.
        assertThat(classic).contains("Expériences", "Développeuse · Client communiqué sur demande", "Paie en Java.", "Migration vers Kafka.",
            "Ingénieure · INSA Lyon (2010 – 2015)", "IUT Paris (2008)", "Bac S · Lycée Hoche (2005)", "École du soir")
            .doesNotContain("Expériences antérieures");
        assertThat(docxText(renderer.docx(positionsOnly, DocumentLanguage.FR, TODAY, compact))).contains("0F766E");
        assertThat(docxText(renderer.docx(nothing, DocumentLanguage.EN, TODAY, compact)).replaceAll("<[^>]+>", ""))
            .contains("No signed mission recorded.");

        DossierLook modern = new DossierLook(dev.swirlit.indezy.model.enums.DossierStyle.MODERN, null);
        String twoColumns = docxText(renderer.docx(positionsOnly, DocumentLanguage.FR, TODAY, modern));
        assertThat(twoColumns).contains("w:fill=\"EEF1F4\"");
        assertThat(twoColumns.replaceAll("<[^>]+>", "")).contains("Expériences", "Développeuse · Client communiqué sur demande", "FORMATION",
            "IUT Paris (2008)");
        assertThat(docxText(renderer.docx(nothing, DocumentLanguage.EN, TODAY, modern)).replaceAll("<[^>]+>", ""))
            .contains("No signed mission recorded.").doesNotContain("CONTACT", "Summary");
        // Both missions and positions: the positions under their own heading.
        DossierDto both = new DossierDto(base.name(), base.position(), base.city(), base.contact(), base.summary(), base.skills(),
            base.languages(), base.certifications(), base.missions(), List.of(past), List.of(), null, null);
        assertThat(docxText(renderer.docx(both, DocumentLanguage.FR, TODAY, modern)).replaceAll("<[^>]+>", "")).contains("Expériences antérieures");
    }

    /** How many images the first page draws. */
    private static long images(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            org.apache.pdfbox.pdmodel.PDResources resources = document.getPage(0).getResources();
            long count = 0;
            for (org.apache.pdfbox.cos.COSName name : resources.getXObjectNames()) {
                count += resources.isImageXObject(name) ? 1 : 0;
            }
            return count;
        }
    }

    @Test
    void showsThePhotoInEachLayoutAndLeavesOutOneThatCannotBeRead() throws IOException {
        java.awt.image.BufferedImage square = new java.awt.image.BufferedImage(200, 200, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream jpeg = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(square, "jpeg", jpeg);
        byte[] photo = DossierLook.photo("data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(jpeg.toByteArray()));
        assertThat(photo).startsWith((byte) 0x89, (byte) 'P', (byte) 'N', (byte) 'G');
        for (dev.swirlit.indezy.model.enums.DossierStyle style : dev.swirlit.indezy.model.enums.DossierStyle.values()) {
            DossierLook look = new DossierLook(style, "#1A73E8", photo);
            assertThat(images(renderer.render(dossier("Client", null), DocumentLanguage.FR, TODAY, look))).as(style.name()).isEqualTo(1);
            assertThat(images(renderer.render(dossier("Client", null), DocumentLanguage.FR, TODAY, new DossierLook(style, "#1A73E8"))))
                .as(style.name()).isZero();
            assertThat(text(renderer.render(dossier("Client", null), DocumentLanguage.FR, TODAY, look))).contains("Alice Martin", "Lead Java");
            // The Word document carries it too.
            try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(
                    DossierDocx.render(dossier("Client", null), DocumentLanguage.FR, TODAY, look)))) {
                boolean media = false;
                for (java.util.zip.ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    media |= entry.getName().startsWith("word/media/");
                }
                assertThat(media).as(style.name()).isTrue();
            }
        }

        // Not an image (or one no reader takes): none, and the dossier is drawn all the same.
        assertThat(DossierLook.photo("data:image/png;base64,bm90IGFuIGltYWdl")).isEmpty();
        assertThat(DossierLook.photo("data:text/plain;base64,aGk=")).isEmpty();
        assertThat(DossierLook.photo(null)).isEmpty();
        assertThat(DossierLook.photo("data:image/png;base64,%%%")).isEmpty();
        DossierLook broken = new DossierLook(dev.swirlit.indezy.model.enums.DossierStyle.MODERN, null, new byte[] {1, 2, 3});
        assertThat(images(renderer.render(dossier("Client", null), DocumentLanguage.FR, TODAY, broken))).isZero();
        assertThat(broken).isEqualTo(new DossierLook(dev.swirlit.indezy.model.enums.DossierStyle.MODERN, null, new byte[] {1, 2, 3}))
            .hasToString("DossierLook[MODERN, null, photo]");

        DossierLook noPhoto = new DossierLook(null, "#112233", null);
        assertThat(noPhoto.photo()).isNull();
        assertThat(noPhoto.toString()).isEqualTo("DossierLook[CLASSIC, #112233]");
        assertThat(noPhoto.equals(new DossierLook(dev.swirlit.indezy.model.enums.DossierStyle.COMPACT, "#112233"))).isFalse();
        assertThat(noPhoto.equals(new DossierLook(dev.swirlit.indezy.model.enums.DossierStyle.CLASSIC, "#445566"))).isFalse();
        assertThat(noPhoto.equals(new DossierLook(dev.swirlit.indezy.model.enums.DossierStyle.CLASSIC, "#112233", new byte[] {9}))).isFalse();
        assertThat(noPhoto.equals("not-a-look")).isFalse();
        assertThat(noPhoto.equals(null)).isFalse();
    }

    @Test
    void coversDossierPageNullLookSidebarOverflowCutAndDossierDocxTermsAndEmptyPeriods() throws IOException {
        DossierDto base = dossier("Client", null);
        // DossierPage: null look defaults to CLASSIC; cut() without space in second half
        assertThat(text(renderer.render(base, DocumentLanguage.FR, TODAY, null))).contains("Alice Martin");
        assertThat(DossierPage.cut("x".repeat(DossierPage.COMPACT_DESCRIPTION + 20))).endsWith("…");

        // MODERN layout with huge contact list + education so both CONTACT (skipped) and EDUCATION (newline-joined) overflow sidebar
        List<String> hugeContact = IntStream.range(0, 60).mapToObj(i -> "Contact line " + i + " — 75001 Paris").toList();
        DossierDto overflowed = new DossierDto(base.name(), base.position(), base.city(), hugeContact, base.summary(),
            base.skills(), base.languages(), base.certifications(), base.missions(), base.positions(),
            List.of(new DossierDto.Education("INSA Lyon", "Ingénieure", 2010, 2015)), null, null);
        DossierLook modern = new DossierLook(dev.swirlit.indezy.model.enums.DossierStyle.MODERN, "#1A73E8");
        assertThat(text(renderer.render(overflowed, DocumentLanguage.FR, TODAY, modern))).contains("INSA Lyon");

        // DossierDocx: terms != null, blank summary, mission & position with null startsOn (empty period), and blank paragraph line
        DossierDto.Mission undatedMission = new DossierDto.Mission("Architecte", "Acme", null, null, "Java", "Ligne 1\n   \nLigne 2");
        DossierDto.Mission undatedPos = new DossierDto.Mission("Lead", "OldCo", null, null, "Spring", "Desc");
        DossierDto docxEdge = new DossierDto(base.name(), base.position(), base.city(), base.contact(), "   ",
            base.skills(), base.languages(), base.certifications(), List.of(undatedMission), List.of(undatedPos),
            List.of(), "Disponible immédiatement", 700);
        String xml = docxText(renderer.docx(docxEdge, DocumentLanguage.FR, TODAY, DossierLook.CLASSIC)).replaceAll("<[^>]+>", "");
        assertThat(xml).contains("Disponible immédiatement", "700", "Ligne 1", "Ligne 2");

        // Same edge cases in MODERN (two-column) layout + classic summary with blank line
        String modernXml = docxText(renderer.docx(docxEdge, DocumentLanguage.FR, TODAY, modern)).replaceAll("<[^>]+>", "");
        assertThat(modernXml).contains("Disponible immédiatement", "700", "Ligne 1", "Ligne 2");
        DossierDto blankLineSummary = new DossierDto(base.name(), base.position(), base.city(), base.contact(), "Para 1\n   \nPara 2",
            base.skills(), base.languages(), base.certifications(), List.of(undatedMission), List.of(), List.of(), null, null);
        assertThat(docxText(renderer.docx(blankLineSummary, DocumentLanguage.FR, TODAY, DossierLook.CLASSIC)).replaceAll("<[^>]+>", ""))
            .contains("Para 1", "Para 2");
    }
}
