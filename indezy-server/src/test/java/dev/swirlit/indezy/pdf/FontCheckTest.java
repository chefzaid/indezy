package dev.swirlit.indezy.pdf;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class FontCheckTest {

    /** A bundled TrueType font, as if uploaded. */
    public static byte[] serif() {
        return PdfFonts.read(PdfFonts.SERIF_REGULAR);
    }

    public static byte[] serifBold() {
        return PdfFonts.read(PdfFonts.SERIF_BOLD);
    }

    /** The font with its OS/2 table's embedding flags set to {@code fsType}. */
    static byte[] withFsType(byte[] font, int fsType) {
        byte[] copy = font.clone();
        ByteBuffer buffer = ByteBuffer.wrap(copy);
        int tables = buffer.getShort(4) & 0xFFFF;
        for (int index = 0; index < tables; index++) {
            int record = 12 + index * 16;
            String tag = new String(copy, record, 4, StandardCharsets.US_ASCII);
            if (tag.equals("OS/2")) {
                int offset = buffer.getInt(record + 8);
                buffer.putShort(offset + 8, (short) fsType);
                return copy;
            }
        }
        throw new IllegalStateException("No OS/2 table");
    }

    @Test
    void acceptsAnEmbeddableTrueTypeFontAndNamesItsFamily() {
        assertThat(FontCheck.family(serif())).isEqualTo("Liberation Serif");
        // Preview and print, or editable: both may be embedded.
        assertThat(FontCheck.family(withFsType(serif(), 0x0004))).isEqualTo("Liberation Serif");
        assertThat(FontCheck.family(withFsType(serif(), 0x0008))).isEqualTo("Liberation Serif");
    }

    @Test
    void refusesWhatCannotBeEmbedded() {
        assertThatThrownBy(() -> FontCheck.family(withFsType(serif(), 0x0002))).hasMessageContaining("licence does not allow embedding");
        assertThatThrownBy(() -> FontCheck.family(withFsType(serif(), 0x0200))).hasMessageContaining("licence does not allow embedding");
        byte[] cff = serif();
        cff[0] = 'O';
        cff[1] = 'T';
        cff[2] = 'T';
        cff[3] = 'O';
        assertThatThrownBy(() -> FontCheck.family(cff)).hasMessageContaining("CFF outlines");
        assertThatThrownBy(() -> FontCheck.family("not a font".getBytes(StandardCharsets.UTF_8))).hasMessageContaining("not a font");
        assertThatThrownBy(() -> FontCheck.family(new byte[] {'O', 'T'})).hasMessageContaining("not a font");
    }

    /** Renames a TrueType SFNT table directory tag (e.g. "OS/2" -> "XXXX") so FontBox treats that table as absent. */
    private static byte[] renameTable(byte[] font, String fromTag, String toTag) {
        byte[] copy = font.clone();
        ByteBuffer buffer = ByteBuffer.wrap(copy);
        int tables = buffer.getShort(4) & 0xFFFF;
        for (int index = 0; index < tables; index++) {
            int record = 12 + index * 16;
            if (fromTag.equals(new String(copy, record, 4, StandardCharsets.US_ASCII))) {
                System.arraycopy(toTag.getBytes(StandardCharsets.US_ASCII), 0, copy, record, 4);
                return copy;
            }
        }
        throw new IllegalStateException("No " + fromTag + " table");
    }

    /** Finds the byte offset of a TrueType SFNT table in {@code font}. */
    private static int tableOffset(byte[] font, String tag) {
        ByteBuffer buffer = ByteBuffer.wrap(font);
        int tables = buffer.getShort(4) & 0xFFFF;
        for (int index = 0; index < tables; index++) {
            int record = 12 + index * 16;
            if (tag.equals(new String(font, record, 4, StandardCharsets.US_ASCII))) {
                return buffer.getInt(record + 8);
            }
        }
        throw new IllegalStateException("No " + tag + " table");
    }

    @Test
    void coversPrefixChecksMissingOs2MissingCmapMissingGlyphsAndMissingOrBlankFamilyName() {
        // Partial OTTO prefix branches
        assertThatThrownBy(() -> FontCheck.family(new byte[] {'O', 'X', 'T', 'O', 0})).hasMessageContaining("not a font");
        assertThatThrownBy(() -> FontCheck.family(new byte[] {'O', 'T', 'X', 'O', 0})).hasMessageContaining("not a font");
        assertThatThrownBy(() -> FontCheck.family(new byte[] {'O', 'T', 'T', 'X', 0})).hasMessageContaining("not a font");

        // Font without OS/2 table is accepted
        assertThat(FontCheck.family(renameTable(serif(), "OS/2", "XXXX"))).isEqualTo("Liberation Serif");

        // Font with 0 cmap subtables has no Unicode cmap lookup and is rejected
        byte[] noUnicodeCmap = serif();
        int cmapOff = tableOffset(noUnicodeCmap, "cmap");
        ByteBuffer.wrap(noUnicodeCmap).putShort(cmapOff + 2, (short) 0);
        assertThatThrownBy(() -> FontCheck.family(noUnicodeCmap))
            .hasMessageContaining("no Unicode letters");

        // Font whose Unicode cmap lacks required glyphs (empty format-4 sentinel subtable) is rejected
        byte[] emptyCmap = serif();
        int ecOff = tableOffset(emptyCmap, "cmap");
        ByteBuffer ecBuf = ByteBuffer.wrap(emptyCmap);
        int ecCount = ecBuf.getShort(ecOff + 2) & 0xFFFF;
        for (int i = 0; i < ecCount; i++) {
            int subOff = ecOff + ecBuf.getInt(ecOff + 4 + i * 8 + 4);
            int format = ecBuf.getShort(subOff) & 0xFFFF;
            if (format == 4) {
                ecBuf.putShort(subOff + 6, (short) 2);   // segCountX2 = 2 (1 sentinel segment)
                ecBuf.putShort(subOff + 14, (short) 0xFFFF); // endCode[0]
                ecBuf.putShort(subOff + 16, (short) 0);      // reservedPad
                ecBuf.putShort(subOff + 18, (short) 0xFFFF); // startCode[0]
                ecBuf.putShort(subOff + 20, (short) 1);      // idDelta[0]
                ecBuf.putShort(subOff + 22, (short) 0);      // idRangeOffset[0]
            } else if (format == 12) {
                ecBuf.putInt(subOff + 12, 0); // nGroups = 0
            }
        }
        assertThatThrownBy(() -> FontCheck.family(emptyCmap)).hasMessageContaining("lacks letters");

        // Font with 0 name records has null fontFamily and falls back to "Custom"
        byte[] emptyNameTable = serif();
        int emptyNameOff = tableOffset(emptyNameTable, "name");
        ByteBuffer.wrap(emptyNameTable).putShort(emptyNameOff + 2, (short) 0);
        assertThat(FontCheck.family(emptyNameTable)).isEqualTo("Custom");

        // Font with blank family name records falls back to "Custom"
        byte[] blankName = serif();
        int nameOff = tableOffset(blankName, "name");
        ByteBuffer nameBuf = ByteBuffer.wrap(blankName);
        int records = nameBuf.getShort(nameOff + 2) & 0xFFFF;
        int strOffset = nameOff + (nameBuf.getShort(nameOff + 4) & 0xFFFF);
        for (int i = 0; i < records; i++) {
            int rec = nameOff + 6 + i * 12;
            int platformId = nameBuf.getShort(rec) & 0xFFFF;
            int nameId = nameBuf.getShort(rec + 6) & 0xFFFF;
            int len = nameBuf.getShort(rec + 8) & 0xFFFF;
            int off = nameBuf.getShort(rec + 10) & 0xFFFF;
            if (nameId == 1) {
                for (int b = 0; b < len; b++) {
                    blankName[strOffset + off + b] = (platformId == 3 || platformId == 0) ? (b % 2 == 0 ? (byte) 0 : (byte) ' ') : (byte) ' ';
                }
            }
        }
        assertThat(FontCheck.family(blankName)).isEqualTo("Custom");
    }
}
