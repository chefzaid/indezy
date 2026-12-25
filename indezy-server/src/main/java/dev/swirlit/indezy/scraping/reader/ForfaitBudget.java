package dev.swirlit.indezy.scraping.reader;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses fixed-price project budget strings ("1 000 € à 10 000 €", "Moins de 500 €", "Plus de 10 000 €"). */
final class ForfaitBudget {

    record Range(Integer min, Integer max) {
        static final Range NONE = new Range(null, null);
    }

    private static final String AMOUNT = "\\d(?:[ .,']?\\d){0,12}";
    private static final Pattern NUMBER = Pattern.compile(AMOUNT);
    private static final Pattern LESS_THAN = Pattern.compile("(?:moins de|<|jusqu['’]a|up to) ?(" + AMOUNT + ")",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern MORE_THAN = Pattern.compile("(?:plus de|>|a partir de|from|>=) ?(" + AMOUNT + ")",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern BETWEEN = Pattern.compile("(" + AMOUNT + ") ?(?:€|eur)? ?(?:a|-|–|to) ?(" + AMOUNT + ")",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private ForfaitBudget() {
    }

    static Range parse(String text) {
        if (text == null || text.isBlank()) {
            return Range.NONE;
        }
        String normalized = text.replaceAll("[\\s\\u00A0\\u202F]+", " ").replace('à', 'a').replace('À', 'A').strip();
        Matcher between = BETWEEN.matcher(normalized);
        if (between.find()) {
            Integer low = integer(between.group(1));
            Integer high = integer(between.group(2));
            return low != null || high != null ? new Range(low, high) : Range.NONE;
        }
        Matcher less = LESS_THAN.matcher(normalized);
        if (less.find()) {
            Integer max = integer(less.group(1));
            return max != null ? new Range(null, max) : Range.NONE;
        }
        Matcher more = MORE_THAN.matcher(normalized);
        if (more.find()) {
            Integer min = integer(more.group(1));
            return min != null ? new Range(min, null) : Range.NONE;
        }
        String lower = normalized.toLowerCase(Locale.ROOT);
        if (lower.contains("€") || lower.contains("eur") || lower.contains("budget")) {
            Matcher single = NUMBER.matcher(normalized);
            if (single.find()) {
                Integer value = integer(single.group());
                return value != null ? new Range(value, value) : Range.NONE;
            }
        }
        return Range.NONE;
    }

    private static Integer integer(String raw) {
        if (raw == null) {
            return null;
        }
        String digits = raw.replaceAll("[\\s\\u00A0\\u202F]", "");
        int decimal = Math.max(digits.lastIndexOf('.'), digits.lastIndexOf(','));
        if (decimal > 0 && digits.length() - decimal <= 3) {
            digits = digits.substring(0, decimal);
        }
        digits = digits.replaceAll("[^0-9]", "");
        if (digits.isEmpty() || digits.length() > 8) {
            return null;
        }
        int value = Integer.parseInt(digits);
        return value > 0 ? value : null;
    }
}
