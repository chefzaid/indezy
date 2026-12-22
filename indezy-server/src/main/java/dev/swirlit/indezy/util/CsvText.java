package dev.swirlit.indezy.util;

import java.util.Arrays;
import java.util.stream.Collectors;

/** CSV rows that spreadsheets open as written: fields quoted when needed, and typed text never read as a formula. */
public final class CsvText {

    private CsvText() {
    }

    /** A row of fields joined by the separator, each quoted when it holds the separator, a quote or a line break. */
    public static String row(String separator, String... fields) {
        return Arrays.stream(fields).map(field -> quoted(field, separator)).collect(Collectors.joining(separator));
    }

    private static final String FORMULA_PREFIXES = "=+-@\t\r\n";

    /**
     * Typed text, prefixed with an apostrophe when a spreadsheet would read it as a formula (starts with {@code =},
     * {@code +}, {@code -}, {@code @}, a tab, a carriage return, a line feed, or leading whitespace followed by one of
     * those characters), so a client named {@code =HYPERLINK(...)} or {@code " =CMD"} stays plain text.
     */
    public static String text(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        if (FORMULA_PREFIXES.indexOf(value.charAt(0)) >= 0) {
            return "'" + value;
        }
        String stripped = value.stripLeading();
        if (!stripped.isEmpty() && FORMULA_PREFIXES.indexOf(stripped.charAt(0)) >= 0) {
            return "'" + value;
        }
        return value;
    }

    private static String quoted(String field, String separator) {
        if (field == null) {
            return "";
        }
        if (field.contains(separator) || field.contains("\"") || field.contains("\n") || field.contains("\r")) {
            return "\"" + field.replace("\"", "\"\"") + "\"";
        }
        return field;
    }
}
