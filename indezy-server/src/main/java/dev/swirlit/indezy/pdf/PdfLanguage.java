package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.viewerpreferences.PDViewerPreferences;

/**
 * A document's language, so that a screen reader reads it in that language, and its title shown by the reader instead
 * of the file's name (PDF/UA, WCAG 3.1.1 and 2.4.2).
 */
final class PdfLanguage {

    private PdfLanguage() {
    }

    static void declare(PDDocument document, DocumentLanguage language) {
        document.getDocumentCatalog().setLanguage(language == DocumentLanguage.EN ? "en" : "fr");
        PDViewerPreferences preferences = document.getDocumentCatalog().getViewerPreferences();
        if (preferences == null) {
            preferences = new PDViewerPreferences(new org.apache.pdfbox.cos.COSDictionary());
            document.getDocumentCatalog().setViewerPreferences(preferences);
        }
        preferences.setDisplayDocTitle(true);
    }
}
