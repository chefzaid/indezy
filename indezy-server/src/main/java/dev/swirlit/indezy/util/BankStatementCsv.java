package dev.swirlit.indezy.util;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The credits of a bank statement exported as CSV, as French and European business banks write them (see
 * docs/features.md#bank-reconciliation): a separator among {@code ;}, {@code ,} and tab, lines before the header
 * skipped, multi-line quoted cells supported, a date (or ISO/datetime timestamp) column, one or more label/counterparty/
 * reference columns, an optional credit/debit side column, and either one amount column (credits positive) or a credit
 * and a debit column; amounts with a decimal comma or point, spaces and currency markers ({@code €}, {@code $},
 * {@code £}, EUR, USD, GBP, CHF).
 */
public final class BankStatementCsv {

    /** At most this many rows are read. */
    public static final int MAX_LINES = 5000;

    private static final List<DateTimeFormatter> DATES = Stream.of("dd/MM/uuuu", "dd-MM-uuuu", "dd.MM.uuuu", "dd/MM/uu", "uuuu-MM-dd", "d/M/uuuu")
        .map(pattern -> DateTimeFormatter.ofPattern(pattern).withResolverStyle(ResolverStyle.STRICT)).toList();
    private static final Set<String> DEBIT_MARKERS = Set.of("debit", "deb", "out", "sortant", "sortie", "d", "withdrawal", "expense");
    private static final Set<String> CREDIT_MARKERS = Set.of("credit", "cred", "in", "entrant", "entree", "c", "deposit", "income");

    private BankStatementCsv() {
    }

    /** A credit on the account: its day, its label as the bank wrote it, its amount. */
    public record Credit(LocalDate date, String label, BigDecimal amount) {
    }

    /** The statement's credits in its order; none when no header with a date, a label and an amount is found. */
    public static List<Credit> credits(String content) {
        List<Credit> credits = new ArrayList<>();
        if (content == null) {
            return credits;
        }
        List<String> rows = splitRows(content.replace("﻿", ""));
        int header = -1;
        char separator = ';';
        Columns columns = null;
        for (int index = 0; index < Math.min(rows.size(), 30) && columns == null; index++) {
            char candidate = separatorOf(rows.get(index));
            Columns found = Columns.of(fields(rows.get(index), candidate));
            if (found != null) {
                header = index;
                separator = candidate;
                columns = found;
            }
        }
        if (columns == null) {
            return credits;
        }
        for (int index = header + 1; index < Math.min(rows.size(), MAX_LINES); index++) {
            String row = rows.get(index);
            if (row.isBlank()) {
                continue;
            }
            List<String> fields = fields(row, separator);
            LocalDate date = date(at(fields, columns.date()));
            String side = columns.side() >= 0 ? TextFolding.words(at(fields, columns.side())) : "";
            if (!side.isEmpty() && DEBIT_MARKERS.contains(side)) {
                continue;
            }
            BigDecimal amount = columns.amount() >= 0 ? amount(at(fields, columns.amount())) : amount(at(fields, columns.credit()));
            if (amount != null && amount.signum() < 0) {
                if (columns.amount() < 0 || (!side.isEmpty() && CREDIT_MARKERS.contains(side))) {
                    amount = amount.negate();
                } else {
                    continue;
                }
            }
            if (date != null && amount != null && amount.signum() > 0) {
                credits.add(new Credit(date, combinedLabel(fields, columns), amount));
            }
        }
        return credits;
    }

    private static String combinedLabel(List<String> fields, Columns columns) {
        List<String> parts = new ArrayList<>();
        for (int column : columns.labelColumns()) {
            String part = at(fields, column).replaceAll("[\\r\\n]+", " ").strip();
            if (!part.isEmpty() && parts.stream().noneMatch(existing -> existing.equalsIgnoreCase(part))) {
                parts.add(part);
            }
        }
        return String.join(" — ", parts);
    }

    /** Splits CSV text into logical rows while keeping newlines inside double-quoted cells intact. */
    static List<String> splitRows(String text) {
        List<String> rows = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int index = 0; index < text.length() && rows.size() < MAX_LINES + 1; index++) {
            char character = text.charAt(index);
            if (character == '"') {
                current.append(character);
                if (quoted && index + 1 < text.length() && text.charAt(index + 1) == '"') {
                    current.append('"');
                    index++;
                } else {
                    quoted = !quoted;
                }
            } else if ((character == '\n' || character == '\r') && !quoted) {
                if (character == '\r' && index + 1 < text.length() && text.charAt(index + 1) == '\n') {
                    index++;
                }
                rows.add(current.toString());
                current.setLength(0);
            } else {
                current.append(character);
            }
        }
        if (!current.isEmpty() && rows.size() < MAX_LINES + 1) {
            rows.add(current.toString());
        }
        return rows;
    }

    /** The column of each value: date, combined label columns, amount/credit, and optional side (credit/debit). */
    private record Columns(int date, List<Integer> labelColumns, int amount, int credit, int side) {

        static Columns of(List<String> headers) {
            int date = -1;
            int label = -1;
            int counterparty = -1;
            int reference = -1;
            int amount = -1;
            int credit = -1;
            int side = -1;
            for (int index = 0; index < headers.size(); index++) {
                String header = TextFolding.words(headers.get(index));
                if (date < 0 && header.startsWith("date")) {
                    date = index;
                } else if (side < 0 && (header.equals("sens") || header.equals("side") || header.equals("direction") ||
                    header.equals("type") || header.equals("credit debit") || header.equals("debit credit"))) {
                    side = index;
                } else if (counterparty < 0 && (header.startsWith("contrepartie") || header.startsWith("counterparty") ||
                    header.startsWith("tiers") || header.startsWith("beneficiaire") || header.equals("nom") || header.equals("name"))) {
                    counterparty = index;
                } else if (reference < 0 && (header.startsWith("reference") || header.startsWith("communication"))) {
                    reference = index;
                } else if (label < 0 && (header.startsWith("libelle") || header.startsWith("label") || header.startsWith("description") ||
                    header.startsWith("intitule") || header.startsWith("detail") || header.startsWith("motif") || header.startsWith("operation"))) {
                    label = index;
                } else if (amount < 0 && (header.startsWith("montant") || header.startsWith("amount"))) {
                    amount = index;
                } else if (credit < 0 && header.startsWith("credit")) {
                    credit = index;
                }
            }
            List<Integer> labels = new ArrayList<>();
            if (counterparty >= 0) {
                labels.add(counterparty);
            }
            if (label >= 0) {
                labels.add(label);
            }
            if (reference >= 0) {
                labels.add(reference);
            }
            return date >= 0 && !labels.isEmpty() && (amount >= 0 || credit >= 0) ? new Columns(date, List.copyOf(labels), amount, credit, side) : null;
        }
    }

    private static char separatorOf(String line) {
        long semicolons = line.chars().filter(character -> character == ';').count();
        long tabs = line.chars().filter(character -> character == '\t').count();
        long commas = line.chars().filter(character -> character == ',').count();
        if (semicolons >= tabs && semicolons >= commas && semicolons > 0) {
            return ';';
        }
        return tabs >= commas && tabs > 0 ? '\t' : ',';
    }

    /** The fields of a line, double quotes honoured. */
    static List<String> fields(String line, char separator) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int index = 0; index < line.length(); index++) {
            char character = line.charAt(index);
            if (character == '"') {
                if (quoted && index + 1 < line.length() && line.charAt(index + 1) == '"') {
                    current.append('"');
                    index++;
                } else {
                    quoted = !quoted;
                }
            } else if (character == separator && !quoted) {
                fields.add(current.toString().strip());
                current.setLength(0);
            } else {
                current.append(character);
            }
        }
        fields.add(current.toString().strip());
        return fields;
    }

    private static String at(List<String> fields, int index) {
        return index >= 0 && index < fields.size() ? fields.get(index) : "";
    }

    /** A day in one of the statement formats (including ISO/datetime timestamps from Qonto, Shine, Wise, Revolut); null when none reads it. */
    static LocalDate date(String text) {
        String value = text.strip();
        if (value.isEmpty()) {
            return null;
        }
        // Strip trailing ISO or space-separated time portion ("2026-10-15T14:23:00Z", "2026-10-15 14:23:00", "15/10/2026 09:12").
        int sep = value.indexOf('T');
        if (sep < 0) {
            sep = value.indexOf(' ');
        }
        String dayPart = sep > 0 ? value.substring(0, sep) : value;
        for (DateTimeFormatter format : DATES) {
            try {
                return LocalDate.parse(dayPart, format);
            } catch (DateTimeParseException notThisOne) {
                // The next format may read it.
            }
        }
        return null;
    }

    /** An amount with a decimal comma or point, spaces, a sign and a currency marker (€, $, £, EUR, USD, GBP, CHF); null when it is not one. */
    static BigDecimal amount(String text) {
        String value = text.replaceAll("(?i)[\\s  €$£]|EUR|USD|GBP|CHF", "").replace("+", "");
        if (value.isEmpty()) {
            return null;
        }
        int comma = value.lastIndexOf(',');
        int point = value.lastIndexOf('.');
        if (comma > point) {
            value = value.replace(".", "").replace(',', '.');
        } else if (point > comma && comma >= 0) {
            value = value.replace(",", "");
        }
        try {
            return new BigDecimal(value.toUpperCase(Locale.ROOT));
        } catch (NumberFormatException notAnAmount) {
            return null;
        }
    }
}
