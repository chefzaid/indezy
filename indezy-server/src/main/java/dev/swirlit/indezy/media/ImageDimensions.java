package dev.swirlit.indezy.media;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;

/**
 * Inspects image headers before {@link ImageIO#read} allocates a decoded bitmap, preventing image-bomb memory
 * exhaustion from tiny compressed files claiming huge pixel dimensions.
 */
public final class ImageDimensions {

    /** 25 million pixels (~100 MB uncompressed ARGB), comfortably above scanned receipts and photos. */
    public static final long MAX_PIXELS = 25_000_000L;

    private ImageDimensions() {
    }

    /** Throws {@link IllegalArgumentException} if the image header declares more than {@code maxPixels} pixels. */
    public static void checkMaxPixels(byte[] content, long maxPixels) {
        if (content == null || content.length == 0) {
            return;
        }
        try (ImageInputStream stream = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            if (stream == null) {
                return;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                return;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || (long) width * (long) height > maxPixels) {
                    throw new IllegalArgumentException("This image is too large to process: resize it and try again");
                }
            } finally {
                reader.dispose();
            }
        } catch (IOException ignored) {
            // Unreadable headers are handled by the caller's normal decoder/fallback path.
        }
    }
}
