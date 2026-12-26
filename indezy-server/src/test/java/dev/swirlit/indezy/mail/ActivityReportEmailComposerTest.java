package dev.swirlit.indezy.mail;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.service.ActivityReportService.DecisionNotice;
import dev.swirlit.indezy.service.ActivityReportService.LinkNotice;
import dev.swirlit.indezy.service.ActivityReportService.PdfFile;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.YearMonth;

import static org.assertj.core.api.Assertions.assertThat;

class ActivityReportEmailComposerTest {

    private final ActivityReportEmailComposer composer = new ActivityReportEmailComposer(
        new MailProperties("re_test", "Indezy <noreply@swirlit.dev>", "https://indezy.example/", "https://api.resend.test"));
    private final Instant until = Instant.parse("2026-12-18T10:00:00Z");
    private final LinkNotice notice = new LinkNotice("Jean", "Jean Dupont", "jean@capgemini.example", "Zoé <Martin>", "zoe@martin.example",
        "Développeur Java", "Capgemini", YearMonth.of(2026, 11), 19.5, new PdfFile("CRA.pdf", new byte[] {1, 2}), DocumentLanguage.FR);

    @Test
    void asksTheValidatorInFrenchWithBothLinksAndThePdf_AnswersGoingToTheFreelancer() {
        Email email = composer.validationRequest(notice, DocumentLanguage.FR, "tok3n", until, "k-1");

        assertThat(email.to()).isEqualTo("jean@capgemini.example");
        assertThat(email.subject()).isEqualTo("CRA de novembre 2026 à valider : Zoé <Martin>");
        assertThat(email.text()).contains("Bonjour Jean,", "19,5 jours travaillés", "Capgemini",
            "Valider : https://indezy.example/activity-report?decision=approve#tok3n",
            "Demander des corrections : https://indezy.example/activity-report?decision=corrections#tok3n", "18 décembre 2026");
        assertThat(email.html()).contains("Zoé &lt;Martin&gt;").doesNotContain("<Martin>");
        assertThat(email.senderName()).isEqualTo("Zoé <Martin>");
        assertThat(email.replyTo()).isEqualTo("zoe@martin.example");
        assertThat(email.attachments()).singleElement().satisfies(file -> {
            assertThat(file.fileName()).isEqualTo("CRA.pdf");
            assertThat(file.content()).containsExactly(1, 2);
        });
        assertThat(email.idempotencyKey()).isEqualTo("k-1");
    }

    @Test
    void asksInEnglish_GreetingAContactWithoutFirstName() {
        LinkNotice nameless = new LinkNotice(null, null, "rh@acme.example", "Zoé Martin", null, "Java developer", "Acme", YearMonth.of(2026, 11),
            1, new PdfFile("CRA.pdf", new byte[0]), DocumentLanguage.EN);

        Email email = composer.validationRequest(nameless, DocumentLanguage.EN, "tok3n", until, "k-1");

        assertThat(email.subject()).isEqualTo("Activity report for November 2026 to validate: Zoé Martin");
        assertThat(email.text()).startsWith("Hello,").contains("1 day worked", "Request corrections", "December 18, 2026");
    }

    @Test
    void tellsTheFreelancerOfTheValidation() {
        Email email = composer.decision(new DecisionNotice(42L, "zoe@martin.example", "Zoé Martin", "Développeur Java", "Capgemini",
            YearMonth.of(2026, 11), true, "Jean Dupont", null, DocumentLanguage.FR, java.util.List.of()), DocumentLanguage.FR, "k-2");

        assertThat(email.to()).isEqualTo("zoe@martin.example");
        assertThat(email.subject()).isEqualTo("Jean Dupont a validé votre CRA de novembre 2026");
        assertThat(email.text()).contains("facturer", "https://indezy.example/projects/42");
        assertThat(email.replyTo()).isNull();
    }

