package dev.swirlit.indezy.pdf;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A Word CV's paragraphs read in order and rewritten in place, its layout kept. */
public class DocxParagraphsTest {

    static final String BODY = """
        <w:p><w:pPr><w:pStyle w:val="Title"/></w:pPr><w:r><w:t>Jean Dupont</w:t></w:r></w:p>\
        <w:p><w:r><w:rPr><w:b/></w:rPr><w:t xml:space="preserve">Lead </w:t></w:r><w:r><w:t>Java</w:t></w:r><w:r><w:tab/><w:t>2024</w:t></w:r></w:p>\
        <w:p><w:r><w:t>First line</w:t><w:br/><w:t>second line</w:t><w:br w:type="page"/></w:r></w:p>\
        <w:p><w:r><mc:AlternateContent><mc:Choice Requires="wps"><w:drawing><w:txbxContent><w:p><w:r><w:t>Box text</w:t></w:r></w:p>\
        </w:txbxContent></w:drawing></mc:Choice><mc:Fallback><w:pict><w:txbxContent><w:p><w:r><w:t>Box text</w:t></w:r></w:p></w:txbxContent>\
        </w:pict></mc:Fallback></mc:AlternateContent></w:r><w:r><w:t>Outer</w:t></w:r></w:p>""";

    /** A Word document whose body holds {@code body}. */
    public static byte[] docx(String body) {
        String document = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:document " +
            "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" " +
            "xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\"><w:body>" + body + "</w:body></w:document>";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>".getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(document.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return bytes.toByteArray();
    }

    private static String documentXml(byte[] docx) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if ("word/document.xml".equals(entry.getName())) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new IllegalStateException("No document");
    }

    @Test
    void readsEachParagraphsOwnTextInOrderTheCopyForOldWordLeftOut() {
        assertThat(DocxParagraphs.read(docx(BODY)))
            .containsExactly("Jean Dupont", "Lead Java 2024", "First line\nsecond line", "Outer", "Box text");
    }

    @Test
    void writesTheTextInTheFirstRunKeepingItsFormattingAndThePageBreak() throws IOException {
        byte[] rewritten = DocxParagraphs.rewrite(docx(BODY), Map.of(1, "Senior Java lead", 2, "One\nTwo", 4, "Boxed"));

        assertThat(DocxParagraphs.read(rewritten)).containsExactly("Jean Dupont", "Senior Java lead", "One\nTwo", "Outer", "Boxed");
        String xml = documentXml(rewritten);
        assertThat(xml).contains("<w:b/></w:rPr><w:t xml:space=\"preserve\">Senior Java lead</w:t>", "w:type=\"page\"",
            "<w:pStyle w:val=\"Title\"/>").doesNotContain("<w:tab/>");
        // Old Word's copy of the text box is left as it was.
        assertThat(xml).contains("<w:pict><w:txbxContent><w:p><w:r><w:t>Box text</w:t>");
    }

    @Test
    void refusesADocumentDeclaringADtdOrAParagraphItLacks() {
        byte[] withDtd = docx("<w:p><w:r><w:t>x</w:t></w:r></w:p>");
        String dtd = "<?xml version=\"1.0\"?><!DOCTYPE d [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><w:document " +
            "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>&e;</w:t></w:r></w:p></w:body></w:document>";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(dtd.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        assertThatThrownBy(() -> DocxParagraphs.read(bytes.toByteArray())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DocxParagraphs.rewrite(withDtd, Map.of(-1, "y"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DocxParagraphs.rewrite(withDtd, Map.of(3, "y"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DocxParagraphs.rewrite(docx("<w:p><w:pPr/></w:p>"), Map.of(0, "y")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DocxParagraphs.read("not a zip".getBytes(StandardCharsets.UTF_8))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void handlesCommentsTextWrappingBreaksAndEmptyReplacementText() {
        String extra = "<w:p><!-- comment --><w:r><w:t>Line A</w:t><w:br w:type=\"textWrapping\"/><w:t>Line B</w:t></w:r></w:p>";
        byte[] doc = docx(extra);
        assertThat(DocxParagraphs.read(doc)).containsExactly("Line A\nLine B");

        byte[] emptied = DocxParagraphs.rewrite(doc, Map.of(0, ""));
        assertThat(DocxParagraphs.read(emptied)).containsExactly("");
    }
}
