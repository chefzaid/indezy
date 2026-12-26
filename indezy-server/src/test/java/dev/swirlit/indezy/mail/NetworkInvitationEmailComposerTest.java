package dev.swirlit.indezy.mail;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** A contact invited to the network: who invites, in the inviter's language, the link to join and one never to be invited again. */
class NetworkInvitationEmailComposerTest {

    private final NetworkInvitationEmailComposer composer = new NetworkInvitationEmailComposer(
        new MailProperties("re_test", "Indezy <noreply@swirlit.dev>", "https://indezy.example/", "https://api.resend.test"));

    @Test
    void invitesInFrenchWithTheLinkToJoinAndToDecline() {
        Email email = composer.compose("lea@acme.fr", " Léa ", "Ada <Lovelace>", DocumentLanguage.FR, "tok123", "network-invitation-7");

        assertThat(email.to()).isEqualTo("lea@acme.fr");
        assertThat(email.subject()).isEqualTo("Ada <Lovelace> vous invite sur le réseau Indezy");
        assertThat(email.idempotencyKey()).isEqualTo("network-invitation-7");
        assertThat(email.text()).startsWith("Bonjour Léa,\n\nAda <Lovelace> vous invite à le ou la rejoindre")
            .contains("Voir l'invitation : https://indezy.example/network-invitation#tok123\n");
        // The inviter's name is text in the HTML.
        assertThat(email.html()).contains("Ada &lt;Lovelace&gt; vous invite").doesNotContain("<Lovelace>")
            .contains("<a href=\"https://indezy.example/network-invitation#tok123\">Voir l&#39;invitation</a>");
        // Declining in one click from the mail client, never invited again.
        assertThat(email.headers()).containsEntry("List-Unsubscribe", "<https://indezy.example/api/public/network-invitations/tok123/decline>")
            .containsEntry("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
    }

    @Test
    void invitesInEnglishWithoutAFirstName() {
        Email email = composer.compose("lea@acme.fr", null, "Ada", DocumentLanguage.EN, "tok123", "k");

        assertThat(email.subject()).isEqualTo("Ada invites you to the Indezy network");
        assertThat(email.text()).startsWith("Hello,\n\nAda invites you to join them")
            .contains("See the invitation: https://indezy.example/network-invitation#tok123\n")
            .endsWith("ask never to be invited to the network again.\n");

        assertThat(composer.compose("lea@acme.fr", "   ", "Ada", DocumentLanguage.FR, "tok123", "k2").text())
            .startsWith("Bonjour,\n\n");
        assertThat(composer.compose("lea@acme.fr", "Léa", "Ada", DocumentLanguage.EN, "tok123", "k3").text())
            .startsWith("Hello Léa,\n\n");
    }
}
