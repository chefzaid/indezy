package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.enums.DocumentLanguage;

/** French and English text of the expense report PDF. */
enum ExpenseReportLabel {
    TITLE("Note de frais", "Expense report"),
    CONSULTANT("Consultant", "Consultant"),
    MISSION("Mission", "Assignment"),
    ALL_MISSIONS("Toutes les dépenses du mois", "All the month's expenses"),
    PERIOD("Période", "Period"),
    PERIOD_RANGE("du %s au %s", "from %s to %s"),
    NUMBER("N°", "No."),
    DATE("Date", "Date"),
    CATEGORY("Catégorie", "Category"),
    DETAIL("Détail", "Details"),
    NET("HT", "Excl. VAT"),
    VAT("TVA", "VAT"),
    AMOUNT("TTC", "Incl. VAT"),
    REBILLABLE("à refacturer", "to rebill"),
    EMPTY("Aucune dépense ce mois-ci.", "No expenses this month."),
    TOTAL_NET("Total HT", "Total excl. VAT"),
    TOTAL_VAT("Total TVA", "Total VAT"),
    TOTAL_AMOUNT("Total TTC", "Total incl. VAT"),
    OF_WHICH_REBILLABLE("dont à refacturer au client", "of which to rebill to the client"),
    OF_WHICH_MILEAGE("dont indemnités kilométriques", "of which mileage allowances"),
    RECEIPTS("Justificatifs joints : %s sur %s, à la suite, numérotés comme les dépenses.",
        "Receipts attached: %s of %s, after this page, numbered as the expenses."),
    RECEIPT("Justificatif n° %s · %s · %s · %s", "Receipt no. %s · %s · %s · %s"),
    RECEIPT_UNREADABLE("Ce justificatif n'a pas pu être joint à ce PDF : consultez-le dans Indezy.",
        "This receipt could not be attached to this PDF: see it in Indezy.");

    private final String french;
    private final String english;

    ExpenseReportLabel(String french, String english) {
        this.french = french;
        this.english = english;
    }

    String in(DocumentLanguage language) {
        return language == DocumentLanguage.EN ? english : french;
    }

    String format(DocumentLanguage language, Object... values) {
        return String.format(in(language), values);
    }
}
