package dev.swirlit.indezy.model.enums;

/** VAT treatment applied to an invoice or quote, governing PDF legal mentions, Factur-X category codes and DES reporting. */
public enum VatTreatment {
    /** Standard French VAT (e.g. 20%, Factur-X category S). */
    STANDARD_FR,
    /** Franchise en base de TVA (art. 293 B du CGI, Factur-X category E / VATEX-FR-FRANCHISE). */
    VAT_EXEMPT_FRANCHISE,
    /** Intra-EU B2B reverse charge (art. 283-2 du CGI, 0% VAT, Factur-X category AE / VATEX-EU-AE, subject to DES). */
    EU_REVERSE_CHARGE,
    /** Non-EU export of services (art. 259-1 du CGI, 0% VAT, Factur-X category G / VATEX-EU-G). */
    NON_EU_EXPORT
}
