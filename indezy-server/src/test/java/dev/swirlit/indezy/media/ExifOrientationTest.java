package dev.swirlit.indezy.media;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class ExifOrientationTest {

    private static byte[] jpegWithExif(boolean littleEndian, int tag, int orientation, int extraLeadingSegment) {
        ByteBuffer tiff = ByteBuffer.allocate(34).order(littleEndian ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        tiff.put(littleEndian ? new byte[] {'I', 'I'} : new byte[] {'M', 'M'});
        tiff.putShort((short) 42);
        tiff.putInt(8);
        tiff.putShort((short) 2); // 2 entries: dummy + target
        // Entry 0: unrelated tag 0x010F
        tiff.putShort((short) 0x010F);
        tiff.putShort((short) 3);
        tiff.putInt(1);
        tiff.putShort((short) 0);
        tiff.putShort((short) 0);
        // Entry 1: target tag
        tiff.putShort((short) tag);
        tiff.putShort((short) 3);
        tiff.putInt(1);
        tiff.putShort((short) orientation);
        tiff.putShort((short) 0);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0xFF);
        out.write(0xD8);
        if (extraLeadingSegment > 0) {
            out.write(0xFF);
            out.write(0xE0); // APP0
            out.write(0x00);
            out.write(2 + extraLeadingSegment);
            for (int i = 0; i < extraLeadingSegment; i++) {
                out.write(0x00);
            }
        }
        byte[] tiffBytes = tiff.array();
        int app1Len = 2 + 6 + tiffBytes.length;
        out.write(0xFF);
        out.write(0xE1);
        out.write((app1Len >> 8) & 0xFF);
        out.write(app1Len & 0xFF);
        out.writeBytes("Exif\0\0".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(tiffBytes);
        return out.toByteArray();
    }

    @Test
    void readsLittleAndBigEndianOrientationsAndSkipsPrecedingSegments() {
        assertThat(ExifOrientation.of(jpegWithExif(true, 0x0112, 6, 4))).isEqualTo(6);
        assertThat(ExifOrientation.of(jpegWithExif(false, 0x0112, 8, 0))).isEqualTo(8);
        // Out-of-range orientation values fall back to NORMAL (1)
        assertThat(ExifOrientation.of(jpegWithExif(true, 0x0112, 0, 0))).isEqualTo(ExifOrientation.NORMAL);
        assertThat(ExifOrientation.of(jpegWithExif(true, 0x0112, 9, 0))).isEqualTo(ExifOrientation.NORMAL);
        // Missing orientation tag falls back to NORMAL
        assertThat(ExifOrientation.of(jpegWithExif(true, 0x011A, 6, 0))).isEqualTo(ExifOrientation.NORMAL);
    }

    @Test
    void returnsNormalForTruncatedNonExifStartOfScanAndCorruptDirectories() {
        // Too short / non-marker
        assertThat(ExifOrientation.of(new byte[] {(byte) 0xFF, (byte) 0xD8})).isEqualTo(1);
        assertThat(ExifOrientation.of(new byte[] {(byte) 0xFF, (byte) 0xD8, 0x00, 0x00, 0x00, 0x00})).isEqualTo(1);
        // Start-of-scan (0xDA) stops scanning
        assertThat(ExifOrientation.of(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xDA, 0x00, 0x04})).isEqualTo(1);
        // Invalid segment length < 2
        assertThat(ExifOrientation.of(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1, 0x00, 0x01})).isEqualTo(1);
        // APP1 without Exif header
        assertThat(ExifOrientation.of(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1, 0x00, 0x08, 'X', 'M', 'P', 0, 0, 0})).isEqualTo(1);
        // APP1 Exif truncated before 8-byte TIFF header
        assertThat(ExifOrientation.of(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1, 0x00, 0x0A, 'E', 'x', 'i', 'f', 0, 0, 'I', 'I'})).isEqualTo(1);
        // APP1 Exif with directory offset past end
        assertThat(ExifOrientation.of(new byte[] {
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1, 0x00, 0x10, 'E', 'x', 'i', 'f', 0, 0,
            'M', 'M', 0, 42, 0, 0, 0, 99
        })).isEqualTo(1);
        // APP1 Exif with directory entry truncated
        assertThat(ExifOrientation.of(new byte[] {
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1, 0x00, 0x14, 'E', 'x', 'i', 'f', 0, 0,
            'M', 'M', 0, 42, 0, 0, 0, 8, 0, 3, 0, 0
        })).isEqualTo(1);
        // APP1 truncated before 6-byte Exif header finishes
        assertThat(ExifOrientation.of(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1, 0x00, 0x08, 'E', 'x'})).isEqualTo(1);
        // TIFF header starting with 'I' followed by non-'I' (falls back to big-endian)
        assertThat(ExifOrientation.of(new byte[] {
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1, 0x00, 0x12, 'E', 'x', 'i', 'f', 0, 0,
            'I', 'X', 0, 42, 0, 0, 0, 8, 0, 0
        })).isEqualTo(1);
        // TIFF negative IFD offset (directory < start)
        assertThat(ExifOrientation.of(new byte[] {
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1, 0x00, 0x10, 'E', 'x', 'i', 'f', 0, 0,
            'M', 'M', 0, 42, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF
        })).isEqualTo(1);
    }
}
