package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.DocumentLetterhead;
import dev.swirlit.indezy.model.DocumentLogo;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.enums.ActivityDayPeriod;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.model.enums.ActivityReportLayout;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.LegalForm;
import dev.swirlit.indezy.repository.DocumentFontFileRepository;
import dev.swirlit.indezy.repository.DocumentLetterheadRepository;
import dev.swirlit.indezy.repository.DocumentLogoRepository;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ActivityReportPdfRendererTest {

    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final Instant DECIDED_AT = Instant.parse("2026-12-01T09:42:00Z");

    private final ActivityReportPdfRenderer renderer = new ActivityReportPdfRenderer();

    @Test
    void dailyTable_InFrench_ShouldPrintTheMonthDayByDayWithHolidaysTotalsAndTheElectronicApproval() throws IOException {
        Rendered pdf = render(document(template(ActivityReportLayout.DAILY_TABLE, true, DocumentLanguage.FR),
            ActivityReportStatus.VALIDATED, "Merci, conforme."));

        assertThat(pdf.pageSize().getWidth()).isEqualTo(PDRectangle.A4.getWidth());
        assertThat(pdf.pageSize().getHeight()).isEqualTo(PDRectangle.A4.getHeight());
        assertThat(pdf.pages()).isEqualTo(1);
        assertThat(pdf.text())
            .contains("Compte rendu d'activité", "Novembre 2026", "Validé")
            .contains("Zoé Lefèvre-Dubœuf", "Société Générale", "Capgemini", "Développeur Java")
            .contains("du 01/11/2026 au 30/11/2026")
            .contains("02/11/2026 Lundi 1 Sur site", "06/11/2026 Vendredi 1 Télétravail", "13/11/2026 Vendredi 0,5 Télétravail")
            .contains("Jour férié : Toussaint", "Jour férié : Armistice 1918", "Absence")
            .contains("Jours travaillés : 18,5", "dont 16 sur site et 2,5 en télétravail", "Absences : 1",
                "Jours ouvrés du mois : 20")
            .contains("Commentaire du consultant", "Pont du 10 posé")
            .contains("Validé électroniquement par Jean-Marc Dupont", "le 01/12/2026 à 10:42 (heure de Paris)",
                "Commentaire : Merci, conforme.")
            .contains("Retour avant le 25 à adv@esn.example");
        assertThat(pdf.title()).isEqualTo("Compte rendu d'activité - Novembre 2026");
    }

    @Test
    void calendarGrid_InEnglish_ShouldPrintALandscapeGridWithCodesAndTheClientsTitle() throws IOException {
        ActivityReportTemplate template = new ActivityReportTemplate("Monthly timesheet", ActivityReportLayout.CALENDAR_GRID,
            true, DocumentLanguage.EN, null);

        Rendered pdf = render(document(template, ActivityReportStatus.REJECTED, "The 20th was worked"));

        assertThat(pdf.pageSize().getWidth()).isEqualTo(PDRectangle.A4.getHeight());
        assertThat(pdf.pages()).isEqualTo(1);
        assertThat(pdf.text())
            .contains("Monthly timesheet", "November 2026", "Corrections requested")
            .contains("Agency / intermediary", "Assignment", "from 01/11/2026 to 30/11/2026")
            .contains("Worked", "Location", "Absence", "O: on site · R: remote · H: public holiday · 0.5: half day")
            .contains("Public holidays: 01/11/2026 All Saints' Day, 11/11/2026 Armistice Day")
            .contains("Days worked: 18.5", "of which 16 on site and 2.5 remote", "Business days in the month: 20")
            .contains("Corrections requested by Jean-Marc Dupont", "on 01/12/2026 at 10:42 (Paris time)", "Corrections to make: The 20th was worked")
            .doesNotContain("Retour avant");
        assertThat(pdf.title()).isEqualTo("Monthly timesheet - November 2026");
    }

    @Test
    void withoutLocation_ShouldLeaveOutTheOnSiteAndRemoteSplit() throws IOException {
        Rendered table = render(document(template(ActivityReportLayout.DAILY_TABLE, false, DocumentLanguage.FR),
            ActivityReportStatus.DRAFT, null));
        Rendered grid = render(document(template(ActivityReportLayout.CALENDAR_GRID, false, DocumentLanguage.FR),
            ActivityReportStatus.DRAFT, null));

        assertThat(table.text()).contains("Brouillon", "Jours travaillés : 18,5", "Nom, date et signature")
            .doesNotContain("Sur site", "Télétravail", "dont 16", "Lieu", "Validé électroniquement");
        assertThat(grid.text()).doesNotContain("Lieu", "S : sur site", "T : télétravail").contains("Absence", "F : jour férié");
    }

    @Test
    void daysWorkedWithoutSayingWhere_ShouldCountAsWorkedWithoutAPlace() throws IOException {
        List<ActivityDay> days = List.of(new ActivityDay(NOVEMBER.atDay(2), ActivityDayType.WORKED, false),
            new ActivityDay(NOVEMBER.atDay(3), ActivityDayType.WORKED, true),
            new ActivityDay(NOVEMBER.atDay(4), ActivityDayType.ONSITE, false));
        ActivityReportDocument some = new ActivityReportDocument(template(ActivityReportLayout.DAILY_TABLE, true, DocumentLanguage.FR),
            "Zoé", "Acme", null, "Développeur", NOVEMBER, days, null, ActivityReportStatus.DRAFT, null, null, null, null);
        ActivityReportDocument none = new ActivityReportDocument(template(ActivityReportLayout.CALENDAR_GRID, true, DocumentLanguage.FR),
            "Zoé", "Acme", null, "Développeur", NOVEMBER, days.subList(0, 2), null, ActivityReportStatus.DRAFT, null, null, null, null);

        // The split accounts for unspecified worked days too when mixed with onsite/remote days.
        assertThat(render(some).text()).contains("Jours travaillés : 2,5", "dont 1 sur site, 0 en télétravail et 1,5 non précisé");
        assertThat(render(none).text()).contains("Jours travaillés : 1,5").doesNotContain("dont", "Sur site", "Télétravail");
    }

    @Test
    void daysOfTwoHalves_ShouldPrintBothPlacesAndTheHalfAbsence() throws IOException {
        List<ActivityDay> days = List.of(new ActivityDay(NOVEMBER.atDay(2), ActivityDayType.ONSITE, true, ActivityDayPeriod.MORNING),
            new ActivityDay(NOVEMBER.atDay(2), ActivityDayType.REMOTE, true, ActivityDayPeriod.AFTERNOON),
            new ActivityDay(NOVEMBER.atDay(3), ActivityDayType.WORKED, true, ActivityDayPeriod.MORNING),
            new ActivityDay(NOVEMBER.atDay(3), ActivityDayType.ABSENCE, true, ActivityDayPeriod.AFTERNOON));
        ActivityReportDocument table = new ActivityReportDocument(template(ActivityReportLayout.DAILY_TABLE, true, DocumentLanguage.FR),
            "Zoé", "Acme", null, "Développeur", NOVEMBER, days, null, ActivityReportStatus.DRAFT, null, null, null, null);
        ActivityReportDocument grid = new ActivityReportDocument(template(ActivityReportLayout.CALENDAR_GRID, true, DocumentLanguage.FR),
            "Zoé", "Acme", null, "Développeur", NOVEMBER, days, null, ActivityReportStatus.DRAFT, null, null, null, null);

        assertThat(render(table).text()).contains("Sur site / Télétravail", "Absence (demi-journée, après-midi)", "Jours travaillés : 1,5",
            "dont 0,5 sur site, 0,5 en télétravail et 0,5 non précisé", "Absences : 0,5");
        assertThat(render(grid).text()).contains("S/T");
    }

    @Test
    void submittedReport_ShouldWaitForASignatureWithoutDecision() throws IOException {
        ActivityReportDocument document = new ActivityReportDocument(template(ActivityReportLayout.DAILY_TABLE, true,
            DocumentLanguage.EN), "Zoé", "Acme", null, "Developer", NOVEMBER, List.of(), null,
            ActivityReportStatus.SUBMITTED, null, null, null, null);

        Rendered pdf = render(document);

        assertThat(pdf.text()).contains("Awaiting approval", "Name, date and signature", "Days worked: 0", "Absences: 0")
            .doesNotContain("Agency / intermediary", "of which", "Consultant's comment");
    }

    @Test
    void unprintableCharactersAndLongTexts_ShouldBeReplacedWrappedAndCutInsteadOfFailing() throws IOException {
        String longWord = "x".repeat(400);
        String comment = "Mission 李 avec un émoji 🚀. " + "Une longue explication du mois. ".repeat(40) + longWord;
        ActivityReportDocument document = new ActivityReportDocument(template(ActivityReportLayout.DAILY_TABLE, true,
            DocumentLanguage.FR), "Consultant 李", "Client", null, "Rôle " + "très long ".repeat(30), NOVEMBER, days(),
            comment, ActivityReportStatus.VALIDATED, "Validateur", DECIDED_AT, "Commentaire ".repeat(40), null);

        Rendered pdf = render(document);

        assertThat(pdf.pages()).isEqualTo(2);
        assertThat(pdf.text()).contains("Consultant ?", "Mission ? avec un émoji ?", "…").doesNotContain("李");
    }

    @Test
    void company_ShouldPrintTheLogoNameAndContactBesideTheTitleAndTheLegalMentionsInTheFooterOnBothLayouts() throws IOException {
        InvoiceSeller seller = new InvoiceSeller();
        seller.setName("Lefèvre Conseil");
        seller.setLegalForm(LegalForm.SASU);
        seller.setShareCapital(1000);
        seller.setRegistration("RCS Paris 123 456 789");
        seller.setAddress("12 rue des Lilas\n75011 Paris");
        seller.setSiret("12345678900012");
        seller.setVatNumber("FR12123456789");
        seller.setLogoId(7L);
        DocumentLogo logo = new DocumentLogo();
        logo.setContent(png());
        DocumentLogoRepository logos = mock(DocumentLogoRepository.class);
        when(logos.findById(7L)).thenReturn(Optional.of(logo));
        renderer.setLogos(logos);
        ActivityReportDocument.Company company = ActivityReportDocument.Company.of(seller, "zoe@lefevre.example · 06 12 34 56 78",
            DocumentLanguage.FR);

        for (ActivityReportLayout layout : ActivityReportLayout.values()) {
            ActivityReportDocument plain = document(template(layout, true, DocumentLanguage.FR), ActivityReportStatus.VALIDATED, null);
            byte[] bytes = renderer.render(plain.withCompany(company));

            try (PDDocument pdf = Loader.loadPDF(bytes)) {
                String text = new PDFTextStripper().getText(pdf).replaceAll("[ \\t]+", " ");
                assertThat(pdf.getNumberOfPages()).as(layout.name()).isEqualTo(1);
                assertThat(text).contains("Lefèvre Conseil", "12 rue des Lilas", "75011 Paris", "SASU au capital de 1 000,00 €",
                    "RCS Paris 123 456 789", "SIRET : 12345678900012", "N° TVA intracommunautaire : FR12123456789",
                    "zoe@lefevre.example · 06 12 34 56 78", "Compte rendu d'activité");
                assertThat(text.indexOf("zoe@lefevre.example")).isLessThan(text.indexOf("Consultant"));
                // The legal mentions sit in the footer, on one line.
                assertThat(text).contains("SASU au capital de 1 000,00 € · RCS Paris 123 456 789 · SIRET : 12345678900012 · " +
                    "N° TVA intracommunautaire : FR12123456789");
                assertThat(images(pdf.getPage(0).getResources())).isEqualTo(1);
            }
        }
    }

    @Test
    void company_WithoutALogo_ShouldPrintItsDetailsOnly() throws IOException {
        InvoiceSeller seller = new InvoiceSeller();
        seller.setName("Zoé Lefèvre");
        seller.setLegalForm(LegalForm.MICRO_ENTREPRISE);
        seller.setVatExempt(true);
        seller.setVatNumber("FR12123456789");
        ActivityReportDocument plain = document(template(ActivityReportLayout.DAILY_TABLE, true, DocumentLanguage.EN),
            ActivityReportStatus.DRAFT, null);

        byte[] bytes = renderer.render(plain.withCompany(ActivityReportDocument.Company.of(seller, null, DocumentLanguage.EN)));

        try (PDDocument pdf = Loader.loadPDF(bytes)) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("Zoé Lefèvre EI").doesNotContain("FR12123456789");
            assertThat(images(pdf.getPage(0).getResources())).isZero();
        }
    }

    @Test
    void template_OfAClient_ShouldFallBackToTheDefaultsForUnsetFields() {
        Client client = new Client();
        client.setActivityReportTitle("   ");
        ActivityReportTemplate defaults = ActivityReportTemplate.of(client);

        assertThat(defaults).isEqualTo(new ActivityReportTemplate(null, ActivityReportLayout.DAILY_TABLE, true,
            DocumentLanguage.FR, null));
        assertThat(ActivityReportTemplate.of(null)).isEqualTo(defaults);

        client.setActivityReportTitle(" Relevé ");
        client.setActivityReportShowsLocation(false);
        client.setActivityReportFooter(" Merci ");
        assertThat(ActivityReportTemplate.of(client)).isEqualTo(new ActivityReportTemplate("Relevé",
            ActivityReportLayout.DAILY_TABLE, false, DocumentLanguage.FR, "Merci"));
    }

    @Test
    void portraitWithLetterheadFontsAndMissionLogBullets_ShouldRenderCleanlyAndSkipLetterheadOnLandscape() throws IOException {
        byte[] letterheadPdf;
        try (PDDocument bg = new PDDocument()) {
            bg.addPage(new org.apache.pdfbox.pdmodel.PDPage(PDRectangle.A4));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bg.save(out);
            letterheadPdf = out.toByteArray();
        }
        DocumentLetterhead lh = new DocumentLetterhead();
        lh.setContent(letterheadPdf);
        DocumentLetterheadRepository letterheads = mock(DocumentLetterheadRepository.class);
        when(letterheads.findById(5L)).thenReturn(Optional.of(lh));
        when(letterheads.findById(99L)).thenReturn(Optional.empty());
        DocumentFontFileRepository fontFiles = mock(DocumentFontFileRepository.class);
        DocumentLogoRepository logos = mock(DocumentLogoRepository.class);

        renderer.setLetterheads(letterheads);
        renderer.setFonts(fontFiles);
        renderer.setLogos(logos);

        InvoiceSeller seller = new InvoiceSeller();
        seller.setName("Lefèvre Conseil");
        seller.setLetterheadId(5L);
        seller.setLetterheadTopMm(35);
        seller.setLetterheadBottomMm(20);
        ActivityReportDocument.Company withLh = ActivityReportDocument.Company.of(seller, "zoe@lefevre.example", DocumentLanguage.FR);

        ActivityReportDocument portrait = document(template(ActivityReportLayout.DAILY_TABLE, true, DocumentLanguage.FR),
            ActivityReportStatus.DRAFT, null).withCompany(withLh);
        byte[] portraitBytes = renderer.render(portrait, List.of("Livraison API v2", "Migration Kafka"));
        try (PDDocument pdf = Loader.loadPDF(portraitBytes)) {
            assertThat(pdf.getNumberOfPages()).isGreaterThanOrEqualTo(1);
            assertThat(new PDFTextStripper().getText(pdf)).contains("Livraison API v2");
        }

        // Missing letterhead ID and landscape layout skip letterhead cleanly
        seller.setLetterheadId(99L);
        ActivityReportDocument missingLh = document(template(ActivityReportLayout.DAILY_TABLE, true, DocumentLanguage.FR),
            ActivityReportStatus.DRAFT, null).withCompany(ActivityReportDocument.Company.of(seller, null, DocumentLanguage.FR));
        assertThat(renderer.render(missingLh)).isNotEmpty();

        ActivityReportDocument landscape = document(template(ActivityReportLayout.CALENDAR_GRID, true, DocumentLanguage.FR),
            ActivityReportStatus.DRAFT, null).withCompany(withLh);
        assertThat(renderer.render(landscape)).isNotEmpty();

        // Null company with letterheads/logos wired
        ActivityReportDocument noCompany = document(template(ActivityReportLayout.DAILY_TABLE, true, DocumentLanguage.FR),
            ActivityReportStatus.DRAFT, null);
        assertThat(renderer.render(noCompany)).isNotEmpty();
    }

    @Test
    void coversNullBulletsEnAccomplishmentsNoHolidayGridTablePageBreakBlankCommentAndHalfDayAbsenceVariants() throws IOException {
        // 1. Null bullets, blank comment, VALIDATED with null decidedAt, half-day MORNING absence & half-day absence without period
        YearMonth feb = YearMonth.of(2026, 2); // No French public holidays
        List<ActivityDay> edgeDays = List.of(
            new ActivityDay(feb.atDay(2), ActivityDayType.ABSENCE, true, ActivityDayPeriod.MORNING),
            new ActivityDay(feb.atDay(3), ActivityDayType.ABSENCE, true, null));
        ActivityReportDocument enDoc = new ActivityReportDocument(
            template(ActivityReportLayout.DAILY_TABLE, true, DocumentLanguage.EN),
            "Zoé", "Acme", null, "Dev", feb, edgeDays, "   ",
            ActivityReportStatus.VALIDATED, "Validator", null, null, null);
        assertThat(renderer.render(enDoc, null)).isNotEmpty();
        byte[] enBullets = renderer.render(enDoc, List.of("Shipped billing v2"));
        try (PDDocument pdf = Loader.loadPDF(enBullets)) {
            String text = new PDFTextStripper().getText(pdf);
            assertThat(text).contains("Key accomplishments", "Shipped billing v2");
        }

        // 2. Calendar grid in a month with zero public holidays
        ActivityReportDocument febGrid = new ActivityReportDocument(
            template(ActivityReportLayout.CALENDAR_GRID, true, DocumentLanguage.FR),
            "Zoé", "Acme", null, "Dev", feb, edgeDays, null,
            ActivityReportStatus.DRAFT, null, null, null, null);
        assertThat(renderer.render(febGrid)).isNotEmpty();

        // 3. Tall letterhead margins on a 31-day month force dailyTable() across 2 pages (reprinting tableHeader)
        byte[] letterheadPdf;
        try (PDDocument bg = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            bg.addPage(new org.apache.pdfbox.pdmodel.PDPage(PDRectangle.A4));
            bg.save(out);
            letterheadPdf = out.toByteArray();
        }
        DocumentLetterhead lh = new DocumentLetterhead();
        lh.setContent(letterheadPdf);
        DocumentLetterheadRepository letterheads = mock(DocumentLetterheadRepository.class);
        when(letterheads.findById(8L)).thenReturn(Optional.of(lh));
        renderer.setLetterheads(letterheads);

        InvoiceSeller seller = new InvoiceSeller();
        seller.setName("Tall Margin SASU");
        seller.setLetterheadId(8L);
        seller.setLetterheadTopMm(65);
        seller.setLetterheadBottomMm(65);
        ActivityReportDocument dec = new ActivityReportDocument(
            template(ActivityReportLayout.DAILY_TABLE, true, DocumentLanguage.FR),
            "Zoé", "Acme", null, "Dev", YearMonth.of(2026, 12), List.of(), null,
            ActivityReportStatus.DRAFT, null, null, null, null)
            .withCompany(ActivityReportDocument.Company.of(seller, null, DocumentLanguage.FR));
        byte[] multiPage = renderer.render(dec);
        try (PDDocument pdf = Loader.loadPDF(multiPage)) {
            assertThat(pdf.getNumberOfPages()).isGreaterThanOrEqualTo(2);
        }
    }

    private static ActivityReportTemplate template(ActivityReportLayout layout, boolean showsLocation, DocumentLanguage language) {
        return new ActivityReportTemplate(null, layout, showsLocation, language, "Retour avant le 25 à adv@esn.example");
    }

    private static ActivityReportDocument document(ActivityReportTemplate template, ActivityReportStatus status, String decision) {
        return new ActivityReportDocument(template, "Zoé Lefèvre-Dubœuf", "Société Générale", "Capgemini",
            "Développeur Java / Spring Boot", NOVEMBER, days(), "Pont du 10 posé avec le manager.", status,
            "Jean-Marc Dupont", DECIDED_AT, decision, null);
    }

    /** Weekdays except the 11th (Armistice): remote on Fridays, a half day on the 13th, an absence on the 20th. */
    private static List<ActivityDay> days() {
        List<ActivityDay> days = new ArrayList<>();
        for (LocalDate date = NOVEMBER.atDay(1); !date.isAfter(NOVEMBER.atEndOfMonth()); date = date.plusDays(1)) {
            if (date.getDayOfWeek().getValue() >= DayOfWeek.SATURDAY.getValue() || date.getDayOfMonth() == 11) {
                continue;
            }
            ActivityDayType type = date.getDayOfWeek() == DayOfWeek.FRIDAY ? ActivityDayType.REMOTE : ActivityDayType.ONSITE;
            days.add(new ActivityDay(date, date.getDayOfMonth() == 20 ? ActivityDayType.ABSENCE : type, date.getDayOfMonth() == 13));
        }
        return days;
    }

    private Rendered render(ActivityReportDocument document) throws IOException {
        byte[] bytes = renderer.render(document);
        assertThat(new String(bytes, 0, 5, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        try (PDDocument pdf = Loader.loadPDF(bytes)) {
            String text = new PDFTextStripper().getText(pdf).replaceAll("[ \\t]+", " ");
            return new Rendered(text, pdf.getNumberOfPages(), pdf.getPage(0).getMediaBox(),
                pdf.getDocumentInformation().getTitle());
        }
    }

    private static int images(PDResources resources) throws IOException {
        int count = 0;
        for (COSName name : resources.getXObjectNames()) {
            if (resources.getXObject(name) instanceof PDImageXObject) {
                count++;
            }
        }
        return count;
    }

    /** A small opaque PNG. */
    private static byte[] png() throws IOException {
        BufferedImage image = new BufferedImage(120, 40, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return output.toByteArray();
    }

    private record Rendered(String text, int pages, PDRectangle pageSize, String title) {
    }
}
