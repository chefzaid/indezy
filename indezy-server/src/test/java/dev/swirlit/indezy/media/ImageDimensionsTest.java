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
}
