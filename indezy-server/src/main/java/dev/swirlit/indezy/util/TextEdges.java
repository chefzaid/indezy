package dev.swirlit.indezy.util;

/**
 * Trims a text's edges of given characters in one pass, where a regular expression such as {@code [-,]+$} would try
 * again from every character of a long run (super-linear on hostile input).
 */
public final class TextEdges {

    /** The characters {@code \s} matches in a Java regular expression. */
    public static final String WHITESPACE = " \t\n\u000B\f\r";

    private TextEdges() {
    }

    /** {@code text} without the characters of {@code chars} at its end. */
    public static String stripEnd(String text, String chars) {
        int end = text.length();
        while (end > 0 && chars.indexOf(text.charAt(end - 1)) >= 0) {
            end--;
        }
        return text.substring(0, end);
    }

    /** {@code text} without the characters of {@code chars} at its start and its end. */
    public static String strip(String text, String chars) {
        String end = stripEnd(text, chars);
        int start = 0;
        while (start < end.length() && chars.indexOf(end.charAt(start)) >= 0) {
            start++;
        }
        return end.substring(start);
    }

    /** {@code text} up to the first of the characters of {@code chars}, the whole of it without one. */
    public static String upToAny(String text, String chars) {
        for (int index = 0; index < text.length(); index++) {
            if (chars.indexOf(text.charAt(index)) >= 0) {
                return text.substring(0, index);
            }
        }
        return text;
    }
}
