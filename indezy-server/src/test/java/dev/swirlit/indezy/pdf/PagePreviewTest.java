package dev.swirlit.indezy.pdf;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PagePreviewTest {

    private static byte[] pdfWithPages(int count) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < count; i++) {
                doc.addPage(new PDPage(PDRectangle.A4));
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void rendersPagesClampsBoundsHandlesInvalidPdfAndImplementsValueSemantics() throws IOException {
        byte[] twoPages = pdfWithPages(2);

        PagePreview p1 = PagePreview.of(twoPages, 1);
        assertThat(p1.pages()).isEqualTo(2);
        assertThat(p1.png()).isNotEmpty();

        // Defensive copy on png()
        byte[] copy = p1.png();
        copy[0] ^= (byte) 0xFF;
        assertThat(p1.png()[0]).isNotEqualTo(copy[0]);

        // Clamping page numbers below 1 and above page count
        assertThat(PagePreview.of(twoPages, 0).pages()).isEqualTo(2);
        assertThat(PagePreview.of(twoPages, 99).pages()).isEqualTo(2);

        // Corrupt PDF throws UncheckedIOException
        assertThatThrownBy(() -> PagePreview.of("not-a-pdf".getBytes(), 1))
            .isInstanceOf(UncheckedIOException.class);

        // equals, hashCode, toString across all branch combinations
        PagePreview same = new PagePreview(p1.png(), 2);
        PagePreview diffPages = new PagePreview(p1.png(), 1);
        PagePreview diffBytes = new PagePreview(new byte[] {1, 2, 3}, 2);
        assertThat(p1).isEqualTo(same).hasSameHashCodeAs(same);
        assertThat(p1.equals(diffPages)).isFalse();
        assertThat(p1.equals(diffBytes)).isFalse();
        assertThat(p1.equals("not-a-preview")).isFalse();
        assertThat(p1.equals(null)).isFalse();
        assertThat(p1.toString()).contains("bytes", "2 pages");
    }
}
