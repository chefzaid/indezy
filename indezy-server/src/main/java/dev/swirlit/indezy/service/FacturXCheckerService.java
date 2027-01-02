package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.media.MalwareScanner;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.w3c.dom.Document;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Stateless, memory-only Factur-X & French invoice compliance checker. Never writes to DB or disk and never logs
 * invoice contents; scans via ClamAV (fail-closed), enforces 5 MB / 20-page limits, and uses XXE-hardened XML parsing.
 */
@Service
@RequiredArgsConstructor
public class FacturXCheckerService {

    public static final int MAX_BYTES = 5 * 1024 * 1024;
    public static final int MAX_PAGES = 20;
    static final int MAX_XMP_BYTES = 2 * 1024 * 1024;
    static final int MAX_XML_BYTES = 10 * 1024 * 1024;

    private static final Map<String, String> NS = Map.of(
        "rsm", "urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100",
        "ram", "urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100",
        "udt", "urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100"
    );

    private final MalwareScanner malwareScanner;

    public record CheckItem(String code, String status, String detail) {
        @Override
        public String toString() {
            return "CheckItem[status=" + status + "]";
        }
    }

    public record ExtractedSummary(
        String invoiceNumber,
        String issueDate,
        String dueDate,
        String currency,
        String sellerName,
        String sellerId,
        String buyerName,
        String totalHt,
        String totalVat,
        String totalTtc) {
        @Override
        public String toString() {
            return "ExtractedSummary[currency=" + currency + "]";
        }
    }

    public record CheckReport(
        String overallStatus,
        boolean pdfA3,
        boolean hasFacturXml,
        String detectedProfile,
        int pageCount,
        ExtractedSummary extracted,
        List<CheckItem> checks) {
        public CheckReport {
            checks = List.copyOf(checks);
        }
    }

