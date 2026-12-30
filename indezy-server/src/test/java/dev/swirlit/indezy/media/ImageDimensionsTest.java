package dev.swirlit.indezy.media;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImageDimensionsTest {

    @Test
    void acceptsNullEmptyNonImageAndSmallImagesAndRejectsOversizedPixelDimensions() throws IOException {
        assertThatCode(() -> ImageDimensions.checkMaxPixels(null, 100)).doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels(new byte[0], 100)).doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels("not-an-image".getBytes(StandardCharsets.UTF_8), 100))
            .doesNotThrowAnyException();

        BufferedImage img = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        byte[] png = out.toByteArray();

        assertThatCode(() -> ImageDimensions.checkMaxPixels(png, 100)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(png, 99))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("too large");

        // Zero-width/zero-height GIF image descriptors and truncated PNG header handled cleanly
        byte[] zeroWidthGif = new byte[] {
            'G', 'I', 'F', '8', '9', 'a', 10, 0, 10, 0, 0, 0, 0,
            0x2C, 0, 0, 0, 0, 0, 0, 10, 0, 0, 0x3B
        };
        byte[] zeroHeightGif = new byte[] {
            'G', 'I', 'F', '8', '9', 'a', 10, 0, 10, 0, 0, 0, 0,
            0x2C, 0, 0, 0, 0, 10, 0, 0, 0, 0, 0x3B
        };
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(zeroWidthGif, 1000))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(zeroHeightGif, 1000))
            .isInstanceOf(IllegalArgumentException.class);

        byte[] truncatedPng = new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0};
        assertThatCode(() -> ImageDimensions.checkMaxPixels(truncatedPng, 1000)).doesNotThrowAnyException();
    }

    @Test
    void inspectsWebpVp8Vp8lAndVp8xHeadersWithoutDecoder() {
        // VP8X: 10000 x 5000 = 50M pixels (> 25M limit)
        byte[] vp8xHuge = new byte[30];
        System.arraycopy("RIFF\0\0\0\0WEBPVP8X".getBytes(StandardCharsets.US_ASCII), 0, vp8xHuge, 0, 16);
        int wMinus1 = 9999;
        int hMinus1 = 4999;
        vp8xHuge[24] = (byte) (wMinus1 & 0xFF);
        vp8xHuge[25] = (byte) ((wMinus1 >> 8) & 0xFF);
        vp8xHuge[26] = (byte) ((wMinus1 >> 16) & 0xFF);
        vp8xHuge[27] = (byte) (hMinus1 & 0xFF);
        vp8xHuge[28] = (byte) ((hMinus1 >> 8) & 0xFF);
        vp8xHuge[29] = (byte) ((hMinus1 >> 16) & 0xFF);
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8xHuge, ImageDimensions.MAX_PIXELS))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("too large");

        // VP8L: 20 x 10 = 200 pixels
        byte[] vp8l = new byte[25];
        System.arraycopy("RIFF\0\0\0\0WEBPVP8L".getBytes(StandardCharsets.US_ASCII), 0, vp8l, 0, 16);
        vp8l[20] = 0x2F;
        int bits = (19) | (9 << 14);
        vp8l[21] = (byte) (bits & 0xFF);
        vp8l[22] = (byte) ((bits >>> 8) & 0xFF);
        vp8l[23] = (byte) ((bits >>> 16) & 0xFF);
        vp8l[24] = (byte) ((bits >>> 24) & 0xFF);
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8l, 200)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8l, 199))
            .isInstanceOf(IllegalArgumentException.class);

        // VP8 (lossy): 40 x 30 = 1200 pixels
        byte[] vp8 = new byte[30];
        System.arraycopy("RIFF\0\0\0\0WEBPVP8 ".getBytes(StandardCharsets.US_ASCII), 0, vp8, 0, 16);
        vp8[23] = (byte) 0x9D;
        vp8[24] = 0x01;
        vp8[25] = 0x2A;
        vp8[26] = 40;
        vp8[28] = 30;
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8, 1200)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8, 1199))
            .isInstanceOf(IllegalArgumentException.class);

        // Malformed / truncated / wrong-signature WebP headers return empty dimensions without throwing
        assertThatCode(() -> ImageDimensions.checkMaxPixels("RIFF\0\0\0\0WEBP".getBytes(StandardCharsets.US_ASCII), 10))
            .doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels("RIFF\0\0\0\0AVI 1234567890".getBytes(StandardCharsets.US_ASCII), 10))
            .doesNotThrowAnyException();
        // Truncated VP8X (< 30 bytes)
        assertThatCode(() -> ImageDimensions.checkMaxPixels("RIFF\0\0\0\0WEBPVP8X1234".getBytes(StandardCharsets.US_ASCII), 10))
            .doesNotThrowAnyException();
        // VP8L with wrong signature byte (not 0x2F) & truncated VP8L
        byte[] badVp8l = new byte[25];
        System.arraycopy("RIFF\0\0\0\0WEBPVP8L".getBytes(StandardCharsets.US_ASCII), 0, badVp8l, 0, 16);
        badVp8l[20] = 0x00;
        assertThatCode(() -> ImageDimensions.checkMaxPixels(badVp8l, 10)).doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels("RIFF\0\0\0\0WEBPVP8L1234".getBytes(StandardCharsets.US_ASCII), 10))
            .doesNotThrowAnyException();
        // VP8 with wrong keyframe start code & truncated VP8
        byte[] badVp8 = new byte[30];
        System.arraycopy("RIFF\0\0\0\0WEBPVP8 ".getBytes(StandardCharsets.US_ASCII), 0, badVp8, 0, 16);
        badVp8[23] = 0x00;
        assertThatCode(() -> ImageDimensions.checkMaxPixels(badVp8, 10)).doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels("RIFF\0\0\0\0WEBPVP8 1234".getBytes(StandardCharsets.US_ASCII), 10))
            .doesNotThrowAnyException();
        // Unknown WEBP chunk type
        assertThatCode(() -> ImageDimensions.checkMaxPixels("RIFF\0\0\0\0WEBPANIM01234567890123456789".getBytes(StandardCharsets.US_ASCII), 10))
            .doesNotThrowAnyException();
    }
}
