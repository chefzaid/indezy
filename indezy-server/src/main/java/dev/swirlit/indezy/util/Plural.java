package dev.swirlit.indezy.util;

import dev.swirlit.indezy.model.enums.DocumentLanguage;

/** A count with its noun in the document's language: the singular for one, and in French for none too ("0 jour"). */
public final class Plural {

    private Plural() {
    }

    /** {@code n} and its noun ("1 jour", "3 days"), or {@code n} alone where the noun is empty. */
    public static String count(DocumentLanguage language, long n, String frenchOne, String frenchMany, String englishOne, String englishMany) {
        boolean english = language == DocumentLanguage.EN;
        boolean one = english ? n == 1 : n == 0 || n == 1;
        String noun = english ? (one ? englishOne : englishMany) : (one ? frenchOne : frenchMany);
        return noun.isEmpty() ? Long.toString(n) : n + " " + noun;
    }

    public static String days(DocumentLanguage language, long n) {
        return count(language, n, "jour", "jours", "day", "days");
    }
}
