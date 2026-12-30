package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.BlockStyle;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.enums.DocumentLanguage;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure text, party, placeholder, number, date, and style formatting helpers extracted from {@link BillingPage}.
 */
final class BillingPageFormatting {

    private BillingPageFormatting() {
    }

    static String sellerName(InvoiceSeller seller, DocumentLanguage language) {
        return seller.getName() + (seller.getLegalForm() != null && seller.getLegalForm().isIndividual() ?
            InvoiceLabel.INDIVIDUAL.in(language) : "");
    }

    static List<String> sellerLines(InvoiceSeller seller, DocumentLanguage language) {
        List<String> lines = new ArrayList<>(sellerAddressLines(seller));
        lines.addAll(sellerLegalLines(seller, language));
        return lines;
    }

    static List<String> sellerAddressLines(InvoiceSeller seller) {
        List<String> lines = new ArrayList<>();
        if (seller.getHeader() != null && !seller.getHeader().isBlank()) {
            lines.add(seller.getHeader().strip());
        }
        lines.addAll(splitLines(seller.getAddress()));
        return lines;
    }

    static List<String> sellerLegalLines(InvoiceSeller seller, DocumentLanguage language) {
        List<String> lines = new ArrayList<>();
        if (seller.getLegalForm() != null && seller.getLegalForm().isCompany()) {
            lines.add(seller.getShareCapital() == null ? seller.getLegalForm().name() :
                InvoiceLabel.CAPITAL.format(language, seller.getLegalForm().name(),
                    amount(BigDecimal.valueOf(seller.getShareCapital()), "EUR", language.locale())));
            if (seller.getRegistration() != null) {
                lines.add(seller.getRegistration());
            }
        }
        if (seller.getSiret() != null) {
            lines.add(InvoiceLabel.SIRET.format(language, seller.getSiret()));
        }
        if (seller.getVatNumber() != null && !Boolean.TRUE.equals(seller.getVatExempt())) {
            lines.add(InvoiceLabel.VAT_NUMBER.format(language, seller.getVatNumber()));
        }
        return lines;
    }

    static List<String> buyerLines(InvoiceBuyer buyer, DocumentLanguage language) {
        List<String> lines = new ArrayList<>(splitLines(buyer.getAddress()));
        if (buyer.getSiren() != null) {
            lines.add(InvoiceLabel.SIREN.format(language, buyer.getSiren()));
        }
        if (buyer.getVatNumber() != null) {
            lines.add(InvoiceLabel.VAT_NUMBER.format(language, buyer.getVatNumber()));
        }
        return lines;
    }

    static String placed(String zone, Map<String, String> fields, InvoiceSeller seller, DocumentLanguage language) {
        if (zone == null || !zone.contains("{{")) {
            return zone;
        }
        Map<String, String> values = new LinkedHashMap<>();
        values.put("document.title", fields.get("title"));
        values.put("document.number", fields.get("number"));
        values.put("document.issueDate", fields.get("issueDate"));
        values.put("document.dueDate", fields.get("dueDate"));
        values.put("document.validUntil", fields.get("validUntil"));
        values.put("seller.name", sellerName(seller, language));
        values.put("seller.siret", seller.getSiret());
        values.put("seller.vatNumber", seller.getVatNumber());
        String text = zone;
        for (Map.Entry<String, String> value : values.entrySet()) {
            text = text.replace("{{" + value.getKey() + "}}", value.getValue() == null ? "" : value.getValue());
        }
        return text;
    }

    static String accent(InvoiceSeller seller) {
        String color = seller.getAccentColor();
        return color != null && color.matches("#[0-9A-Fa-f]{6}") ? color : null;
    }

    static float sizeOf(BlockStyle style) {
        return switch (style.size()) {
            case SMALL -> BillingPage.SMALL;
            case NORMAL -> BillingPage.BODY;
            case LARGE -> 11;
        };
    }

    static List<String> splitLines(String text) {
        return text == null ? List.of() : text.lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
    }

    static String date(LocalDate date, Locale locale) {
        return date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale));
    }

    static String amount(BigDecimal amount, String currency, Locale locale) {
        NumberFormat format = NumberFormat.getCurrencyInstance(locale);
        format.setCurrency(Currency.getInstance(currency));
        return plainSpaces(format.format(amount));
    }

    static String number(BigDecimal value, Locale locale) {
        NumberFormat format = NumberFormat.getNumberInstance(locale);
        format.setMinimumFractionDigits(0);
        format.setMaximumFractionDigits(2);
        return plainSpaces(format.format(value));
    }

    /** The fonts draw no narrow no-break space: French groups digits with a plain one. */
    static String plainSpaces(String text) {
        return text.replace('\u202F', ' ').replace('\u00A0', ' ');
    }
}
