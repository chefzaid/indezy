package dev.swirlit.indezy.service;

import dev.swirlit.indezy.util.TextEmails;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Pure sender, display-name, domain, webmail and subject parsing utilities used by {@link InboxWatcherService}.
 */
final class InboxEmailMatcherHelper {

    /** The original sender of an email forwarded by hand: the first "From:" or "De :" line of the forwarded message. */
    private static final Pattern FORWARDED_FROM = Pattern.compile("(?im)^[>\\s*]*+(?:from|de)\\s*+:\\s*+(.+)$");
    /** Public mailbox providers: a sender's domain there says nothing of their company. */
    private static final Set<String> WEBMAIL = Set.of("gmail.com", "googlemail.com", "icloud.com", "me.com", "orange.fr", "wanadoo.fr",
        "free.fr", "sfr.fr", "neuf.fr", "laposte.net", "bbox.fr", "aol.com", "proton.me", "protonmail.com", "pm.me", "zoho.com",
        "yandex.com", "mail.com");
    private static final Set<String> WEBMAIL_PREFIXES = Set.of("outlook", "hotmail", "live", "msn", "yahoo", "gmx", "ymail");
    /** The labels a country's registry puts under its code before the company's own: {@code co} of {@code acme.co.uk}. */
    private static final Set<String> SECOND_LEVELS = Set.of("co", "com", "org", "net", "gov", "gouv", "ac", "edu", "asso");

    private InboxEmailMatcherHelper() {
    }

    /** The company a domain names: {@code Acme} of {@code mail.acme.fr} or {@code acme.co.uk}. */
    static String companyName(String domain) {
        String[] labels = domain.split("\\.");
        int at = labels.length >= 2 ? labels.length - 2 : 0;
        if (labels.length >= 3 && labels[labels.length - 1].length() == 2 && SECOND_LEVELS.contains(labels[at])) {
            at--;
        }
        String label = labels[at];
        return label.isEmpty() ? domain : Character.toUpperCase(label.charAt(0)) + label.substring(1);
    }

    /**
     * The first and last names the header's display name gives the sender ("Léa Morel" of {@code Léa Morel <lea.morel@kappa.fr>},
     * accents kept); none when the header names someone else's address, or no first and last name (a role, a single word).
     */
    static Optional<String[]> displayName(String header, String sender) {
        int open = header == null || sender == null ? -1 : header.indexOf('<');
        if (open <= 0 || !header.substring(open).toLowerCase(Locale.ROOT).contains("<" + sender + ">")) {
            return Optional.empty();
        }
        String[] words = header.substring(0, open).strip().replaceAll("(?:^\")|(?:\"$)", "").strip().split("\\s+");
        if (words.length < 2 || Arrays.stream(words).anyMatch(word -> !word.matches("\\p{L}++(?:['-]\\p{L}++)*+"))) {
            return Optional.empty();
        }
        return Optional.of(new String[] {words[0], String.join(" ", Arrays.asList(words).subList(1, words.length))});
    }

    /**
     * The first and last names an address's local part spells ("Jean", "Dupont" from {@code jean.dupont} or
     * {@code jean_dupont}, "Jean-Pierre" kept whole); a role or anything else ({@code recrutement}, {@code jdupont42})
     * as it is, with no last name.
     */
    static String[] name(String local) {
        String[] parts = local.split("[._]");
        if (parts.length < 2 || Arrays.stream(parts).anyMatch(part -> !part.matches("\\p{L}++(?:-\\p{L}++)*+"))) {
            return new String[] {local, null};
        }
        List<String> named = Arrays.stream(parts).map(InboxEmailMatcherHelper::capitalized).toList();
        return new String[] {named.getFirst(), String.join(" ", named.subList(1, named.size()))};
    }

    /** "Jean-Pierre" from "jean-pierre". */
    private static String capitalized(String part) {
        return Arrays.stream(part.split("-")).map(word -> word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1))
            .collect(Collectors.joining("-"));
    }

    /** "acme.example" from "https://www.Acme.example/". */
    static String bare(String domain) {
        String host = domain.strip().toLowerCase(Locale.ROOT).replaceFirst("^[a-z]+://", "");
        int slash = host.indexOf('/');
        host = slash < 0 ? host : host.substring(0, slash);
        return host.startsWith("www.") ? host.substring(4) : host;
    }

    /** Whether {@code domain} is a public mailbox provider's, shared by people of every company. */
    static boolean webmail(String domain) {
        String name = domain.toLowerCase(Locale.ROOT);
        return WEBMAIL.contains(name) || WEBMAIL_PREFIXES.stream().anyMatch(prefix -> name.startsWith(prefix + "."));
    }

    /** Resolves both the sender's email address and the header line carrying their display name (including forwarded headers). */
    static InboxWatcherService.Sender resolveSender(String from, String text, String memberEmail) {
        String envelope = first(from);
        if (envelope != null && !envelope.equalsIgnoreCase(Objects.toString(memberEmail, "").strip())) {
            return new InboxWatcherService.Sender(envelope, from);
        }
        Matcher line = FORWARDED_FROM.matcher(Objects.toString(text, ""));
        while (line.find()) {
            String rawLine = line.group(1);
            String found = first(rawLine);
            if (found != null && !found.equalsIgnoreCase(Objects.toString(memberEmail, "").strip())) {
                return new InboxWatcherService.Sender(found, rawLine);
            }
        }
        return new InboxWatcherService.Sender(null, from);
    }

    static String sender(String from, String text, String memberEmail) {
        return resolveSender(from, text, memberEmail).address();
    }

    static String stripReplyPrefixes(String subject) {
        String text = subject.strip();
        while (true) {
            String lower = text.toLowerCase(Locale.ROOT);
            int prefixLen = lower.startsWith("fwd") ? 3 :
                (lower.startsWith("re") || lower.startsWith("tr") || lower.startsWith("fw") ? 2 : 0);
            if (prefixLen == 0) {
                return text;
            }
            int i = prefixLen;
            while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
                i++;
            }
            if (i < text.length() && text.charAt(i) == ':') {
                text = text.substring(i + 1).stripLeading();
            } else {
                return text;
            }
        }
    }

    static String first(String value) {
        return TextEmails.first(Objects.toString(value, ""))
            .map(address -> address.toLowerCase(Locale.ROOT))
            .orElse(null);
    }

    static String cut(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
