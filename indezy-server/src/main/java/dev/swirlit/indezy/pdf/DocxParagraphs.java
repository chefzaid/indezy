package dev.swirlit.indezy.pdf;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The paragraphs of a Word document's body, read and rewritten in place (see docs/features.md#ai-features): each
 * paragraph's own text in the document's order, a text box's paragraphs being paragraphs of their own and the copies Word
 * keeps for older versions left out; and a paragraph's text replaced, written in its first run so that the paragraph's
 * style and that run's formatting stay, its other runs emptied. Read through a parser that refuses any DTD.
 */
public final class DocxParagraphs {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String MARKUP_COMPATIBILITY = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final String XML = "http://www.w3.org/XML/1998/namespace";
    private static final String DOCUMENT = "word/document.xml";
    private static final String TOO_LARGE = "A Word CV holds 10 MB at most";
    private static final int MAX_BYTES = 10 * 1024 * 1024;

    private DocxParagraphs() {
    }

    /** Each paragraph's own text, line breaks as {@code \n} and tabs as spaces; an empty one for a paragraph without text. */
    public static List<String> read(byte[] docx) {
        return paragraphs(document(DocxTemplate.parts(docx, MAX_BYTES, TOO_LARGE))).stream().map(DocxParagraphs::text).toList();
    }

    /** The document with each paragraph of {@code texts} (by its number in {@link #read}) holding that text instead. */
    public static byte[] rewrite(byte[] docx, Map<Integer, String> texts) {
        Map<String, byte[]> parts = DocxTemplate.parts(docx, MAX_BYTES, TOO_LARGE);
        Document document = document(parts);
        List<Element> paragraphs = paragraphs(document);
        texts.forEach((number, text) -> {
            if (number < 0 || number >= paragraphs.size()) {
                throw new IllegalArgumentException("No paragraph " + number + " in this Word document");
            }
            replace(paragraphs.get(number), text);
        });
        parts.put(DOCUMENT, serialize(document));
        return DocxTemplate.zip(parts);
    }

    private static List<Element> paragraphs(Document document) {
        NodeList all = document.getElementsByTagNameNS(W, "p");
        List<Element> paragraphs = new ArrayList<>();
        for (int index = 0; index < all.getLength(); index++) {
            Element paragraph = (Element) all.item(index);
            if (!insideFallback(paragraph)) {
                paragraphs.add(paragraph);
            }
        }
        return paragraphs;
    }

    /** Whether the paragraph is in the copy of a text box Word keeps for its older versions (the one shown is the other). */
    private static boolean insideFallback(Node node) {
        for (Node parent = node.getParentNode(); parent != null; parent = parent.getParentNode()) {
            if (fallback(parent)) {
                return true;
            }
        }
        return false;
    }

    private static String text(Element paragraph) {
        StringBuilder text = new StringBuilder();
        for (Element element : own(paragraph)) {
            switch (element.getLocalName()) {
                case "t" -> text.append(element.getTextContent());
                case "tab" -> text.append(' ');
                default -> text.append('\n');
            }
        }
        return text.toString();
    }

    /** The paragraph's own texts, tabs and line breaks in order, none of a paragraph inside it (a text box's). */
    private static List<Element> own(Element paragraph) {
        List<Element> found = new ArrayList<>();
        collect(paragraph, found);
        return found;
    }

    private static void collect(Node node, List<Element> found) {
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (!(child instanceof Element element) || fallback(element) || wordElement(element, "p")) {
                continue;
            }
            if (wordElement(element, "t") || wordElement(element, "tab") || lineBreak(element)) {
                found.add(element);
            } else {
                collect(element, found);
            }
        }
    }

    private static boolean wordElement(Element element, String name) {
        return W.equals(element.getNamespaceURI()) && name.equals(element.getLocalName());
    }

    /** A line break; a page or column break is layout, not text, and stays where it is. */
    private static boolean lineBreak(Element element) {
        String type = element.getAttributeNS(W, "type");
        return wordElement(element, "br") && (type.isEmpty() || "textWrapping".equals(type));
    }

    private static boolean fallback(Node node) {
        return MARKUP_COMPATIBILITY.equals(node.getNamespaceURI()) && "Fallback".equals(node.getLocalName());
    }

    /** The text written in the paragraph's first text, each further line after a line break there; its other texts, tabs and breaks gone. */
    private static void replace(Element paragraph, String text) {
        List<Element> own = own(paragraph);
        Element first = own.stream().filter(element -> "t".equals(element.getLocalName())).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("This paragraph holds no text to replace"));
        List<String> lines = text.lines().toList();
        setText(first, lines.isEmpty() ? "" : lines.getFirst());
        Node after = first;
        for (String line : lines.subList(Math.min(1, lines.size()), lines.size())) {
            Element lineBreak = paragraph.getOwnerDocument().createElementNS(W, "w:br");
            Element next = paragraph.getOwnerDocument().createElementNS(W, "w:t");
            setText(next, line);
            after.getParentNode().insertBefore(lineBreak, after.getNextSibling());
            lineBreak.getParentNode().insertBefore(next, lineBreak.getNextSibling());
            after = next;
        }
        own.stream().filter(element -> element != first).forEach(element -> element.getParentNode().removeChild(element));
    }

    private static void setText(Element element, String text) {
        element.setTextContent(text);
        element.setAttributeNS(XML, "xml:space", "preserve");
    }

    private static Document document(Map<String, byte[]> parts) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(parts.get(DOCUMENT)));
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException("No XML parser", e);
        } catch (SAXException | IOException e) {
            throw new IllegalArgumentException("This Word document could not be read", e);
        }
    }

    private static byte[] serialize(Document document) {
        try {
            TransformerFactory factory = TransformerFactory.newInstance();
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            var transformer = factory.newTransformer();
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            document.setXmlStandalone(true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            transformer.transform(new DOMSource(document), new StreamResult(out));
            return out.toByteArray();
        } catch (TransformerException e) {
            throw new IllegalStateException("The Word document could not be written", e);
        }
    }
}
