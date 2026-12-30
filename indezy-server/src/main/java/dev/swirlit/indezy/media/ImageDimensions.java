package dev.swirlit.indezy.media;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;

/**
 * Inspects image headers before {@link ImageIO#read} or external transcoders allocate a decoded bitmap,
 * preventing image-bomb memory exhaustion from tiny compressed files claiming huge pixel dimensions.
 */
public final class ImageDimensions {

    /** 25 million pixels (~100 MB uncompressed ARGB), comfortably above scanned receipts and photos. */
    public static final long MAX_PIXELS = 25_000_000L;
    private static final String TOO_LARGE = "This image is too large to process: resize it and try again";

    private ImageDimensions() {
    }

    /** Throws {@link IllegalArgumentException} if the image header declares more than {@code maxPixels} pixels. */
    public static void checkMaxPixels(byte[] content, long maxPixels) {
        if (content == null || content.length == 0) {
            return;
        }
        int[] webpDims = webpDimensions(content);
        if (webpDims.length == 2) {
            enforceBounds(webpDims[0], webpDims[1], maxPixels);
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
                enforceBounds(reader.getWidth(0), reader.getHeight(0), maxPixels);
            } finally {
                reader.dispose();
            }
        } catch (IOException ignored) {
            // Unreadable headers are handled by the caller's normal decoder/fallback path.
        }
    }

    private static void enforceBounds(int width, int height, long maxPixels) {
        if (width <= 0 || height <= 0 || (long) width * (long) height > maxPixels) {
            throw new IllegalArgumentException(TOO_LARGE);
        }
    }

    /** Parses VP8, VP8L, or VP8X dimensions from a RIFF WEBP header without invoking a decoder; empty if not WebP. */
    static int[] webpDimensions(byte[] b) {
        if (b.length < 16 ||
            b[0] != 'R' || b[1] != 'I' || b[2] != 'F' || b[3] != 'F' ||
            b[8] != 'W' || b[9] != 'E' || b[10] != 'B' || b[11] != 'P') {
            return new int[0];
        }
        // VP8X (extended format): 24-bit LE width-1 at 24..26, height-1 at 27..29
        if (b[12] == 'V' && b[13] == 'P' && b[14] == '8' && b[15] == 'X' && b.length >= 30) {
            int width = 1 + ((b[24] & 0xFF) | ((b[25] & 0xFF) << 8) | ((b[26] & 0xFF) << 16));
            int height = 1 + ((b[27] & 0xFF) | ((b[28] & 0xFF) << 8) | ((b[29] & 0xFF) << 16));
            return new int[] {width, height};
        }
        // VP8L (lossless): signature 0x2f at byte 20, 14-bit width-1 and height-1 packed at bytes 21..24
        if (b[12] == 'V' && b[13] == 'P' && b[14] == '8' && b[15] == 'L' && b.length >= 25 && (b[20] & 0xFF) == 0x2F) {
            int bits = (b[21] & 0xFF) | ((b[22] & 0xFF) << 8) | ((b[23] & 0xFF) << 16) | ((b[24] & 0xFF) << 24);
            int width = (bits & 0x3FFF) + 1;
            int height = ((bits >>> 14) & 0x3FFF) + 1;
            return new int[] {width, height};
        }
        // VP8 (lossy): keyframe start code 0x9d 0x01 0x2a at bytes 23..25, 14-bit LE width/height at 26..29
        if (b[12] == 'V' && b[13] == 'P' && b[14] == '8' && b[15] == ' ' && b.length >= 30 &&
            (b[23] & 0xFF) == 0x9D && (b[24] & 0xFF) == 0x01 && (b[25] & 0xFF) == 0x2A) {
            int width = ((b[26] & 0xFF) | ((b[27] & 0xFF) << 8)) & 0x3FFF;
            int height = ((b[28] & 0xFF) | ((b[29] & 0xFF) << 8)) & 0x3FFF;
            return new int[] {width, height};
        }
        return new int[0];
    }
}