    @Test
    void tellsTheFreelancerOfTheCorrectionsAsked_InEnglish() {
        Email email = composer.decision(new DecisionNotice("zoe@martin.example", "Java developer", "Acme", YearMonth.of(2026, 11), false,
            "Jean Dupont", "The 11th is a holiday"), DocumentLanguage.EN, "k-2");

        assertThat(email.subject()).isEqualTo("Jean Dupont asks for corrections to your activity report for November 2026");
        assertThat(email.text()).contains("The 11th is a holiday", "open again");
    }

    @Test
    void composesCoValidatorAndFallbackFilenameAndEnglishFrenchDecisions() {
        LinkNotice blankFile = new LinkNotice("   ", null, "v@acme.fr", "Zoé", "zoe@acme.fr", "Dev", "Acme",
            YearMonth.of(2026, 11), 20, new PdfFile("  ", new byte[]{1}), DocumentLanguage.FR);
        assertThat(composer.validationRequest(blankFile, DocumentLanguage.FR, "t", until, "k").attachments().getFirst().fileName())
            .isEqualTo("CRA-2026-11.pdf");

        DecisionNotice approved = new DecisionNotice(42L, "zoe@acme.fr", "Zoé Martin", "Dev Java", "Acme",
            YearMonth.of(2026, 11), true, "Jean", null, DocumentLanguage.EN, java.util.List.of());
        assertThat(composer.decision(approved, DocumentLanguage.EN, "k1").subject()).contains("validated your activity report");

        DecisionNotice rejected = new DecisionNotice(null, "zoe@acme.fr", "   ", "Dev Java", "Acme",
            YearMonth.of(2026, 11), false, "Jean", "Jour 12 faux", DocumentLanguage.FR, java.util.List.of());
        assertThat(composer.decision(rejected, DocumentLanguage.FR, "k2").text()).contains("/activity-reports", "Jour 12 faux");

        assertThat(composer.coValidatorDecision(approved, "v2@acme.fr", DocumentLanguage.EN, "k3").subject())
            .contains("already validated (Zoé Martin)");
        assertThat(composer.coValidatorDecision(approved, "v2@acme.fr", DocumentLanguage.FR, "k4").subject())
            .contains("déjà validé (Zoé Martin)");
        assertThat(composer.coValidatorDecision(rejected, "v2@acme.fr", DocumentLanguage.EN, "k5").text())
            .contains("Dev Java", "No further action");
        assertThat(composer.coValidatorDecision(rejected, "v2@acme.fr", DocumentLanguage.FR, "k6").text())
            .contains("corrections", "Aucune action supplémentaire");

        // Null PDF, PDF with null fileName, and coValidatorDecision with null consultantName
        LinkNotice nullPdf = new LinkNotice("Jean", null, "v@acme.fr", "Zoé", "zoe@acme.fr", "Dev", "Acme",
            YearMonth.of(2026, 11), 20, null, DocumentLanguage.FR);
        assertThat(composer.validationRequest(nullPdf, DocumentLanguage.FR, "t", until, "k7").attachments()).isEmpty();
        LinkNotice nullNamePdf = new LinkNotice("Jean", null, "v@acme.fr", "Zoé", "zoe@acme.fr", "Dev", "Acme",
            YearMonth.of(2026, 11), 20, new PdfFile(null, new byte[]{1}), DocumentLanguage.FR);
        assertThat(composer.validationRequest(nullNamePdf, DocumentLanguage.FR, "t", until, "k8").attachments().getFirst().fileName())
            .isEqualTo("CRA-2026-11.pdf");
        DecisionNotice nullConsultant = new DecisionNotice(null, "zoe@acme.fr", null, "Dev Java", "Acme",
            YearMonth.of(2026, 11), true, "Jean", null, DocumentLanguage.EN, java.util.List.of());
        assertThat(composer.coValidatorDecision(nullConsultant, "v2@acme.fr", DocumentLanguage.EN, "k9").text())
            .contains("Dev Java");
    }
}
