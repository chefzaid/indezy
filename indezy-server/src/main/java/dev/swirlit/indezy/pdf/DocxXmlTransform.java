package dev.swirlit.indezy.pdf;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * WordprocessingML XML conditional sections, line repetition, placeholder substitution, missing-mention
 * appending, and inline logo embedding extracted from {@link DocxTemplate}.
 */
final class DocxXmlTransform {

    private static final long EMU_PER_POINT = 12_700;

    private DocxXmlTransform() {
    }

    static String cases(String xml, Map<String, Boolean> cases, Collection<String> knownCases) {
        String result = xml;
        for (String name : knownCases) {
            boolean holds = Boolean.TRUE.equals(cases.get(name));
            result = section(result, "{{#" + name + "}}", "{{/" + name + "}}", holds);
            result = section(result, "{{^" + name + "}}", "{{/" + name + "}}", !holds);
        }
        return result;
    }

    private static String section(String xml, String open, String close, boolean keep) {
        String result = xml;
        int start = result.indexOf(open);
        while (start >= 0) {
            int end = result.indexOf(close, start + open.length());
            if (end < 0) {
                return result.replace(open, "");
            }
            String inner = result.substring(start + open.length(), end);
            String kept = keep ? inner : keepStructure(inner);
            result = result.substring(0, start) + kept + result.substring(end + close.length());
            start = result.indexOf(open, start + kept.length());
        }
        return result;
    }

    /** What a dropped part leaves: its tags without their words, so the paragraphs around it stay whole. */
    private static String keepStructure(String inner) {
        String stripped = inner.replaceAll("(<w:t(?: [^>]*)?>)[^<]*(</w:t>)", "$1$2");
        int firstTag = stripped.indexOf('<');
        int lastTagEnd = stripped.lastIndexOf('>');
        if (firstTag < 0 || lastTagEnd < firstTag) {
            return "";
        }
        return stripped.substring(firstTag, lastTagEnd + 1).replaceAll("<w:drawing>.*?</w:drawing>", "");
    }

    static String repeatLines(String xml, List<Map<String, String>> lines,
                              Pattern placeholder, Collection<String> knownPlaceholders, UnaryOperator<String> canonical) {
        int open = xml.indexOf("{{#lines}}");
        int close = xml.indexOf("{{/lines}}");
        if (open < 0 || close < open) {
            return xml.replace("{{#lines}}", "").replace("{{/lines}}", "");
        }
        String element = inside(xml, open, "w:tr") && inside(xml, close, "w:tr") ? "w:tr" : "w:p";
        int start = startOf(xml, open, element);
        int closeTag = xml.indexOf("</" + element + ">", close);
        if (start < 0 || closeTag < 0) {
            return xml.replace("{{#lines}}", "").replace("{{/lines}}", "");
        }
        int end = closeTag + element.length() + 3;
        String block = xml.substring(start, end).replace("{{#lines}}", "").replace("{{/lines}}", "");
        StringBuilder repeated = new StringBuilder();
        for (Map<String, String> line : lines) {
            repeated.append(substitute(block, line, placeholder, knownPlaceholders, canonical));
        }
        return xml.substring(0, start) + repeated + repeatLines(xml.substring(end), lines, placeholder, knownPlaceholders, canonical);
    }

    private static boolean inside(String xml, int at, String element) {
        int start = Math.max(xml.lastIndexOf("<" + element + ">", at), xml.lastIndexOf("<" + element + " ", at));
        return start >= 0 && xml.lastIndexOf("</" + element + ">", at) < start;
    }

    private static int startOf(String xml, int at, String element) {
        return Math.max(xml.lastIndexOf("<" + element + ">", at), xml.lastIndexOf("<" + element + " ", at));
    }

