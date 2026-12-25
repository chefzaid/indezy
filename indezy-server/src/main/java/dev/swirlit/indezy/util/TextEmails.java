package dev.swirlit.indezy.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Linear-time email address finder without backtracking regular expressions.
 */
public final class TextEmails {

    /** A matched email address and its half-open span {@code [start, end)} in the source string. */
    public record Span(int start, int end, String value) {
    }

    private TextEmails() {
    }

    /** Finds all email addresses in {@code text} in a single linear pass. */
    public static List<Span> findAll(String text) {
        if (text == null || text.isEmpty() || text.indexOf('@') < 0) {
            return List.of();
        }
        List<Span> spans = new ArrayList<>();
        int length = text.length();
        int searchFrom = 0;
        while (searchFrom < length) {
            int at = text.indexOf('@', searchFrom);
            if (at < 0) {
                break;
            }
            int start = at;
            while (start > 0 && isLocalChar(text.charAt(start - 1))) {
                start--;
            }
            int end = at + 1;
            while (end < length && isDomainChar(text.charAt(end))) {
                end++;
            }
            while (end > at + 1 && (text.charAt(end - 1) == '.' || text.charAt(end - 1) == '-')) {
                end--;
            }
            if (isValidMatch(text, start, at, end)) {
                spans.add(new Span(start, end, text.substring(start, end)));
                searchFrom = end;
            } else {
                searchFrom = at + 1;
            }
        }
        return spans;
    }

    /** Whether {@code text} contains at least one email address. */
    public static boolean contains(String text) {
        return !findAll(text).isEmpty();
    }

    /** The first email address found in {@code text}, if any. */
    public static Optional<String> first(String text) {
        List<Span> found = findAll(text);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.getFirst().value());
    }

    /** Replaces every email address in {@code text} with a single space. */
    public static String strip(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        List<Span> found = findAll(text);
        if (found.isEmpty()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        int cursor = 0;
        for (Span span : found) {
            out.append(text, cursor, span.start()).append(' ');
            cursor = span.end();
        }
        out.append(text, cursor, text.length());
        return out.toString();
    }

    private static boolean isValidMatch(String text, int start, int at, int end) {
        if (start >= at || end <= at + 1) {
            return false;
        }
        if (start > 0 && Character.isLetterOrDigit(text.charAt(start - 1))) {
            return false;
        }
        if (end < text.length() && Character.isLetterOrDigit(text.charAt(end))) {
            return false;
        }
        String domain = text.substring(at + 1, end);
        int lastDot = domain.lastIndexOf('.');
        if (lastDot <= 0 || domain.length() - lastDot < 3 || domain.contains("..")) {
            return false;
        }
        for (int i = lastDot + 1; i < domain.length(); i++) {
            char c = domain.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9'))) {
                return false;
            }
        }
        return domain.charAt(0) != '.' && domain.charAt(0) != '-';
    }

    private static boolean isLocalChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') ||
            c == '.' || c == '_' || c == '%' || c == '+' || c == '-' || c == '\'';
    }

    private static boolean isDomainChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '.' || c == '-';
    }
}
