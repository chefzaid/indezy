package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.enums.DocumentLanguage;

import java.text.NumberFormat;

/** French and English text of the invoice PDF, mandatory mentions included. */
enum InvoiceLabel {
    TITLE("Facture", "Invoice"),
    DRAFT("BROUILLON — ce document n'est pas une facture", "DRAFT — this document is not an invoice"),
    CREDIT_TITLE("Avoir", "Credit note"),
    DEPOSIT_TITLE("Facture d'acompte", "Deposit invoice"),
    CREDIT_DRAFT("BROUILLON — ce document n'est pas un avoir", "DRAFT — this document is not a credit note"),
    CREDITS("Avoir sur la facture N° %s du %s", "Credit note for invoice No. %s of %s"),
    QUOTE("Selon devis N° %s", "As per quote No. %s"),
    NUMBER("N° %s", "No. %s"),
    ISSUED("Date d'émission : %s", "Issue date: %s"),
    DUE("Échéance : %s", "Due date: %s"),
    PERIOD("Période : du %s au %s", "Period: %s to %s"),
    BILL_TO("Facturé à", "Bill to"),
    SIRET("SIRET : %s", "SIRET: %s"),
    SIREN("SIREN : %s", "SIREN: %s"),
    VAT_NUMBER("N° TVA intracommunautaire : %s", "VAT number: %s"),
    CAPITAL("%s au capital de %s", "%s with a share capital of %s"),
    COLUMN_DESCRIPTION("Désignation", "Description"),
    COLUMN_QUANTITY("Qté", "Qty"),
    COLUMN_PRICE("P.U. HT", "Unit price"),
    COLUMN_VAT("TVA", "VAT"),
    COLUMN_AMOUNT("Montant HT", "Amount"),
    TOTAL_EXCLUDING("Total HT", "Total excl. VAT"),
    TOTAL_VAT("TVA", "VAT"),
    TOTAL_VAT_RATE("TVA %s %% (sur %s)", "VAT %s%% (on %s)"),
    TOTAL("Total TTC", "Total incl. VAT"),
    TOTAL_EXEMPT("Net à payer", "Amount due"),
    VAT_EXEMPT("TVA non applicable, art. 293 B du CGI", "VAT not applicable, art. 293 B of the French General Tax Code"),
    VAT_REVERSE_CHARGE("Autoliquidation — Art. 283-2 du CGI (Directive UE 2006/112/CE)",
        "Reverse charge — Art. 283-2 of the French General Tax Code (EU Directive 2006/112/EC)"),
    VAT_EXPORT("TVA non applicable — Art. 259-1 du CGI (prestation hors UE)",
        "VAT not applicable — Art. 259-1 of the French General Tax Code (outside scope of French VAT)"),
    PAYMENT("Paiement à %s, au plus tard le %s, par virement.", "Payment within %s, by %s, by bank transfer."),
    PAYMENT_ON_RECEIPT("Paiement à réception, le %s, par virement.", "Payment on receipt, on %s, by bank transfer."),
    BANK("IBAN : %s", "IBAN: %s"),
    BIC("BIC : %s", "BIC: %s"),
    DISCOUNT("Pas d'escompte pour paiement anticipé.", "No discount for early payment."),
    PENALTIES("En cas de retard de paiement, des pénalités sont dues au taux d'intérêt appliqué par la Banque centrale européenne " +
        "à son opération de refinancement la plus récente, majoré de 10 points, ainsi qu'une indemnité forfaitaire pour frais " +
        "de recouvrement de 40 € (art. L441-10 du Code de commerce).",
        "Late payment incurs penalties at the European Central Bank's most recent refinancing rate plus 10 percentage points, " +
            "and a fixed recovery fee of €40 (art. L441-10 of the French Commercial Code)."),
    PENALTIES_RATE("En cas de retard de paiement, des pénalités sont dues au taux annuel de %s %%, ainsi qu'une indemnité " +
        "forfaitaire pour frais de recouvrement de 40 € (art. L441-10 du Code de commerce).",
        "Late payment incurs penalties at an annual rate of %s%% and a fixed recovery fee of €40 " +
            "(art. L441-10 of the French Commercial Code)."),
    EXCHANGE_RATE("Taux de change à la date d'émission : 1 %s = %s €.", "Exchange rate at the issue date: 1 %s = €%s."),
    IN_EUROS("Contre-valeur en euros : %s HT, TVA %s, %s TTC.", "Equivalent in euros: %s excluding VAT, VAT %s, %s including VAT."),
    IN_EUROS_EXEMPT("Contre-valeur en euros : %s.", "Equivalent in euros: %s."),
    NOTES("Notes", "Notes"),
    INDIVIDUAL(" EI", " EI");

    private final String french;
    private final String english;

    InvoiceLabel(String french, String english) {
        this.french = french;
        this.english = english;
    }

    String in(DocumentLanguage language) {
        return language == DocumentLanguage.EN ? english : french;
    }

    String format(DocumentLanguage language, Object... values) {
        return String.format(language.locale(), in(language), values);
    }

    /** The late-payment mention: the rate the seller's terms state, or the statutory rate without a figure. */
    static String penalties(DocumentLanguage language, Double rate) {
        if (rate == null) {
            return PENALTIES.in(language);
        }
        NumberFormat percent = NumberFormat.getNumberInstance(language.locale());
        percent.setMaximumFractionDigits(2);
        return PENALTIES_RATE.format(language, percent.format(rate));
    }
}
