package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.enums.DossierStyle;

/** How a dossier looks: its layout and its accent colour ({@code #RRGGBB}, or none for black). */
public record DossierLook(DossierStyle style, String accent) {

    public static final DossierLook CLASSIC = new DossierLook(DossierStyle.CLASSIC, null);

    public DossierLook {
        style = style == null ? DossierStyle.CLASSIC : style;
        accent = accent != null && accent.matches("#[0-9A-Fa-f]{6}") ? accent.toUpperCase(java.util.Locale.ROOT) : null;
    }

    boolean compact() {
        return style == DossierStyle.COMPACT;
    }

    boolean modern() {
        return style == DossierStyle.MODERN;
    }

    /** The modern layout's column background: the accent faded nearly to white, or a light grey without one. */
    String tint() {
        if (accent == null) {
            return "#EEF1F4";
        }
        int rgb = Integer.parseInt(accent.substring(1), 16);
        int red = fade(rgb >> 16 & 0xFF);
        int green = fade(rgb >> 8 & 0xFF);
        int blue = fade(rgb & 0xFF);
        return String.format("#%02X%02X%02X", red, green, blue);
    }

    /** One channel of a colour mixed 12% with 88% white. */
    private static int fade(int channel) {
        return Math.round(channel * 0.12f + 255 * 0.88f);
    }
}
