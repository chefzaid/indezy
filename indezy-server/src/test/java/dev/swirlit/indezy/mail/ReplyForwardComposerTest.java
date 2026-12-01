package dev.swirlit.indezy.mail;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** A contact's answer forwarded to the member: in the member's language, its text escaped and capped, replies to the contact. */
class ReplyForwardComposerTest {

    private final ReplyForwardComposer composer = new ReplyForwardComposer();

    @Test
    void forwardsTheAnswerInFrenchRepliesGoingToTheContact() {
        Email email = composer.compose(new ReplyForwardComposer.Answer("ada@example.com", "Léa <Martin>", "lea@acme.fr",
            "  Re: Mission Kafka  ", "Bonjour,\n<b>OK</b> pour jeudi & vendredi.", DocumentLanguage.FR, "reply-forward-42"));

        assertThat(email.to()).isEqualTo("ada@example.com");
        assertThat(email.subject()).isEqualTo("Re: Mission Kafka");
        assertThat(email.senderName()).isEqualTo("Léa <Martin>");
        assertThat(email.replyTo()).isEqualTo("lea@acme.fr");
        assertThat(email.idempotencyKey()).isEqualTo("reply-forward-42");
        assertThat(email.attachments()).isEmpty();
        assertThat(email.text()).startsWith("Léa <Martin> a répondu à votre e-mail envoyé depuis Indezy")
            .endsWith("\n\nBonjour,\n<b>OK</b> pour jeudi & vendredi.");
        // The contact's words are text, never markup.
        assertThat(email.html()).contains("Léa &lt;Martin&gt; a répondu").contains("&lt;b&gt;OK&lt;/b&gt; pour jeudi &amp; vendredi.")
            .doesNotContain("<b>");
    }

    @Test
    void namesTheContactWhenTheAnswerHasNoSubjectAndCapsALongAnswer() {
        String longText = "a".repeat(20_001);
        Email email = composer.compose(new ReplyForwardComposer.Answer("ada@example.com", "Lea Martin", "lea@acme.fr", " ", longText,
            DocumentLanguage.EN, "reply-forward-43"));

        assertThat(email.subject()).isEqualTo("An answer from Lea Martin");
        assertThat(email.text()).startsWith("Lea Martin answered your email sent from Indezy").endsWith("a".repeat(20_000) + "…");
        assertThat(composer.compose(new ReplyForwardComposer.Answer("ada@example.com", "Gmail", "x@y.fr", null, null, DocumentLanguage.FR,
            "inbox-forward-1"))).satisfies(empty -> {
                assertThat(empty.subject()).isEqualTo("Une réponse de Gmail");
                assertThat(empty.text()).endsWith("lui écrire.\n\n");
            });
        // Its key alone in logs, never the contact's words.
        assertThat(new ReplyForwardComposer.Answer("a", "b", "c", "d", "secret", DocumentLanguage.FR, "k")).hasToString("Answer[k]");
    }
}
