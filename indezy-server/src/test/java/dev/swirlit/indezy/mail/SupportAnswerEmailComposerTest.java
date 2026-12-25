package dev.swirlit.indezy.mail;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SupportAnswerEmailComposerTest {

    private final SupportAnswerEmailComposer composer = new SupportAnswerEmailComposer(
        new MailProperties("key", "Indezy <noreply@swirlit.dev>", "https://indezy.swirlit.dev", "https://api.resend.com"));

    @Test
    void composesMemberAndVisitorEmailsInFrenchAndEnglish() {
        Email memberFr = composer.compose("ada@example.com", "Bug <PDF>", DocumentLanguage.FR, "k1");
        assertThat(memberFr.subject()).contains("support d'Indezy");
        assertThat(memberFr.html()).contains("Bug &lt;PDF&gt;").contains("/support").contains("Lire la réponse");
        assertThat(memberFr.text()).contains("Lisez-la").doesNotContain("Read");

        Email memberEn = composer.compose("ada@example.com", "Bug <PDF>", DocumentLanguage.EN, "k2");
        assertThat(memberEn.subject()).contains("Indezy support answered");
        assertThat(memberEn.html()).contains("Read the answer").contains("/support");

        Email visitorFr = composer.composeAnswer("v@example.com", "Question", "Ligne 1\nLigne 2", DocumentLanguage.FR, "k3");
        assertThat(visitorFr.subject()).contains("support d'Indezy");
        assertThat(visitorFr.html()).contains("Ligne 1<br>Ligne 2").contains("/contact");

        Email visitorEn = composer.composeAnswer("v@example.com", "Question", "Line 1\nLine 2", DocumentLanguage.EN, "k4");
        assertThat(visitorEn.subject()).contains("Indezy support answered");
        assertThat(visitorEn.html()).contains("Contact Indezy").contains("Line 1<br>Line 2");
    }
}
