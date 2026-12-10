package dev.swirlit.indezy.mail;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.springframework.stereotype.Component;

import java.util.Map;

import static dev.swirlit.indezy.mail.SavedSearchEmailComposer.escape;

/**
 * Tells a member that support answered their request, with a link to read it in the app, the answer itself staying there;
 * gives a visitor, who has no account, the answer itself, with a link to the Contact page to write again.
 */
@Component
public class SupportAnswerEmailComposer {

    private final MailProperties properties;

    public SupportAnswerEmailComposer(MailProperties properties) {
        this.properties = properties;
    }

    public Email compose(String to, String subject, DocumentLanguage language, String key) {
        boolean english = language == DocumentLanguage.EN;
        String link = properties.appUrl() + "/support";
        String title = english ? "Indezy support answered your request" : "Le support d'Indezy a répondu à votre demande";
        String line = english ? "Your request \"" + subject + "\" has an answer. Read it in the app:" :
            "Votre demande « " + subject + " » a une réponse. Lisez-la dans l'application :";
        String action = english ? "Read the answer" : "Lire la réponse";
        String html = "<p>" + escape(line) + "</p><p><a href=\"" + escape(link) + "\">" + escape(action) + "</a></p>";
        return new Email(to, title, EmailHtml.document(html, language), line + "\n" + link + "\n", Map.of(), key);
    }

    /** A visitor's answer: the answer itself, and the Contact page to write again. */
    public Email composeAnswer(String to, String subject, String answer, DocumentLanguage language, String key) {
        boolean english = language == DocumentLanguage.EN;
        String link = properties.appUrl() + "/contact";
        String title = english ? "Indezy support answered your request" : "Le support d'Indezy a répondu à votre demande";
        String line = english ? "Your request \"" + subject + "\" has an answer:" : "Votre demande « " + subject + " » a une réponse :";
        String again = english ? "To write to us again, use the Contact page:" : "Pour nous écrire de nouveau, passez par la page Contact :";
        String action = english ? "Contact Indezy" : "Contacter Indezy";
        String html = "<p>" + escape(line) + "</p><blockquote style=\"margin:0 0 16px;padding-left:12px;border-left:3px solid #ccc\">" +
            escape(answer).replace("\n", "<br>") + "</blockquote><p>" + escape(again) + " <a href=\"" + escape(link) + "\">" + escape(action) +
            "</a></p>";
        return new Email(to, title, EmailHtml.document(html, language), line + "\n\n" + answer + "\n\n" + again + "\n" + link + "\n", Map.of(), key);
    }
}
