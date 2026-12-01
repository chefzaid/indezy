package dev.swirlit.indezy.mail;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The address confirmation and the password reset: what each is for, its link's secret after '#', and how to ignore it. */
class AccountEmailComposerTest {

    private final AccountEmailComposer composer = new AccountEmailComposer(
        new MailProperties("re_test", "Indezy <noreply@swirlit.dev>", "https://indezy.example/", "https://api.resend.test"));

    @Test
    void confirmsTheAddressOfAnAccountJustRegistered() {
        Email french = composer.verification("camille@example.test", " Camille ", "abcdefghijklmnop+/=", DocumentLanguage.FR);
        assertThat(french.to()).isEqualTo("camille@example.test");
        assertThat(french.subject()).isEqualTo("Confirmez votre e-mail pour Indezy");
        // The secret after '#', encoded: it reaches neither access logs nor Referer headers.
        assertThat(french.text()).startsWith("Bonjour Camille,").contains("\nhttps://indezy.example/verify-email#abcdefghijklmnop%2B%2F%3D\n")
            .endsWith("rien ne sera ouvert.");
        assertThat(french.html()).contains("href=\"https://indezy.example/verify-email#abcdefghijklmnop%2B%2F%3D\"").contains("Confirmer mon e-mail");
        // A key from the secret's first characters, so a retried send goes once.
        assertThat(french.idempotencyKey()).isEqualTo("account-verify-abcdefghijkl");
        assertThat(french.senderName()).isNull();
        assertThat(french.replyTo()).isNull();

        Email english = composer.verification("camille@example.test", null, "short", DocumentLanguage.EN);
        assertThat(english.subject()).isEqualTo("Confirm your email for Indezy");
        assertThat(english.text()).startsWith("Hello,\n\nConfirm this address");
        assertThat(english.idempotencyKey()).isEqualTo("account-verify-short");
    }

    @Test
    void setsANewPasswordWithinTheHour() {
        Email english = composer.reset("camille@example.test", "Camille <b>", "token-123456789", DocumentLanguage.EN);
        assertThat(english.subject()).isEqualTo("Reset your Indezy password");
        assertThat(english.text()).startsWith("Hello Camille <b>,").contains("https://indezy.example/reset-password#token-123456789")
            .contains("the link works for an hour").endsWith("your password stays as it is.");
        // The name is text in the HTML.
        assertThat(english.html()).contains("Hello Camille &lt;b&gt;,").doesNotContain("<b>");
        assertThat(english.idempotencyKey()).isEqualTo("account-reset-token-123456");

        Email french = composer.reset("camille@example.test", "", "token-123456789", DocumentLanguage.FR);
        assertThat(french.subject()).isEqualTo("Réinitialisez votre mot de passe Indezy");
        assertThat(french.text()).startsWith("Bonjour,\n\nChoisissez un nouveau mot de passe");
    }
}