    public CheckReport check(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("Uploaded PDF is empty");
        }
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("PDF exceeds the 5 MB limit");
        }
        if (bytes.length < 5 || bytes[0] != '%' || bytes[1] != 'P' || bytes[2] != 'D' || bytes[3] != 'F' || bytes[4] != '-') {
            throw new IllegalArgumentException("File is not a valid PDF");
        }
        malwareScanner.scan(bytes).ifPresent(sig -> {
            throw new InvalidStateException(MalwareScanner.refusal(sig));
        });

        List<CheckItem> checks = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            int pages = doc.getNumberOfPages();
            if (pages == 0 || pages > MAX_PAGES) {
                throw new IllegalArgumentException("PDF must contain between 1 and " + MAX_PAGES + " pages");
            }

            // 1. PDF/A-3 XMP conformance check
            boolean pdfA3 = false;
            if (doc.getDocumentCatalog().getMetadata() != null) {
                try (InputStream xmpStream = doc.getDocumentCatalog().getMetadata().createInputStream()) {
                    String xmp = new String(readBounded(xmpStream, MAX_XMP_BYTES), StandardCharsets.UTF_8);
                    pdfA3 = xmp.contains("<pdfaid:part>3</pdfaid:part>") || xmp.contains("pdfaid:part=\"3\"");
                }
            }
            checks.add(new CheckItem("PDF_A3", pdfA3 ? "PASS" : "WARN",
                pdfA3 ? "PDF/A-3 XMP metadata present" : "Missing PDF/A-3 XMP conformance metadata"));

            // 2. Embedded factur-x.xml presence & XXE-hardened parsing
            byte[] xmlBytes = extractFacturXml(doc);
            boolean hasXml = xmlBytes.length > 0;
            String profile = null;
            ExtractedSummary extracted = null;

            if (!hasXml) {
                checks.add(new CheckItem("FACTURX_XML", "FAIL", "No embedded factur-x.xml or zugferd-invoice.xml found"));
            } else {
                checks.add(new CheckItem("FACTURX_XML", "PASS", "Embedded Factur-X XML found"));
                try {
                    Document xml = parseSecureXml(xmlBytes);
                    XPath xpath = createXPath();
                    String profileUrn = xp(xpath, xml, "//rsm:ExchangedDocumentContext/ram:GuidelineSpecifiedDocumentContextParameter/ram:ID");
                    profile = detectProfile(profileUrn);
                    checks.add(new CheckItem("XML_WELL_FORMED", "PASS", "Valid XML (" + profile + ")"));

                    String invNo = xp(xpath, xml, "//rsm:ExchangedDocument/ram:ID");
                    String issueDate = xp(xpath, xml, "//rsm:ExchangedDocument/ram:IssueDateTime/udt:DateTimeString");
                    String dueDate = xp(xpath, xml, "//ram:SpecifiedTradePaymentTerms/ram:DueDateDateTime/udt:DateTimeString");
                    String currency = xp(xpath, xml, "//ram:ApplicableHeaderTradeSettlement/ram:InvoiceCurrencyCode");
                    String sellerName = xp(xpath, xml, "//ram:SellerTradeParty/ram:Name");
                    String sellerId = firstNonBlank(
                        xp(xpath, xml, "//ram:SellerTradeParty/ram:SpecifiedLegalOrganization/ram:ID"),
                        xp(xpath, xml, "//ram:SellerTradeParty/ram:SpecifiedTaxRegistration/ram:ID"));
                    String buyerName = xp(xpath, xml, "//ram:BuyerTradeParty/ram:Name");
                    String ht = xp(xpath, xml, "//ram:SpecifiedTradeSettlementHeaderMonetarySummation/ram:TaxBasisTotalAmount");
                    String vat = (currency != null && currency.matches("[A-Z]{3}")) ? firstNonBlank(
                        xp(xpath, xml, "//ram:SpecifiedTradeSettlementHeaderMonetarySummation/ram:TaxTotalAmount[@currencyID='" + currency + "'][1]"),
                        xp(xpath, xml, "//ram:SpecifiedTradeSettlementHeaderMonetarySummation/ram:TaxTotalAmount[1]")) :
                        xp(xpath, xml, "//ram:SpecifiedTradeSettlementHeaderMonetarySummation/ram:TaxTotalAmount[1]");
                    String ttc = xp(xpath, xml, "//ram:SpecifiedTradeSettlementHeaderMonetarySummation/ram:GrandTotalAmount");

                    extracted = new ExtractedSummary(invNo, issueDate, dueDate, currency, sellerName, sellerId, buyerName, ht, vat, ttc);

                    boolean coreFields = notBlank(invNo) && notBlank(issueDate) && notBlank(sellerName) && notBlank(buyerName) && notBlank(ttc);
                    checks.add(new CheckItem("XML_CORE_FIELDS", coreFields ? "PASS" : "WARN",
                        coreFields ? "Invoice ID, issue date, seller, buyer and total present" : "Some core EN 16931 fields are missing"));

                    boolean mathOk = checkMath(ht, vat, ttc);
                    checks.add(new CheckItem("MATH_CONSISTENCY", mathOk ? "PASS" : "FAIL",
                        mathOk ? "HT + VAT = TTC verified" : "Mismatch between HT, VAT and TTC totals"));
                } catch (javax.xml.parsers.ParserConfigurationException | org.xml.sax.SAXException | java.io.IOException e) {
                    checks.add(new CheckItem("XML_WELL_FORMED", "FAIL", "Embedded XML could not be parsed safely"));
                }
            }

            // 3. Heuristic checks of mandatory French invoice text mentions
            String text = extractText(doc).toLowerCase(Locale.ROOT);
            boolean hasPenalties = text.contains("pénalité") || text.contains("penalite") || text.contains("l441-10") ||
                text.contains("retard de paiement") || text.contains("late payment");
            checks.add(new CheckItem("FR_LATE_PENALTIES", hasPenalties ? "PASS" : "WARN",
                hasPenalties ? "Late payment penalty clause detected" : "Late payment penalty mention (art. L441-10) not detected"));

            boolean hasIndemnity = text.contains("40") && (text.contains("recouvrement") || text.contains("indemnité") ||
                text.contains("indemnite") || text.contains("recovery") || text.contains("d441-5"));
            checks.add(new CheckItem("FR_RECOVERY_40", hasIndemnity ? "PASS" : "WARN",
                hasIndemnity ? "€40 recovery indemnity clause detected" : "€40 recovery indemnity mention not detected"));

            boolean hasVatClause = text.contains("tva") || text.contains("vat") || text.contains("293 b") ||
                text.contains("autoliquidation") || text.contains("283-2") || text.contains("259-1");
            checks.add(new CheckItem("FR_VAT_MENTION", hasVatClause ? "PASS" : "WARN",
                hasVatClause ? "VAT / exemption mention detected" : "No VAT rate or exemption mention detected"));

            boolean anyFail = checks.stream().anyMatch(c -> "FAIL".equals(c.status()));
            boolean anyWarn = checks.stream().anyMatch(c -> "WARN".equals(c.status()));
            String overall = anyFail ? "FAIL" : (anyWarn ? "WARN" : "PASS");

            return new CheckReport(overall, pdfA3, hasXml, profile, pages, extracted, checks);
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("Could not read PDF file: file appears corrupted or encrypted", e);
        }
    }

    private static byte[] extractFacturXml(PDDocument doc) throws java.io.IOException {
        PDDocumentNameDictionary names = doc.getDocumentCatalog().getNames();
        if (names == null || names.getEmbeddedFiles() == null) {
            return new byte[0];
        }
        byte[] preferred = extractFromTree(names.getEmbeddedFiles(), 0, true);
        return preferred.length > 0 ? preferred : extractFromTree(names.getEmbeddedFiles(), 0, false);
    }

    private static byte[] extractFromTree(org.apache.pdfbox.pdmodel.common.PDNameTreeNode<PDComplexFileSpecification> node, int depth,
                                          boolean preferredOnly)
        throws java.io.IOException {
        if (depth > 16) {
            return new byte[0];
        }
        Map<String, PDComplexFileSpecification> leafNames = node.getNames();
        if (leafNames != null) {
            for (var entry : leafNames.entrySet()) {
                PDComplexFileSpecification spec = entry.getValue();
                if (spec == null || spec.getEmbeddedFile() == null) {
                    continue;
                }
                if (matchesAttachmentName(entry.getKey(), preferredOnly) ||
                    matchesAttachmentName(spec.getFileUnicode(), preferredOnly) ||
                    matchesAttachmentName(spec.getFile(), preferredOnly)) {
                    try (InputStream xmlStream = spec.getEmbeddedFile().createInputStream()) {
                        return readBounded(xmlStream, MAX_XML_BYTES);
                    }
                }
            }
        }
        List<org.apache.pdfbox.pdmodel.common.PDNameTreeNode<PDComplexFileSpecification>> kids = node.getKids();
        if (kids != null) {
            for (var kid : kids) {
                byte[] found = extractFromTree(kid, depth + 1, preferredOnly);
                if (found.length > 0) {
                    return found;
                }
            }
        }
        return new byte[0];
    }

    static byte[] readBounded(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buf)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new IllegalArgumentException("Embedded PDF stream exceeds the maximum allowed size");
            }
            out.write(buf, 0, read);
        }
        return out.toByteArray();
    }

    private static boolean matchesAttachmentName(String rawName, boolean preferredOnly) {
        if (rawName == null || rawName.isBlank()) {
            return false;
        }
        String key = rawName.toLowerCase(Locale.ROOT);
        return preferredOnly ?
            (key.contains("factur-x.xml") || key.contains("zugferd") || key.contains("xrechnung")) :
            key.endsWith(".xml");
    }

    private static Document parseSecureXml(byte[] xmlBytes)
        throws javax.xml.parsers.ParserConfigurationException, org.xml.sax.SAXException, java.io.IOException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xmlBytes));
    }

    private static XPath createXPath() {
        XPath xpath = XPathFactory.newInstance().newXPath();
        xpath.setNamespaceContext(new NamespaceContext() {
            @Override
            public String getNamespaceURI(String prefix) {
                return NS.getOrDefault(prefix, XMLConstants.NULL_NS_URI);
            }

            @Override
            public String getPrefix(String namespaceUri) {
                return null;
            }

            @Override
            public Iterator<String> getPrefixes(String namespaceUri) {
                return null;
            }
        });
        return xpath;
    }

    private static String xp(XPath xpath, Document doc, String expr) {
        try {
            String val = (String) xpath.evaluate(expr, doc, XPathConstants.STRING);
            return val.isBlank() ? null : val.strip();
        } catch (javax.xml.xpath.XPathExpressionException e) {
            return null;
        }
    }

    private static String detectProfile(String urn) {
        if (urn == null) {
            return "UNKNOWN";
        }
        String lower = urn.toLowerCase(Locale.ROOT);
        if (lower.contains("extended")) {
            return "EXTENDED";
        }
        if (lower.contains("basicwl")) {
            return "BASIC WL";
        }
        if (lower.contains("basic")) {
            return "BASIC";
        }
        if (lower.contains("minimum")) {
            return "MINIMUM";
        }
        if (lower.contains("en16931") || lower.contains("comfort")) {
            return "EN 16931";
        }
        return urn;
    }

    private static boolean checkMath(String htStr, String vatStr, String ttcStr) {
        if (!notBlank(htStr) || !notBlank(ttcStr)) {
            return false;
        }
        try {
            BigDecimal ht = new BigDecimal(htStr);
            BigDecimal vat = notBlank(vatStr) ? new BigDecimal(vatStr) : BigDecimal.ZERO;
            BigDecimal ttc = new BigDecimal(ttcStr);
            return ht.add(vat).subtract(ttc).abs().compareTo(new BigDecimal("0.02")) <= 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static String extractText(PDDocument doc) {
        try {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setStartPage(1);
            stripper.setEndPage(Math.min(doc.getNumberOfPages(), MAX_PAGES));
            return stripper.getText(doc);
        } catch (java.io.IOException e) {
            return "";
        }
    }

    private static boolean notBlank(String s) {
        return s != null;
    }

    private static String firstNonBlank(String a, String b) {
        return notBlank(a) ? a : b;
    }
}
