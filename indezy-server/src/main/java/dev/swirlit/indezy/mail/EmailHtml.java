package dev.swirlit.indezy.mail;

import dev.swirlit.indezy.model.enums.DocumentLanguage;

/**
 * An email's HTML as a whole document: its language declared, so that a screen reader reads it in that language (WCAG
 * 3.1.1), and its encoding. A body already a document is given its language the same way.
 */
public final class EmailHtml {

    private EmailHtml() {
    }

    /** The body as a document in {@code language}. */
    public static String document(String body, DocumentLanguage language) {
        String lang = language == DocumentLanguage.EN ? "en" : "fr";
        String head = "<!doctype html><html lang=\"" + lang + "\"><head><meta charset=\"utf-8\"></head>";
        if (body.startsWith("<!doctype html><html>")) {
            return head + body.substring("<!doctype html><html>".length());
        }
        return head + "<body>" + body + "</body></html>";
    }
}
