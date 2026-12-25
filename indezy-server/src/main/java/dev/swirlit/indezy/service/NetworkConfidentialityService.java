package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ProfileExperience;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProfileExperienceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.TextFolding;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The confidentiality check before a post, draft, edit or message goes out (see docs/features.md#member-network):
 * detects workspace clients, ESNs, contacts (full name, standalone last name, email, phone), client SIREN/domain,
 * past CV employers, and generic PII (emails, French phone numbers, IBANs, SIRET/SIREN numbers).
 * It only reads: the member decides to anonymize or to publish anyway.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class NetworkConfidentialityService {

    /** Shorter names match too many words to be told. */
    static final int MIN_NAME = 3;
    /** Minimum standalone last name length to avoid false positives on very short surnames. */
    static final int MIN_LAST_NAME = 4;

    private static final Pattern FRENCH_PHONE_PATTERN = Pattern.compile("(?<![\\p{L}\\p{N}])(?:\\+33[\\s.-]?|0033[\\s.-]?|0)[1-9](?:[\\s.-]?\\d{2}){4}(?![\\p{L}\\p{N}])");
    private static final Pattern IBAN_PATTERN = Pattern.compile("(?<![\\p{L}\\p{N}])[A-Z]{2}\\d{2}(?:[\\s-]?[A-Z0-9]{4}){3,7}(?:[\\s-]?[A-Z0-9]{1,4})?(?![\\p{L}\\p{N}])");
    private static final Pattern SIRET_PATTERN = Pattern.compile("(?<![\\p{L}\\p{N}])\\d{3}[\\s.]?\\d{3}[\\s.]?\\d{3}[\\s.]?\\d{5}(?![\\p{L}\\p{N}])");
    private static final Pattern LABELED_SIREN_PATTERN = Pattern.compile(
        "(?i)(?:siren|siret)(?:\\s{0,3}:\\s{0,3}|\\s{1,3})(\\d{3}[\\s.]?\\d{3}[\\s.]?\\d{3}(?:[\\s.]?\\d{5})?)(?![\\p{L}\\p{N}])");

    private final NetworkService network;
    private final UserRepository users;
    private final FreelanceRepository freelances;
    private final ClientRepository clients;
    private final ContactRepository contacts;
    private ProfileExperienceRepository experiences;

    @Autowired(required = false)
    void setExperiences(ProfileExperienceRepository experienceRepository) {
        this.experiences = experienceRepository;
    }

    public List<NetworkDtos.ConfidentialMatch> check(Long userId, String text) {
        network.requireMember(userId);
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String email = users.findById(userId).map(User::getEmail).orElse(null);
        Long workspace = email == null ? null : freelances.findByEmail(email).map(freelance -> freelance.getId()).orElse(null);
        String folded = foldKeepingLength(text);
        Map<String, NetworkDtos.ConfidentialMatch> found = new LinkedHashMap<>();
        boolean[] taken = new boolean[text.length()];

        if (workspace != null) {
            List<Candidate> candidates = new ArrayList<>();
            for (Client client : clients.findByFreelanceId(workspace)) {
                NetworkDtos.ConfidentialKind kind = Boolean.FALSE.equals(client.getIsFinal()) ?
                    NetworkDtos.ConfidentialKind.ESN : NetworkDtos.ConfidentialKind.CLIENT;
                candidates.add(new Candidate(client.getCompanyName(), kind, client.getCity(), MIN_NAME));
                String domain = extractDomain(client.getDomain());
                if (domain != null) {
                    candidates.add(new Candidate(domain, kind, client.getCity(), 4));
                }
                if (client.getSiren() != null) {
                    String digits = client.getSiren().replaceAll("\\D", "");
                    if (digits.length() >= 9) {
                        candidates.add(new Candidate(digits, kind, client.getCity(), 9));
                        if (digits.length() == 9) {
                            candidates.add(new Candidate(digits.substring(0, 3) + " " + digits.substring(3, 6) + " " + digits.substring(6),
                                kind, client.getCity(), 9));
                        }
                    }
                }
            }
            for (Contact contact : contacts.findByFreelanceId(workspace)) {
                candidates.add(new Candidate(contact.getFullName(), NetworkDtos.ConfidentialKind.CONTACT, null, MIN_NAME));
                if (contact.getLastName() != null && contact.getLastName().strip().length() >= MIN_LAST_NAME) {
                    candidates.add(new Candidate(contact.getLastName().strip(), NetworkDtos.ConfidentialKind.CONTACT, null, MIN_LAST_NAME));
                }
                if (contact.getEmail() != null && !contact.getEmail().isBlank()) {
                    candidates.add(new Candidate(contact.getEmail().strip(), NetworkDtos.ConfidentialKind.CONTACT, null, 5));
                }
                if (contact.getPhone() != null && contact.getPhone().replaceAll("\\D", "").length() >= 8) {
                    candidates.add(new Candidate(contact.getPhone().strip(), NetworkDtos.ConfidentialKind.CONTACT, null, 8));
                }
            }
            if (experiences != null) {
                for (ProfileExperience experience : experiences.findByFreelanceId(workspace)) {
                    candidates.add(new Candidate(experience.getEmployer(), NetworkDtos.ConfidentialKind.EMPLOYER, null, MIN_NAME));
                }
            }
            // The longest names first, so "Société Générale Assurances" is told before "Société Générale".
            candidates.sort(Comparator.comparingInt((Candidate candidate) -> candidate.name() == null ? 0 : candidate.name().length()).reversed());
            for (Candidate candidate : candidates) {
                String name = candidate.name() == null ? "" : candidate.name().strip();
                if (name.length() < candidate.minLength()) {
                    continue;
                }
                String wanted = foldKeepingLength(name);
                for (int at = folded.indexOf(wanted); at >= 0; at = folded.indexOf(wanted, at + 1)) {
                    int end = at + wanted.length();
                    if (wholeWord(folded, at, end) && isRangeFree(taken, at, end)) {
                        markRange(taken, at, end);
                        String written = text.substring(at, end);
                        found.putIfAbsent(written, new NetworkDtos.ConfidentialMatch(written, candidate.kind(), candidate.city()));
                    }
                }
            }
        }

        // Generic PII patterns (emails, French phones, IBANs, SIRET/labeled SIREN) not already matched as a workspace entity.
        for (dev.swirlit.indezy.util.TextEmails.Span span : dev.swirlit.indezy.util.TextEmails.findAll(text)) {
            if (isRangeFree(taken, span.start(), span.end())) {
                markRange(taken, span.start(), span.end());
                found.putIfAbsent(span.value(), new NetworkDtos.ConfidentialMatch(span.value(), NetworkDtos.ConfidentialKind.EMAIL, null));
            }
        }
        matchPattern(text, FRENCH_PHONE_PATTERN, NetworkDtos.ConfidentialKind.PHONE, 0, taken, found);
        matchIban(text, taken, found);
        matchPattern(text, SIRET_PATTERN, NetworkDtos.ConfidentialKind.IDENTIFIER, 0, taken, found);
        matchPattern(text, LABELED_SIREN_PATTERN, NetworkDtos.ConfidentialKind.IDENTIFIER, 1, taken, found);

        return List.copyOf(found.values());
    }

    private static void matchPattern(String text, Pattern pattern, NetworkDtos.ConfidentialKind kind, int group,
                                     boolean[] taken, Map<String, NetworkDtos.ConfidentialMatch> found) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            int at = matcher.start(group);
            int end = matcher.end(group);
            if (at >= 0 && end > at && isRangeFree(taken, at, end)) {
                markRange(taken, at, end);
                String written = text.substring(at, end);
                found.putIfAbsent(written, new NetworkDtos.ConfidentialMatch(written, kind, null));
            }
        }
    }

    private static void matchIban(String text, boolean[] taken, Map<String, NetworkDtos.ConfidentialMatch> found) {
        Matcher matcher = IBAN_PATTERN.matcher(text);
        while (matcher.find()) {
            String candidate = matcher.group();
            int alnumLen = candidate.replaceAll("[\\s-]", "").length();
            if (alnumLen < 14 || alnumLen > 34) {
                continue;
            }
            int at = matcher.start();
            int end = matcher.end();
            if (isRangeFree(taken, at, end)) {
                markRange(taken, at, end);
                found.putIfAbsent(candidate, new NetworkDtos.ConfidentialMatch(candidate, NetworkDtos.ConfidentialKind.IDENTIFIER, null));
            }
        }
    }

    private static String extractDomain(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String cleaned = raw.strip().toLowerCase(Locale.ROOT)
            .replaceFirst("^https?://", "")
            .replaceFirst("^www\\.", "");
        int slash = cleaned.indexOf('/');
        if (slash >= 0) {
            cleaned = cleaned.substring(0, slash);
        }
        return cleaned.contains(".") && cleaned.length() >= 4 ? cleaned : null;
    }

    private static boolean isRangeFree(boolean[] taken, int start, int end) {
        for (int i = start; i < end; i++) {
            if (taken[i]) {
                return false;
            }
        }
        return true;
    }

    private static void markRange(boolean[] taken, int start, int end) {
        for (int i = start; i < end; i++) {
            taken[i] = true;
        }
    }

    private static boolean wholeWord(String text, int start, int end) {
        return (start == 0 || !Character.isLetterOrDigit(text.charAt(start - 1))) &&
            (end == text.length() || !Character.isLetterOrDigit(text.charAt(end)));
    }

    /** Folded letter by letter, so that a position in it is the same position in the text. */
    static String foldKeepingLength(String text) {
        StringBuilder folded = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            String one = TextFolding.fold(String.valueOf(text.charAt(i)));
            folded.append(Objects.requireNonNull(one).length() == 1 ? one.charAt(0) : Character.toLowerCase(text.charAt(i)));
        }
        return folded.toString();
    }

    private record Candidate(String name, NetworkDtos.ConfidentialKind kind, String city, int minLength) {
    }
}
