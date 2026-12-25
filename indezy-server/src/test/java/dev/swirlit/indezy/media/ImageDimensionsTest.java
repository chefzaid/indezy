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
    }
}