    static String substitute(String xml, Map<String, String> values,
                             Pattern placeholderPattern, Collection<String> knownPlaceholders, UnaryOperator<String> canonical) {
        Matcher placeholder = placeholderPattern.matcher(xml);
        StringBuilder out = new StringBuilder();
        while (placeholder.find()) {
            String key = canonical.apply(placeholder.group(1));
            String value = values.get(key);
            String replacement = value == null ?
                (knownPlaceholders.contains(key) && !key.startsWith("line.") ? "" : placeholder.group()) :
                runText(value);
            placeholder.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        placeholder.appendTail(out);
        return out.toString();
    }

    static String appendMissing(String xml, List<String> missing, DocxTemplate.Values values) {
        StringBuilder added = new StringBuilder();
        for (String mention : missing) {
            List<String> texts = new ArrayList<>();
            switch (mention) {
                case "number" -> texts.add(values.fields().getOrDefault("document.title", "") + " " +
                    values.fields().getOrDefault("document.number", values.fields().getOrDefault("document.draft", "")));
                case "date" -> texts.add(values.fields().getOrDefault("document.issueDate", ""));
                case "seller" -> {
                    texts.add(values.fields().get("seller.name"));
                    texts.add(values.fields().get("seller.details"));
                }
                case "client" -> {
                    texts.add(values.fields().get("client.name"));
                    texts.add(values.fields().get("client.details"));
                }
                case "lines" -> values.lines().forEach(line -> texts.add(line.get("line.description") + " — " +
                    line.get("line.quantity") + " × " + line.get("line.unitPrice") + " — " +
                    line.get("line.vatRate") + " — " + line.get("line.amount")));
                case "totals" -> texts.add(values.fields().get("totals.excludingVat") + " · " + values.fields().get("totals.toPay"));
                case "mentions" -> texts.add(values.fields().get("mentions"));
                default -> {
                }
            }
            for (String text : texts) {
                if (text != null && !text.isBlank()) {
                    added.append("<w:p><w:r><w:rPr><w:sz w:val=\"16\"/></w:rPr><w:t xml:space=\"preserve\">")
                        .append(runText(text.strip())).append("</w:t></w:r></w:p>");
                }
            }
        }
        int section = xml.lastIndexOf("<w:sectPr");
        int body = xml.lastIndexOf("</w:body>");
        int at = section > xml.lastIndexOf("</w:p>") || section > xml.lastIndexOf("</w:tbl>") ? section : body;
        return at < 0 ? xml : xml.substring(0, at) + added + xml.substring(at);
    }

    static String logoRun(DocxTemplate.Values values) {
        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(values.logo()));
        } catch (IOException e) {
            image = null;
        }
        if (image == null) {
            return "";
        }
        double scale = Math.min((double) values.logoSize().width() / image.getWidth(),
            (double) values.logoSize().height() / image.getHeight());
        long cx = Math.round(image.getWidth() * scale * EMU_PER_POINT);
        long cy = Math.round(image.getHeight() * scale * EMU_PER_POINT);
        return "<w:r><w:drawing><wp:inline xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" distT=\"0\" " +
            "distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"" + cx + "\" cy=\"" + cy + "\"/><wp:docPr id=\"9001\" name=\"Logo\"/>" +
            "<a:graphic xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"><a:graphicData " +
            "uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">" +
            "<pic:nvPicPr><pic:cNvPr id=\"9001\" name=\"logo\"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip " +
            "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" r:embed=\"rIdIndezyLogo\"/><a:stretch><a:fillRect/>" +
            "</a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"" + cx + "\" cy=\"" + cy + "\"/></a:xfrm>" +
            "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r>";
    }

    static void addLogo(Map<String, byte[]> parts, byte[] logo, List<String> logoParts) {
        boolean png = logo.length > 3 && (logo[0] & 0xFF) == 0x89 && logo[1] == 'P';
        String extension = png ? "png" : "jpeg";
        parts.put("word/media/indezy-logo." + extension, logo.clone());
        for (String partName : logoParts) {
            int slash = partName.lastIndexOf('/');
            String relsName = partName.substring(0, slash + 1) + "_rels/" + partName.substring(slash + 1) + ".rels";
            String rels = parts.containsKey(relsName) ? new String(parts.get(relsName), StandardCharsets.UTF_8) :
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships " +
                    "xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"></Relationships>";
            if (!rels.contains("Id=\"rIdIndezyLogo\"")) {
                rels = rels.replace("</Relationships>", "<Relationship Id=\"rIdIndezyLogo\" " +
                    "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/indezy-logo." + extension +
                    "\"/></Relationships>");
                parts.put(relsName, rels.getBytes(StandardCharsets.UTF_8));
            }
        }
        String types = new String(parts.get("[Content_Types].xml"), StandardCharsets.UTF_8);
        if (!types.toLowerCase(Locale.ROOT).contains("extension=\"" + extension + "\"")) {
            types = types.replace("</Types>", "<Default Extension=\"" + extension +
                "\" ContentType=\"image/" + extension + "\"/></Types>");
            parts.put("[Content_Types].xml", types.getBytes(StandardCharsets.UTF_8));
        }
    }

    static Map<String, List<String>> requiredMentions() {
        Map<String, List<String>> required = new LinkedHashMap<>();
        required.put("number", List.of("document.number"));
        required.put("date", List.of("document.issueDate"));
        required.put("seller", List.of("seller.details", "seller.siret"));
        required.put("client", List.of("client.name", "client.details"));
        required.put("lines", List.of("#lines"));
        required.put("totals", List.of("totals.toPay"));
        required.put("mentions", List.of("mentions"));
        return required;
    }

    private static String runText(String value) {
        return String.join("</w:t><w:br/><w:t xml:space=\"preserve\">", value.lines().map(DocxDocument::escape).toList());
    }
}
