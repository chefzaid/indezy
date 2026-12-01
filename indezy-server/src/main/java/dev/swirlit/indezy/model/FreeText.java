package dev.swirlit.indezy.model;

/** How long a free text kept in a TEXT column may be: notes, descriptions, a journal entry. */
public final class FreeText {

    /** As long as an offer's description ({@code HtmlText.MAX_LENGTH}), which an opportunity imported from it takes. */
    public static final int MAX = 20_000;

    private FreeText() {
    }
}
