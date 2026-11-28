package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.enums.DossierStyle;

/**
 * How a dossier looks: its layout, its accent colour ({@code #RRGGBB}, or none for black) and the photo it shows (a PNG
 * or a JPEG, none when it shows none).
 */
public record DossierLook(DossierStyle style, String accent, byte[] photo) {

    public static final DossierLook CLASSIC = new DossierLook(DossierStyle.CLASSIC, null);

    public DossierLook {
        style = style == null ? DossierStyle.CLASSIC : style;
        accent = accent != null && accent.matches("#[0-9A-Fa-f]{6}") ? accent.toUpperCase(java.util.Locale.ROOT) : null;
        photo = photo == null || photo.length == 0 ? null : photo.clone();
    }

    public DossierLook(DossierStyle style, String accent) {
        this(style, accent, null);
    }

    @Override
    public byte[] photo() {
        return photo == null ? null : photo.clone();
    }

    boolean hasPhoto() {
        return photo != null;
    }

    /**
     * The image a {@code data:image/...;base64,...} URL holds, as the account keeps its photo, drawn again as a PNG so the
     * PDF and the Word document take it whatever it was sent as; empty when it cannot be read (a WebP, say).
     */
    public static byte[] photo(String dataUrl) {
        if (dataUrl == null || !dataUrl.matches("(?s)data:image/[a-z0-9.+-]+;base64,.+")) {
            return new byte[0];
        }
        try {
            byte[] bytes = java.util.Base64.getDecoder().decode(dataUrl.substring(dataUrl.indexOf(',') + 1).strip());
            java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
            if (image == null) {
                return new byte[0];
            }
            java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(image, "png", png);
            return png.toByteArray();
        } catch (IllegalArgumentException | java.io.IOException e) {
            return new byte[0];
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof DossierLook look && look.style == style && java.util.Objects.equals(look.accent, accent) &&
            java.util.Arrays.equals(look.photo, photo);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(style, accent) * 31 + java.util.Arrays.hashCode(photo);
    }

    @Override
    public String toString() {
        return "DossierLook[" + style + ", " + accent + (photo == null ? "" : ", photo") + "]";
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
