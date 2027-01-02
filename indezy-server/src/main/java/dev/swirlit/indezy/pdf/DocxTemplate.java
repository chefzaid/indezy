package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.enums.LogoSize;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * A Word template the freelancer laid out (see docs/features.md#invoices), filled with an invoice or a quote: its
 * placeholders ({@code {{invoice.number}}}, {@code {{client.name}}}, {@code {{totals.toPay}}}, {@code {{logo}}}…) replaced,
 * the part between {@code {{#lines}}} and {@code {{/lines}}} (a table row, or paragraphs) repeated per line, and the
 * mentions French law requires that the template leaves out added at its end. Word splits a typed placeholder across
 * runs; a paragraph holding one is first written as a single run, its first run's formatting kept.
 */
public final class DocxTemplate {

    /** The placeholders known, as they are written, {@code invoice.} and {@code quote.} standing for {@code document.}. */
    public static final List<String> PLACEHOLDERS = List.of("document.title", "document.number", "document.issueDate", "document.dueDate",
        "document.period", "document.validUntil", "document.draft", "document.currency", "document.exchangeRate", "seller.name", "seller.details",
        "seller.address", "seller.siret", "seller.vatNumber", "seller.iban", "seller.bic", "client.name", "client.details", "client.address",
        "client.siren", "client.vatNumber", "#lines", "line.description", "line.quantity", "line.unitPrice", "line.vatRate", "line.amount",
        "/lines", "totals.excludingVat", "totals.vat", "totals.toPay", "totals.excludingVatInEuros", "totals.vatInEuros", "totals.toPayInEuros",
        "mentions", "notes", "acceptance", "logo", "#vatExempt", "^vatExempt", "/vatExempt");
    /** The cases a part of the template can be shown in, between {@code {{#case}}} (or {@code {{^case}}} for its opposite) and {@code {{/case}}}. */
    static final List<String> KNOWN_CASES = List.of("vatExempt");
    /** The mentions a document must carry, each satisfied by any of its placeholders. */
    static final Map<String, List<String>> REQUIRED = DocxXmlTransform.requiredMentions();
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([#/^]?[A-Za-z]+(?:\\.[A-Za-z]+)?)\\s*}}");
    private static final Pattern LOGO_PLACEHOLDER = Pattern.compile("\\{\\{\\s*logo\\s*}}");
    private static final Pattern PARAGRAPH = Pattern.compile("<w:p[ >].*?</w:p>", Pattern.DOTALL);
    private static final Pattern TEXT = Pattern.compile("(<w:t(?: [^>]*)?>)(.*?)(</w:t>)", Pattern.DOTALL);
    private static final Pattern EMPTY_TEXT = Pattern.compile("<w:t/>");
    private static final Pattern BREAK = Pattern.compile("<w:br\\s*/>");
    private static final Pattern TAB = Pattern.compile("<w:tab\\s*/>");
    private static final String BREAK_MARK = "\u0001br\u0001";
    private static final String TAB_MARK = "\u0001tab\u0001";
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final int MAX_ENTRIES = 1_000;
    private static final String DOCUMENT = "word/document.xml";

    private DocxTemplate() {
    }

    /** What an uploaded template holds: the placeholders it uses, those unknown, and the mentions it lacks. */
    public record Analysis(List<String> found, List<String> unknown, List<String> missing) {

        public Analysis {
            found = List.copyOf(found);
            unknown = List.copyOf(unknown);
            missing = List.copyOf(missing);
        }
    }

    /** What a filled template says: the fields by placeholder, the lines, and the mentions French law asks for. */
    record Values(Map<String, String> fields, List<Map<String, String>> lines, byte[] logo, LogoSize logoSize, Map<String, Boolean> cases) {

        Values {
            cases = cases == null ? Map.of() : Map.copyOf(cases);
            fields = Map.copyOf(fields);
            lines = List.copyOf(lines.stream().map(Map::copyOf).toList());
            logo = logo == null ? null : logo.clone();
        }

        @Override
        public byte[] logo() {
            return logo == null ? null : logo.clone();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Values other && java.util.Objects.equals(fields, other.fields) &&
                java.util.Objects.equals(lines, other.lines) && java.util.Objects.equals(logoSize, other.logoSize) &&
                java.util.Objects.equals(cases, other.cases) && java.util.Arrays.equals(logo, other.logo);
        }

        @Override
        public int hashCode() {
            return 31 * java.util.Objects.hash(fields, lines, logoSize, cases) + java.util.Arrays.hashCode(logo);
        }

        @Override
        public String toString() {
            return "Values[fields=" + fields.size() + ", lines=" + lines.size() + ", logo=" +
                (logo == null ? 0 : logo.length) + "B, logoSize=" + logoSize + "]";
        }
    }

    /** Reads the template; refused when it is not a Word document or holds no placeholder. */
    public static Analysis analyse(byte[] docx) {
        Map<String, byte[]> parts = parts(docx);
        Set<String> found = new LinkedHashSet<>();
        Set<String> unknown = new LinkedHashSet<>();
        for (String name : textParts(parts)) {
            Matcher placeholder = PLACEHOLDER.matcher(merged(new String(parts.get(name), StandardCharsets.UTF_8)));
            while (placeholder.find()) {
                String key = canonical(placeholder.group(1));
                (PLACEHOLDERS.contains(key) ? found : unknown).add(placeholder.group(1));
            }
        }
        if (found.isEmpty() && unknown.isEmpty()) {
            throw new IllegalArgumentException("This Word document holds no placeholder such as {{invoice.number}}: add them where the values go");
        }
        Set<String> canonical = new LinkedHashSet<>(found.stream().map(DocxTemplate::canonical).toList());
        List<String> missing = REQUIRED.entrySet().stream().filter(mention -> mention.getValue().stream().noneMatch(canonical::contains))
            .map(Map.Entry::getKey).toList();
        return new Analysis(List.copyOf(found), List.copyOf(unknown), missing);
    }

    /** The template filled for one invoice or quote, as a {@code .docx}. */
    static byte[] fill(byte[] docx, BillingPage page, byte[] logo) {
        return fill(docx, values(page, logo));
    }

    static byte[] fill(byte[] docx, Values values) {
        Map<String, byte[]> parts = parts(docx);
        Analysis analysis = analyse(docx);
        List<String> logoParts = new ArrayList<>();
        for (String name : textParts(parts)) {
            String xml = merged(new String(parts.get(name), StandardCharsets.UTF_8));
            xml = cases(xml, values.cases());
            xml = repeatLines(xml, values.lines());
            if (values.logo() != null && LOGO_PLACEHOLDER.matcher(xml).find()) {
                String run = "</w:t></w:r>" + logoRun(values) + "<w:r><w:t xml:space=\"preserve\">";
                xml = LOGO_PLACEHOLDER.matcher(xml).replaceAll(Matcher.quoteReplacement(run));
                logoParts.add(name);
            }
            xml = substitute(xml, values.fields());
            if (name.equals(DOCUMENT) && !analysis.missing().isEmpty()) {
                xml = appendMissing(xml, analysis.missing(), values);
            }
            parts.put(name, xml.getBytes(StandardCharsets.UTF_8));
        }
        if (!logoParts.isEmpty()) {
            addLogo(parts, values.logo(), logoParts);
        }
        return zip(parts);
    }

    /** The values of a page: its fields, seller and client, lines, totals and mentions. */
    static Values values(BillingPage page, byte[] logo) {
        Map<String, String> fields = new LinkedHashMap<>();
        page.fields().forEach((key, value) -> fields.put("document." + key, value));
        fields.put("document.currency", page.currencyCode());
        fields.put("document.exchangeRate", page.exchangeRateText());
        fields.put("seller.name", page.sellerName());
        fields.put("seller.details", String.join("\n", page.sellerLines()));
        fields.put("seller.address", nullToEmpty(page.seller.getAddress()));
        fields.put("seller.siret", nullToEmpty(page.seller.getSiret()));
        fields.put("seller.vatNumber", Boolean.TRUE.equals(page.seller.getVatExempt()) ? "" : nullToEmpty(page.seller.getVatNumber()));
        fields.put("seller.iban", page.seller.getIban() == null ? "" : dev.swirlit.indezy.util.BillingText.groupIban(page.seller.getIban()));
        fields.put("seller.bic", nullToEmpty(page.seller.getBic()));
        fields.put("client.name", nullToEmpty(page.buyer.getName()));
        fields.put("client.details", String.join("\n", page.buyerLines()));
        fields.put("client.address", nullToEmpty(page.buyer.getAddress()));
        fields.put("client.siren", nullToEmpty(page.buyer.getSiren()));
        fields.put("client.vatNumber", nullToEmpty(page.buyer.getVatNumber()));
        List<String[]> totals = page.totalRows();
        fields.put("totals.excludingVat", totals.getFirst()[1]);
        fields.put("totals.vat", totals.size() > 2 ? totals.get(1)[1] : "");
        fields.put("totals.toPay", totals.getLast()[1]);
        dev.swirlit.indezy.service.InvoiceTotals euroTotals = page.euroTotals();
        fields.put("totals.excludingVatInEuros", euroTotals == null ? "" :
            page.euros(page.negative() ? euroTotals.excludingVat().negate() : euroTotals.excludingVat()));
        fields.put("totals.vatInEuros", euroTotals == null ? "" :
            page.euros(page.negative() ? euroTotals.vat().negate() : euroTotals.vat()));
        fields.put("totals.toPayInEuros", euroTotals == null ? "" :
            page.euros(page.negative() ? euroTotals.total().negate() : euroTotals.total()));
        fields.put("mentions", String.join("\n", page.documentMentions()));
        fields.put("notes", nullToEmpty(page.notes()));
        fields.put("acceptance", nullToEmpty(page.acceptance()));
        List<Map<String, String>> lines = new ArrayList<>();
        for (InvoiceLine line : page.documentLines()) {
            String[] cells = page.cells(line);
            lines.add(Map.of("line.description", cells[0], "line.quantity", cells[1], "line.unitPrice", cells[2], "line.vatRate", cells[3],
                "line.amount", cells[4]));
        }
        return new Values(fields, lines, logo, page.seller.getLogoSize() == null ? LogoSize.MEDIUM : page.seller.getLogoSize(),
            Map.of("vatExempt", page.vatExempt()));
    }

    /** {@code invoice.number} and {@code quote.number} as {@code document.number}. */
    static String canonical(String placeholder) {
        if (placeholder.startsWith("invoice.") || placeholder.startsWith("quote.")) {
            return "document." + placeholder.substring(placeholder.indexOf('.') + 1);
        }
        return placeholder;
    }

    /** Each paragraph holding a placeholder written as one run, so that a placeholder split by Word reads whole. */
    static String merged(String xml) {
        Matcher paragraph = PARAGRAPH.matcher(xml);
        StringBuilder out = new StringBuilder();
        while (paragraph.find()) {
            String original = paragraph.group();
            // Breaks and tabs between the runs travel with the text as markers, and come back once it is one run.
            String text = original.contains("{{") ? BREAK.matcher(TAB.matcher(original).replaceAll("<w:t>" + TAB_MARK + "</w:t>"))
                .replaceAll("<w:t>" + BREAK_MARK + "</w:t>") : original;
            Matcher texts = TEXT.matcher(text);
            StringBuilder whole = new StringBuilder();
            int count = 0;
            while (texts.find()) {
                whole.append(texts.group(2));
                count++;
            }
            String joined = whole.toString();
            if (count > 1 && joined.contains("{{")) {
                Matcher rewrite = TEXT.matcher(text);
                StringBuilder rewritten = new StringBuilder();
                boolean first = true;
                while (rewrite.find()) {
                    String replacement = first ? "<w:t xml:space=\"preserve\">" + joined + "</w:t>" : "<w:t></w:t>";
                    rewrite.appendReplacement(rewritten, Matcher.quoteReplacement(replacement));
                    first = false;
                }
                rewrite.appendTail(rewritten);
                text = rewritten.toString();
            }
            text = text.replace(BREAK_MARK, "</w:t><w:br/><w:t xml:space=\"preserve\">").replace(TAB_MARK, "</w:t><w:tab/><w:t xml:space=\"preserve\">");
            if (count <= 1 || !joined.contains("{{")) {
                text = original;
            }
            paragraph.appendReplacement(out, Matcher.quoteReplacement(text));
        }
        paragraph.appendTail(out);
        return EMPTY_TEXT.matcher(out.toString()).replaceAll("<w:t></w:t>");
    }

    /**
     * Each part between {@code {{#case}}} and {@code {{/case}}} kept when the case holds and dropped otherwise, the part
     * after {@code {{^case}}} the other way round; its markers go either way.
     */
    static String cases(String xml, Map<String, Boolean> cases) {
        return DocxXmlTransform.cases(xml, cases, KNOWN_CASES);
    }

    /** The part between {@code {{#lines}}} and {@code {{/lines}}}, widened to its table rows or paragraphs, once per line. */
    static String repeatLines(String xml, List<Map<String, String>> lines) {
        return DocxXmlTransform.repeatLines(xml, lines, PLACEHOLDER, PLACEHOLDERS, DocxTemplate::canonical);
    }

    /** The placeholders replaced by their values, line breaks kept; an unknown one left as written. */
    static String substitute(String xml, Map<String, String> values) {
        return DocxXmlTransform.substitute(xml, values, PLACEHOLDER, PLACEHOLDERS, DocxTemplate::canonical);
    }

    private static String appendMissing(String xml, List<String> missing, Values values) {
        return DocxXmlTransform.appendMissing(xml, missing, values);
    }

    private static String logoRun(Values values) {
        return DocxXmlTransform.logoRun(values);
    }

    private static void addLogo(Map<String, byte[]> parts, byte[] logo, List<String> logoParts) {
        DocxXmlTransform.addLogo(parts, logo, logoParts);
    }

    /** The parts the placeholders can be in: the document, its headers and its footers. */
    private static List<String> textParts(Map<String, byte[]> parts) {
        return parts.keySet().stream().filter(name -> name.equals(DOCUMENT) || name.matches("word/(header|footer)\\d*\\.xml")).toList();
    }

    private static Map<String, byte[]> parts(byte[] docx) {
        return parts(docx, MAX_BYTES, "A Word template holds 5 MB at most");
    }

    /**
     * A Word document's parts by name, {@code maxBytes} at most packed and each part unpacked, four times that in all;
     * refused ({@code tooLarge} said) past them, and refused when it is no Word document or holds macros.
     */
    static Map<String, byte[]> parts(byte[] docx, int maxBytes, String tooLarge) {
        if (docx == null || docx.length == 0 || docx.length > maxBytes) {
            throw new IllegalArgumentException(tooLarge);
        }
        Map<String, byte[]> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            ZipEntry entry;
            long total = 0;
            while ((entry = zip.getNextEntry()) != null) {
                if (parts.size() >= MAX_ENTRIES) {
                    throw new IllegalArgumentException("This Word document holds too many parts");
                }
                byte[] content = zip.readNBytes(maxBytes + 1);
                total += content.length;
                if (content.length > maxBytes || total > 4L * maxBytes) {
                    throw new IllegalArgumentException("This Word document is too large once unpacked");
                }
                parts.put(entry.getName(), content);
            }
        } catch (IOException e) {
            // Read from memory: a failure is a damaged or truncated archive.
            throw new IllegalArgumentException("This file is not a Word document (.docx)", e);
        }
        if (!parts.containsKey(DOCUMENT) || !parts.containsKey("[Content_Types].xml")) {
            throw new IllegalArgumentException("This file is not a Word document (.docx)");
        }
        if (parts.keySet().stream().anyMatch(name -> name.toLowerCase(Locale.ROOT).contains("vbaproject"))) {
            throw new IllegalArgumentException("This Word document holds macros: save it as a .docx without them");
        }
        return parts;
    }

    static byte[] zip(Map<String, byte[]> parts) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> part : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue());
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
