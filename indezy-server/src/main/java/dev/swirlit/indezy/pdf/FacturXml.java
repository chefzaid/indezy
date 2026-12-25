package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.VatTreatment;
import dev.swirlit.indezy.service.InvoiceTotals;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Cross Industry Invoice (UN/CEFACT D16B) an issued invoice or credit note carries in its Factur-X PDF, at the
 * EN 16931 profile (see docs/features.md#factur-x): the seller and the buyer as frozen at issue, the lines, the VAT
 * breakdown per rate (exempt as {@code E} with the franchise reason), the totals, the due date and the IBAN. Amounts
 * are the ones the PDF prints, computed by {@link InvoiceTotals}; a credit note's are positive with type code 381.
 */
final class FacturXml {

    static final String FILE_NAME = "factur-x.xml";
    static final String PROFILE = "urn:cen.eu:en16931:2017";
    static final String FRANCHISE_CODE = "VATEX-FR-FRANCHISE";
    static final String REVERSE_CHARGE_CODE = "VATEX-EU-AE";
    static final String EXPORT_CODE = "VATEX-EU-G";

    private static final DateTimeFormatter DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final Pattern POSTCODE_FIVE = Pattern.compile("^(\\d{5})\\s++(.+)$");
    private static final Pattern POSTCODE_FOUR = Pattern.compile("^(?:(?:CH|BE|LU|AT|DK|NO|B|L)-)?(\\d{4})\\s++(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern POSTCODE_NL = Pattern.compile("^(\\d{4}\\s?[A-Z]{2})\\s++(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern POSTCODE_UK_FIRST = Pattern.compile("^([A-Z]{1,2}\\d[A-Z\\d]?\\s*\\d[A-Z]{2})\\s++(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern POSTCODE_UK_LAST = Pattern.compile("[,\\s]([A-Z]{1,2}\\d[A-Z\\d]?\\s?\\d[A-Z]{2})$", Pattern.CASE_INSENSITIVE);
    private static final Pattern POSTCODE_UK_ANY = Pattern.compile("\\b[A-Z]{1,2}\\d[A-Z\\d]?\\s*\\d[A-Z]{2}\\b", Pattern.CASE_INSENSITIVE);
    private static final Map<String, String> COUNTRY_NAMES = Map.ofEntries(
        Map.entry("france", "FR"),
        Map.entry("switzerland", "CH"), Map.entry("suisse", "CH"), Map.entry("schweiz", "CH"),
        Map.entry("belgium", "BE"), Map.entry("belgique", "BE"), Map.entry("belgie", "BE"),
        Map.entry("luxembourg", "LU"),
        Map.entry("united kingdom", "GB"), Map.entry("royaume-uni", "GB"), Map.entry("uk", "GB"), Map.entry("england", "GB"),
        Map.entry("germany", "DE"), Map.entry("allemagne", "DE"), Map.entry("deutschland", "DE"),
        Map.entry("spain", "ES"), Map.entry("espagne", "ES"), Map.entry("espana", "ES"),
        Map.entry("italy", "IT"), Map.entry("italie", "IT"), Map.entry("italia", "IT"),
        Map.entry("netherlands", "NL"), Map.entry("pays-bas", "NL"), Map.entry("nederland", "NL"),
        Map.entry("ireland", "IE"), Map.entry("irlande", "IE"),
        Map.entry("united states", "US"), Map.entry("usa", "US"), Map.entry("etats-unis", "US"), Map.entry("états-unis", "US"),
        Map.entry("canada", "CA"),
        Map.entry("portugal", "PT"),
        Map.entry("austria", "AT"), Map.entry("autriche", "AT"));

    private final StringBuilder xml = new StringBuilder();

    private FacturXml() {
    }

    static byte[] of(Invoice invoice, InvoiceSeller seller, InvoiceBuyer buyer) {
        return new FacturXml().write(invoice, seller, buyer).xml.toString().getBytes(StandardCharsets.UTF_8);
    }

    private FacturXml write(Invoice invoice, InvoiceSeller seller, InvoiceBuyer buyer) {
        boolean exempt = Boolean.TRUE.equals(seller.getVatExempt());
        boolean english = invoice.getLanguage() == DocumentLanguage.EN;
        InvoiceTotals totals = InvoiceTotals.of(invoice.getLines());
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            .append("<rsm:CrossIndustryInvoice xmlns:rsm=\"urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100\"")
            .append(" xmlns:qdt=\"urn:un:unece:uncefact:data:standard:QualifiedDataType:100\"")
            .append(" xmlns:ram=\"urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100\"")
            .append(" xmlns:udt=\"urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100\">\n");
        open("rsm:ExchangedDocumentContext").open("ram:GuidelineSpecifiedDocumentContextParameter").text("ram:ID", PROFILE)
            .close("ram:GuidelineSpecifiedDocumentContextParameter").close("rsm:ExchangedDocumentContext");

        open("rsm:ExchangedDocument").text("ram:ID", invoice.getNumber()).text("ram:TypeCode", invoice.isCreditNote() ? "381" : invoice.isDeposit() ? "386" : "380");
        date("ram:IssueDateTime", "udt", invoice.getIssueDate());
        if (invoice.getNotes() != null) {
            open("ram:IncludedNote").text("ram:Content", invoice.getNotes()).close("ram:IncludedNote");
        }
        close("rsm:ExchangedDocument");

        open("rsm:SupplyChainTradeTransaction");
        int number = 0;
        for (InvoiceLine line : invoice.getLines()) {
            line(++number, invoice, line, exempt);
        }
        open("ram:ApplicableHeaderTradeAgreement");
        // A seller under the VAT franchise has no VAT number: its SIREN is its tax registration (BT-32, rule BR-E-02).
        String taxRegistration = exempt && seller.getVatNumber() == null && seller.getSiret() != null && seller.getSiret().length() >= 9 ?
            seller.getSiret().substring(0, 9) : null;
        party("ram:SellerTradeParty", seller.getName(), seller.getSiret(), seller.getAddress(), seller.getVatNumber(), taxRegistration, "FR");
        party("ram:BuyerTradeParty", buyer.getName(), buyer.getSiren(), buyer.getAddress(), buyer.getVatNumber(), null,
            countryOf(buyer.getVatNumber(), buyer.getAddress()));
        if (invoice.getPurchaseOrderNumber() != null && !invoice.getPurchaseOrderNumber().isBlank()) {
            open("ram:BuyerOrderReferencedDocument").text("ram:IssuerAssignedID", invoice.getPurchaseOrderNumber().strip())
                .close("ram:BuyerOrderReferencedDocument");
        }
        if (invoice.getQuoteNumber() != null && !invoice.getQuoteNumber().isBlank()) {
            open("ram:ContractReferencedDocument").text("ram:IssuerAssignedID", invoice.getQuoteNumber().strip())
                .close("ram:ContractReferencedDocument");
        }
        close("ram:ApplicableHeaderTradeAgreement");
        xml.append("<ram:ApplicableHeaderTradeDelivery/>\n");

        // In another currency, the VAT is also accounted in euros (BT-6, BT-111, rule BR-53).
        InvoiceTotals euros = invoice.getCurrency() == InvoiceCurrency.EUR ? null : InvoiceTotals.inEuros(invoice);
        open("ram:ApplicableHeaderTradeSettlement");
        if (euros != null) {
            text("ram:TaxCurrencyCode", "EUR");
        }
        text("ram:InvoiceCurrencyCode", invoice.getCurrency().name());
        if (seller.getIban() != null && !invoice.isCreditNote()) {
            // 58: SEPA credit transfer.
            open("ram:SpecifiedTradeSettlementPaymentMeans").text("ram:TypeCode", "58")
                .open("ram:PayeePartyCreditorFinancialAccount").text("ram:IBANID", seller.getIban()).close("ram:PayeePartyCreditorFinancialAccount");
            if (seller.getBic() != null) {
                open("ram:PayeeSpecifiedCreditorFinancialInstitution").text("ram:BICID", seller.getBic())
                    .close("ram:PayeeSpecifiedCreditorFinancialInstitution");
            }
            close("ram:SpecifiedTradeSettlementPaymentMeans");
        }
        for (Map.Entry<BigDecimal, BigDecimal[]> rate : byRate(invoice.getLines()).entrySet()) {
            tax(rate.getKey(), rate.getValue()[0], rate.getValue()[1], exempt, invoice.getVatTreatment());
        }
        if (invoice.getPeriodStart() != null && invoice.getPeriodEnd() != null) {
            open("ram:BillingSpecifiedPeriod");
            date("ram:StartDateTime", "udt", invoice.getPeriodStart());
            date("ram:EndDateTime", "udt", invoice.getPeriodEnd());
            close("ram:BillingSpecifiedPeriod");
        }
        open("ram:SpecifiedTradePaymentTerms").text("ram:Description", terms(invoice, english));
        if (invoice.getDueDate() != null) {
            date("ram:DueDateDateTime", "udt", invoice.getDueDate());
        }
        close("ram:SpecifiedTradePaymentTerms");
        open("ram:SpecifiedTradeSettlementHeaderMonetarySummation")
            .text("ram:LineTotalAmount", amount(totals.excludingVat()))
            .text("ram:TaxBasisTotalAmount", amount(totals.excludingVat()));
        xml.append("<ram:TaxTotalAmount currencyID=\"").append(invoice.getCurrency().name()).append("\">").append(amount(totals.vat()))
            .append("</ram:TaxTotalAmount>\n");
        if (euros != null) {
            xml.append("<ram:TaxTotalAmount currencyID=\"EUR\">").append(amount(euros.vat())).append("</ram:TaxTotalAmount>\n");
        }
        text("ram:GrandTotalAmount", amount(totals.total())).text("ram:DuePayableAmount", amount(totals.total()))
            .close("ram:SpecifiedTradeSettlementHeaderMonetarySummation");
        if (invoice.isCreditNote() && invoice.getCreditedNumber() != null) {
            open("ram:InvoiceReferencedDocument").text("ram:IssuerAssignedID", invoice.getCreditedNumber());
            if (invoice.getCreditedIssueDate() != null) {
                date("ram:FormattedIssueDateTime", "qdt", invoice.getCreditedIssueDate());
            }
            close("ram:InvoiceReferencedDocument");
        }
        close("ram:ApplicableHeaderTradeSettlement").close("rsm:SupplyChainTradeTransaction");
        xml.append("</rsm:CrossIndustryInvoice>\n");
        return this;
    }

    private void line(int number, Invoice invoice, InvoiceLine line, boolean exempt) {
        open("ram:IncludedSupplyChainTradeLineItem")
            .open("ram:AssociatedDocumentLineDocument").text("ram:LineID", String.valueOf(number)).close("ram:AssociatedDocumentLineDocument")
            .open("ram:SpecifiedTradeProduct").text("ram:Name", line.getDescription()).close("ram:SpecifiedTradeProduct")
            .open("ram:SpecifiedLineTradeAgreement").open("ram:NetPriceProductTradePrice")
            .text("ram:ChargeAmount", amount(line.getUnitPrice())).close("ram:NetPriceProductTradePrice").close("ram:SpecifiedLineTradeAgreement")
            .open("ram:SpecifiedLineTradeDelivery");
        xml.append("<ram:BilledQuantity unitCode=\"").append(escape(unitCode(invoice, line))).append("\">")
            .append(line.getQuantity().stripTrailingZeros().toPlainString())
            .append("</ram:BilledQuantity>\n");
        close("ram:SpecifiedLineTradeDelivery").open("ram:SpecifiedLineTradeSettlement").open("ram:ApplicableTradeTax")
            .text("ram:TypeCode", "VAT").text("ram:CategoryCode", category(line.getVatRate(), exempt, invoice.getVatTreatment()))
            .text("ram:RateApplicablePercent", amount(line.getVatRate())).close("ram:ApplicableTradeTax")
            .open("ram:SpecifiedTradeSettlementLineMonetarySummation").text("ram:LineTotalAmount", amount(InvoiceTotals.lineAmount(line)))
            .close("ram:SpecifiedTradeSettlementLineMonetarySummation").close("ram:SpecifiedLineTradeSettlement")
            .close("ram:IncludedSupplyChainTradeLineItem");
    }

    /** UN/ECE Recommendation 20 unit code: explicit line unit, else C62 for deposits/expenses/quotes and DAY for daily lines. */
    static String unitCode(Invoice invoice, InvoiceLine line) {
        if (line.getUnitCode() != null && !line.getUnitCode().isBlank()) {
            return line.getUnitCode().strip().toUpperCase(java.util.Locale.ROOT);
        }
        if (invoice.isDeposit() || invoice.getQuoteId() != null) {
            return "C62";
        }
        String desc = line.getDescription() == null ? "" : line.getDescription().strip().toLowerCase(java.util.Locale.ROOT);
        if (desc.startsWith("frais ") || desc.startsWith("expense") || desc.startsWith("acompte") || desc.startsWith("deposit")) {
            return "C62";
        }
        return "DAY";
    }

    /** A party: its name, legal identifier (SIRET or SIREN, scheme 0002), address, VAT number or tax registration. */
    private void party(String element, String name, String legalId, String address, String vatNumber, String taxRegistration, String countryId) {
        open(element).text("ram:Name", name == null ? "" : name);
        if (legalId != null) {
            open("ram:SpecifiedLegalOrganization");
            xml.append("<ram:ID schemeID=\"0002\">").append(escape(legalId)).append("</ram:ID>\n");
            close("ram:SpecifiedLegalOrganization");
        }
        address(address, countryId);
        if (vatNumber != null) {
            open("ram:SpecifiedTaxRegistration");
            xml.append("<ram:ID schemeID=\"VA\">").append(escape(vatNumber)).append("</ram:ID>\n");
            close("ram:SpecifiedTaxRegistration");
        }
        if (taxRegistration != null) {
            open("ram:SpecifiedTaxRegistration");
            xml.append("<ram:ID schemeID=\"FC\">").append(escape(taxRegistration)).append("</ram:ID>\n");
            close("ram:SpecifiedTaxRegistration");
        }
        close(element);
    }

    /** The typed address split as well as it can be: supports FR 5-digit, CH/BE/LU 4-digit, NL and UK postcodes. */
    private void address(String address, String countryId) {
        List<String> rawLines = address == null ? List.of() : Arrays.stream(address.split("\\R")).map(String::strip)
            .filter(line -> !line.isEmpty()).toList();
        List<String> lines = rawLines;
        if (lines.size() > 1 && COUNTRY_NAMES.containsKey(lines.get(lines.size() - 1).toLowerCase(java.util.Locale.ROOT))) {
            lines = lines.subList(0, lines.size() - 1);
        }
        open("ram:PostalTradeAddress");
        String city = lines.isEmpty() ? "" : lines.get(lines.size() - 1);
        String postcode = null;
        Matcher five = POSTCODE_FIVE.matcher(city);
        Matcher nl = POSTCODE_NL.matcher(city);
        Matcher four = POSTCODE_FOUR.matcher(city);
        Matcher ukFirst = POSTCODE_UK_FIRST.matcher(city);
        Matcher ukLast = POSTCODE_UK_LAST.matcher(city);
        if (five.matches()) {
            postcode = five.group(1);
            city = five.group(2);
        } else if (nl.matches()) {
            postcode = nl.group(1).toUpperCase(java.util.Locale.ROOT);
            city = nl.group(2);
        } else if (four.matches()) {
            postcode = four.group(1);
            city = four.group(2);
        } else if (ukFirst.matches()) {
            postcode = ukFirst.group(1).toUpperCase(java.util.Locale.ROOT);
            city = ukFirst.group(2);
        } else if (ukLast.find() && ukLast.start() > 0) {
            String before = dev.swirlit.indezy.util.TextEdges.stripEnd(city.substring(0, ukLast.start()), " ,\t");
            if (!before.isEmpty()) {
                city = before;
                postcode = ukLast.group(1).toUpperCase(java.util.Locale.ROOT);
            }
        }
        if (postcode != null) {
            text("ram:PostcodeCode", postcode);
        }
        if (lines.size() > 1) {
            text("ram:LineOne", String.join(", ", lines.subList(0, lines.size() - 1)));
        }
        text("ram:CityName", city).text("ram:CountryID", countryId).close("ram:PostalTradeAddress");
    }

    /** Infers the ISO 3166-1 alpha-2 country code from an EU/international VAT number prefix or buyer address, falling back to FR. */
    static String countryOf(String vatNumber) {
        return countryOf(vatNumber, null);
    }

    static String countryOf(String vatNumber, String address) {
        if (vatNumber != null) {
            String trimmed = vatNumber.strip().toUpperCase(java.util.Locale.ROOT);
            if (trimmed.startsWith("CHE")) {
                return "CH";
            }
            if (trimmed.length() >= 2 && Character.isLetter(trimmed.charAt(0)) && Character.isLetter(trimmed.charAt(1))) {
                String prefix = trimmed.substring(0, 2);
                return "EL".equals(prefix) ? "GR" : prefix;
            }
        }
        if (address != null && !address.isBlank()) {
            List<String> lines = Arrays.stream(address.split("\\R")).map(String::strip).filter(line -> !line.isEmpty()).toList();
            for (int i = lines.size() - 1; i >= 0; i--) {
                String lower = lines.get(i).toLowerCase(java.util.Locale.ROOT);
                String direct = COUNTRY_NAMES.get(lower);
                if (direct != null) {
                    return direct;
                }
                for (Map.Entry<String, String> entry : COUNTRY_NAMES.entrySet()) {
                    if (lower.endsWith(", " + entry.getKey()) || lower.endsWith(" " + entry.getKey())) {
                        return entry.getValue();
                    }
                }
            }
            String upper = address.toUpperCase(java.util.Locale.ROOT);
            if (upper.contains("CH-")) {
                return "CH";
            }
            if (upper.contains("LU-") || upper.matches("(?s).*\\bL-\\d{4}\\b.*")) {
                return "LU";
            }
            if (upper.contains("BE-") || upper.matches("(?s).*\\bB-\\d{4}\\b.*")) {
                return "BE";
            }
            if (POSTCODE_UK_ANY.matcher(upper).find()) {
                return "GB";
            }
        }
        return "FR";
    }

    /** One rate of the VAT breakdown: its basis and amount; handles franchise (E), EU reverse charge (AE) and export (G). */
    private void tax(BigDecimal rate, BigDecimal basis, BigDecimal vat, boolean exempt, VatTreatment treatment) {
        open("ram:ApplicableTradeTax").text("ram:CalculatedAmount", amount(vat)).text("ram:TypeCode", "VAT");
        boolean zero = rate.signum() == 0;
        String cat = category(rate, exempt, treatment);
        if (zero) {
            if ("AE".equals(cat)) {
                text("ram:ExemptionReason", "Autoliquidation — Art. 283-2 du CGI");
            } else if ("G".equals(cat)) {
                text("ram:ExemptionReason", "TVA non applicable — Art. 259-1 du CGI");
            } else {
                text("ram:ExemptionReason", exempt ? "TVA non applicable, art. 293 B du CGI" : "Exonération de TVA");
            }
        }
        text("ram:BasisAmount", amount(basis)).text("ram:CategoryCode", cat);
        if (zero) {
            if ("AE".equals(cat)) {
                text("ram:ExemptionReasonCode", REVERSE_CHARGE_CODE);
            } else if ("G".equals(cat)) {
                text("ram:ExemptionReasonCode", EXPORT_CODE);
            } else if (exempt) {
                text("ram:ExemptionReasonCode", FRANCHISE_CODE);
            }
        }
        text("ram:RateApplicablePercent", amount(rate)).close("ram:ApplicableTradeTax");
    }

    /** Per rate, its lines' amounts and their VAT, each line's VAT rounded as the totals round it. */
    private static Map<BigDecimal, BigDecimal[]> byRate(List<InvoiceLine> lines) {
        Map<BigDecimal, BigDecimal[]> rates = new TreeMap<>();
        for (InvoiceLine line : lines) {
            BigDecimal amount = InvoiceTotals.lineAmount(line);
            BigDecimal vat = InvoiceTotals.of(List.of(line)).vat();
            rates.merge(line.getVatRate().setScale(2, RoundingMode.HALF_UP), new BigDecimal[] {amount, vat},
                (a, b) -> new BigDecimal[] {a[0].add(b[0]), a[1].add(b[1])});
        }
        return rates;
    }

    private static String category(BigDecimal rate, boolean exempt, VatTreatment treatment) {
        if (treatment == VatTreatment.EU_REVERSE_CHARGE && rate.signum() == 0) {
            return "AE";
        }
        if (treatment == VatTreatment.NON_EU_EXPORT && rate.signum() == 0) {
            return "G";
        }
        return rate.signum() == 0 || exempt ? "E" : "S";
    }

    private static String terms(Invoice invoice, boolean english) {
        if (invoice.isCreditNote()) {
            return english ? "Credit note: deducted from what is owed, or refunded" : "Avoir : à déduire de ce qui est dû, ou remboursé";
        }
        return english ? "Payment by bank transfer by the due date" : "Paiement par virement à l'échéance";
    }

    private FacturXml date(String element, String prefix, LocalDate date) {
        open(element);
        xml.append('<').append(prefix).append(":DateTimeString format=\"102\">").append(date.format(DATE)).append("</").append(prefix)
            .append(":DateTimeString>\n");
        return close(element);
    }

    private FacturXml open(String element) {
        xml.append('<').append(element).append(">\n");
        return this;
    }

    private FacturXml close(String element) {
        xml.append("</").append(element).append(">\n");
        return this;
    }

    private FacturXml text(String element, String value) {
        xml.append('<').append(element).append('>').append(escape(value)).append("</").append(element).append(">\n");
        return this;
    }

    private static String amount(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** XML text: the five reserved characters escaped, and the control characters XML 1.0 forbids dropped. */
    static String escape(String value) {
        StringBuilder escaped = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            switch (c) {
                case '&' -> escaped.append("&amp;");
                case '<' -> escaped.append("&lt;");
                case '>' -> escaped.append("&gt;");
                case '"' -> escaped.append("&quot;");
                case '\'' -> escaped.append("&apos;");
                default -> {
                    if (c >= 0x20 || c == '\n' || c == '\r' || c == '\t') {
                        escaped.append(c);
                    }
                }
            }
        }
        return escaped.toString();
    }
}
