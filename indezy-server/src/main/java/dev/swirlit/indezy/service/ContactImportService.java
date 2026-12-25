package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ContactImportResultDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Parses CSV or vCard payloads and imports the contained contacts under a given client,
 * skipping any whose email already belongs to the client's freelance.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ContactImportService {

    /** What a contact's name, email and phone hold at most, as their columns do. */
    static final int FIELD_MAX = 255;
    /** The most contacts one import adds, a file holding more being refused whole. */
    public static final int CONTACTS_MAX = 1_000;
    /** The longest file pasted: room for {@link #CONTACTS_MAX} contacts with long names, emails and phones. */
    public static final int CONTENT_MAX = 1_000_000;
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]++@[^@\\s.]++(?:\\.[^@\\s.]++)++");

    /** The headers naming the whole name. */
    private static final Set<String> FULL_NAME = Set.of("name", "fullname", "displayname", "nomcomplet", "nometprenom", "prenometnom");

    /** The headers naming a contact's job title. */
    private static final Set<String> JOB_TITLE = Set.of(
        "title", "jobtitle", "position", "poste", "fonction", "intitule", "intituledeposte", "organizationtitle");

    /** The headers naming a contact's company / organization. */
    private static final Set<String> COMPANY = Set.of(
        "company", "companyname", "entreprise", "societe", "organization", "org", "organisation",
        "organizationname", "nomdelentreprise", "nomentreprise", "nomdelasociete", "nomsociete");

    /** The headers naming a contact's notes/comments. */
    private static final Set<String> NOTES = Set.of(
        "notes", "note", "remarques", "remarque", "commentaires", "commentaire", "comments", "comment", "memo");

    private static final String FALLBACK_CLIENT_NAME = "Sans entreprise";
    private static final String DEFAULT_CLIENT_CITY = "France";

    private final ClientRepository clientRepository;
    private final ContactRepository contactRepository;
    private FreelanceRepository freelanceRepository;

    @Autowired(required = false)
    void setFreelanceRepository(FreelanceRepository repo) {
        this.freelanceRepository = repo;
    }

    /** A single contact parsed from an import payload, before persistence. */
    public record ParsedContact(String firstName, String lastName, String email, String phone, String jobTitle, String company,
                                String notes) {
        public ParsedContact(String firstName, String lastName, String email, String phone) {
            this(firstName, lastName, email, phone, null, null, null);
        }

        public ParsedContact(String firstName, String lastName, String email, String phone, String jobTitle) {
            this(firstName, lastName, email, phone, jobTitle, null, null);
        }

        public ParsedContact(String firstName, String lastName, String email, String phone, String jobTitle, String company) {
            this(firstName, lastName, email, phone, jobTitle, company, null);
        }
    }

    @Transactional
    public ContactImportResultDto importForClient(Long clientId, String content) {
        Client client = clientRepository.findById(clientId)
            .orElseThrow(() -> new ResourceNotFoundException("Client not found with id: " + clientId));
        Freelance freelance = client.getFreelance();
        Long freelanceId = freelance.getId();

        List<ParsedContact> parsed = parse(content);
        if (parsed.size() > CONTACTS_MAX) {
            throw new IllegalArgumentException("Import at most 1,000 contacts at once");
        }
        int imported = 0;
        int skipped = 0;
        // An email the workspace or the file already has, case aside, is a duplicate: the workspace's read at once.
        Set<String> emails = new HashSet<>();
        parsed.forEach(parsedContact -> java.util.Optional.ofNullable(email(parsedContact.email()))
            .ifPresent(email -> emails.add(email.toLowerCase(Locale.ROOT))));
        Set<String> seen = emails.isEmpty() ? new HashSet<>() : new HashSet<>(contactRepository.findLowerEmailsIn(freelanceId, emails));
        Set<String> seenKeys = existingNameKeys(freelanceId);
        for (ParsedContact parsedContact : parsed) {
            String email = email(parsedContact.email());
            if (email != null) {
                if (!seen.add(email.toLowerCase(Locale.ROOT))) {
                    skipped++;
                    continue;
                }
            } else if (!seenKeys.add(nameCompanyKey(parsedContact.firstName(), parsedContact.lastName(), client.getCompanyName()))) {
                skipped++;
                continue;
            }
            Contact contact = new Contact();
            contact.setFirstName(cut(parsedContact.firstName()));
            contact.setLastName(cut(emptyToNull(parsedContact.lastName())));
            contact.setJobTitle(cut(emptyToNull(parsedContact.jobTitle())));
            contact.setEmail(email);
            contact.setPhone(cut(emptyToNull(parsedContact.phone())));
            contact.setNotes(emptyToNull(parsedContact.notes()));
            contact.setClient(client);
            contact.setFreelance(freelance);
            contactRepository.save(contact);
            imported++;
        }
        log.debug("Imported {} contact(s), skipped {} duplicate(s) for client {}", imported, skipped, clientId);
        return new ContactImportResultDto(imported, skipped, parsed.size());
    }

    /**
     * Multi-company workspace import: matches each contact's CSV Company or vCard ORG against existing clients
     * (case-insensitively), creating missing clients on the fly, or falling back to {@code defaultClientId} /
     * {@value #FALLBACK_CLIENT_NAME}.
     */
    @Transactional
    public ContactImportResultDto importForFreelance(Long freelanceId, String content, Long defaultClientId) {
        return importForFreelance(freelanceId, content, defaultClientId, Boolean.TRUE, null);
    }

    /**
     * Multi-company workspace import: matches each contact's CSV Company or vCard ORG against existing clients
     * (case-insensitively), creating missing clients on the fly with the chosen {@code newClientsFinal} flag and
     * {@code defaultCity}, or falling back to {@code defaultClientId} / {@value #FALLBACK_CLIENT_NAME}.
     */
    @Transactional
    public ContactImportResultDto importForFreelance(Long freelanceId, String content, Long defaultClientId,
                                                     Boolean newClientsFinal, String defaultCity) {
        FreelanceRepository repo = this.freelanceRepository;
        if (repo == null) {
            throw new IllegalStateException("Freelance repository not configured");
        }
        Freelance freelance = repo.findById(freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Freelance not found with id: " + freelanceId));
        List<ParsedContact> parsed = parse(content);
        if (parsed.size() > CONTACTS_MAX) {
            throw new IllegalArgumentException("Import at most 1,000 contacts at once");
        }

        Map<String, Client> clientsByLower = new HashMap<>();
        Client defaultClient = null;
        for (Client existing : clientRepository.findByFreelanceId(freelanceId)) {
            if (existing.getCompanyName() != null) {
                clientsByLower.putIfAbsent(existing.getCompanyName().strip().toLowerCase(Locale.ROOT), existing);
            }
            if (defaultClientId != null && defaultClientId.equals(existing.getId())) {
                defaultClient = existing;
            }
        }
        if (defaultClientId != null && defaultClient == null) {
            throw new ResourceNotFoundException("Client not found with id: " + defaultClientId);
        }

        Set<String> emails = new HashSet<>();
        parsed.forEach(parsedContact -> java.util.Optional.ofNullable(email(parsedContact.email()))
            .ifPresent(email -> emails.add(email.toLowerCase(Locale.ROOT))));
        Set<String> seen = emails.isEmpty() ? new HashSet<>() : new HashSet<>(contactRepository.findLowerEmailsIn(freelanceId, emails));
        Set<String> seenKeys = existingNameKeys(freelanceId);
        boolean isFinal = !Boolean.FALSE.equals(newClientsFinal);
        String city = emptyToNull(defaultCity) != null ? cut(defaultCity.strip()) : DEFAULT_CLIENT_CITY;

        int imported = 0;
        int skipped = 0;
        for (ParsedContact parsedContact : parsed) {
            String email = email(parsedContact.email());
            if (email != null && !seen.add(email.toLowerCase(Locale.ROOT))) {
                skipped++;
                continue;
            }
            String resolvedCompany = resolveCompanyName(parsedContact.company(), defaultClient);
            if (email == null && !seenKeys.add(nameCompanyKey(parsedContact.firstName(), parsedContact.lastName(), resolvedCompany))) {
                skipped++;
                continue;
            }
            Client targetClient = resolveClient(freelance, clientsByLower, parsedContact.company(), defaultClient, isFinal, city);
            Contact contact = new Contact();
            contact.setFirstName(cut(parsedContact.firstName()));
            contact.setLastName(cut(emptyToNull(parsedContact.lastName())));
            contact.setJobTitle(cut(emptyToNull(parsedContact.jobTitle())));
            contact.setEmail(email);
            contact.setPhone(cut(emptyToNull(parsedContact.phone())));
            contact.setNotes(emptyToNull(parsedContact.notes()));
            contact.setClient(targetClient);
            contact.setFreelance(freelance);
            contactRepository.save(contact);
            imported++;
        }
        log.debug("Imported {} multi-company contact(s), skipped {} duplicate(s) for freelance {}", imported, skipped, freelanceId);
        return new ContactImportResultDto(imported, skipped, parsed.size());
    }

    private Set<String> existingNameKeys(Long freelanceId) {
        Set<String> keys = new HashSet<>();
        for (Contact existing : contactRepository.findByFreelanceId(freelanceId)) {
            if (existing.getEmail() == null || existing.getEmail().isBlank()) {
                String company = existing.getClient() != null ? existing.getClient().getCompanyName() : null;
                keys.add(nameCompanyKey(existing.getFirstName(), existing.getLastName(), company));
            }
        }
        return keys;
    }

    private String resolveCompanyName(String company, Client defaultClient) {
        String name = emptyToNull(company);
        if (name != null) {
            return cut(name.strip());
        }
        return defaultClient != null ? defaultClient.getCompanyName() : FALLBACK_CLIENT_NAME;
    }

    private static String nameCompanyKey(String firstName, String lastName, String company) {
        return normalizeKey(firstName) + "|" + normalizeKey(lastName) + "|" + normalizeKey(company);
    }

    private static String normalizeKey(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFD)
            .replaceAll("\\p{M}+", "")
            .toLowerCase(Locale.ROOT)
            .replaceAll("\\s+", " ");
    }

    private Client resolveClient(Freelance freelance, Map<String, Client> byLower, String company, Client defaultClient,
                                 boolean isFinal, String city) {
        String name = emptyToNull(company);
        if (name == null) {
            if (defaultClient != null) {
                return defaultClient;
            }
            name = FALLBACK_CLIENT_NAME;
        }
        String trimmed = cut(name.strip());
        String key = trimmed.toLowerCase(Locale.ROOT);
        Client existing = byLower.get(key);
        if (existing != null) {
            return existing;
        }
        Client created = new Client();
        created.setCompanyName(trimmed);
        created.setCity(city);
        created.setIsFinal(isFinal);
        created.setFreelance(freelance);
        Client saved = clientRepository.save(created);
        byLower.put(key, saved);
        return saved;
    }

    /** Detects the payload format and parses it into contacts with a usable first name. */
    public List<ParsedContact> parse(String content) {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        String normalized = content.startsWith("\uFEFF") ? content.substring(1) : content;
        if (normalized.stripLeading().toUpperCase(Locale.ROOT).startsWith("BEGIN:VCARD")) {
            return parseVcard(normalized);
        }
        return parseCsv(normalized);
    }

    private List<ParsedContact> parseCsv(String content) {
        List<ParsedContact> contacts = new ArrayList<>();
        String[] lines = splitCsvRecords(content);
        int headerIndex = findCsvHeaderIndex(lines);
        if (headerIndex < 0) {
            return contacts;
        }
        char separator = separator(lines[headerIndex]);
        List<String> headers = parseCsvLine(lines[headerIndex], separator).stream().map(ContactImportService::header).toList();
        int firstNameCol = column(headers, ContactImportService::isFirstNameHeader);
        int lastNameCol = column(headers, ContactImportService::isLastNameHeader);
        int nameCol = column(headers, h -> FULL_NAME.contains(h));
        if (nameCol < 0) {
            nameCol = column(headers, h -> h.contains("name") && !h.contains("first") && !h.contains("last") && !h.contains("middle") &&
                !COMPANY.contains(h) && !h.contains("company") && !h.contains("organization") && !h.contains("org") &&
                !h.contains("nick") && !h.contains("user") && !h.contains("file"));
        }
        // A value column, not the label naming its kind (Google's "E-mail 1 - Label" before "E-mail 1 - Value").
        int emailCol = column(headers, ContactImportService::isEmailHeader);
        int phoneCol = column(headers, ContactImportService::isPhoneHeader);
        int jobTitleCol = column(headers, h -> JOB_TITLE.contains(h));
        int companyCol = column(headers, h -> COMPANY.contains(h));
        int notesCol = column(headers, h -> NOTES.contains(h));

        for (int i = headerIndex + 1; i < lines.length; i++) {
            if (lines[i].isBlank()) {
                continue;
            }
            List<String> fields = parseCsvLine(lines[i], separator);
            String firstName = at(fields, firstNameCol);
            String lastName = at(fields, lastNameCol);
            if (firstName.isBlank() && nameCol >= 0) {
                String[] split = splitFullName(at(fields, nameCol));
                firstName = split[0];
                lastName = split[1];
            }
            if (!firstName.isBlank()) {
                contacts.add(new ParsedContact(firstName, blankToNull(lastName),
                    at(fields, emailCol), at(fields, phoneCol), blankToNull(at(fields, jobTitleCol)),
                    blankToNull(at(fields, companyCol)), blankToNull(at(fields, notesCol))));
            }
        }
        return contacts;
    }

    /**
     * Locates the real CSV header row, skipping leading notes/preambles such as LinkedIn's 3-line "Notes:" block.
     * Falls back to the first non-blank line if no line looks like a contact header.
     */
    private int findCsvHeaderIndex(String[] lines) {
        int fallback = firstNonBlankIndex(lines);
        int scanned = 0;
        for (int i = 0; i < lines.length && scanned < 15; i++) {
            if (lines[i].isBlank()) {
                continue;
            }
            scanned++;
            char sep = separator(lines[i]);
            List<String> headers = parseCsvLine(lines[i], sep).stream().map(ContactImportService::header).toList();
            if (headers.size() >= 2 && (column(headers, ContactImportService::isFirstNameHeader) >= 0 ||
                column(headers, ContactImportService::isLastNameHeader) >= 0 ||
                column(headers, h -> FULL_NAME.contains(h)) >= 0 ||
                column(headers, ContactImportService::isEmailHeader) >= 0)) {
                return i;
            }
        }
        return fallback;
    }

    private static boolean isFirstNameHeader(String h) {
        return h.contains("first") || h.startsWith("prenom") || h.equals("givenname");
    }

    private static boolean isLastNameHeader(String h) {
        return h.contains("last") || h.equals("nom") || h.equals("nomdefamille") || h.equals("surname") || h.equals("familyname") ||
            (h.contains("nom") && !h.contains("prenom") && !FULL_NAME.contains(h) &&
                !h.contains("entreprise") && !h.contains("societe") && !h.contains("company"));
    }

    private static boolean isEmailHeader(String h) {
        return (h.contains("email") || h.contains("courriel") || h.equals("mail")) && !label(h);
    }

    private static boolean isPhoneHeader(String h) {
        return (h.contains("phone") || h.contains("mobile") || h.contains("portable") || h.startsWith("tel")) && !label(h);
    }

    /** A header as compared: accents, case, spaces and punctuation aside ("E-mail Address" is {@code emailaddress}, "Prénom" {@code prenom}). */
    private static String header(String raw) {
        return Normalizer.normalize(raw, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static boolean label(String header) {
        return header.contains("label") || header.contains("type");
    }

    /** The separator the header line uses: a semicolon (Excel in French) or a tab when more common there than a comma. */
    private static char separator(String headerLine) {
        long commas = headerLine.chars().filter(c -> c == ',').count();
        long semicolons = headerLine.chars().filter(c -> c == ';').count();
        long tabs = headerLine.chars().filter(c -> c == '\t').count();
        if (semicolons > commas && semicolons >= tabs) {
            return ';';
        }
        return tabs > commas ? '\t' : ',';
    }

    private static int column(List<String> headers, Predicate<String> matches) {
        for (int i = 0; i < headers.size(); i++) {
            if (matches.test(headers.get(i))) {
                return i;
            }
        }
        return -1;
    }

    private List<ParsedContact> parseVcard(String content) {
        List<ParsedContact> contacts = new ArrayList<>();
        String firstName = "";
        String lastName = "";
        String email = "";
        String phone = "";
        String jobTitle = "";
        String company = "";
        String notes = "";
        for (String rawLine : unfolded(content)) {
            // A group's prefix aside: Apple writes "item1.EMAIL;type=INTERNET:…".
            String line = rawLine.trim().replaceFirst("^[A-Za-z0-9-]+\\.(?=[A-Za-z])", "");
            String upper = line.toUpperCase(Locale.ROOT);
            if (upper.equals("BEGIN:VCARD")) {
                firstName = "";
                lastName = "";
                email = "";
                phone = "";
                jobTitle = "";
                company = "";
                notes = "";
            } else if (upper.equals("END:VCARD")) {
                if (!firstName.isBlank()) {
                    contacts.add(new ParsedContact(firstName, blankToNull(lastName),
                        blankToNull(email), blankToNull(phone), blankToNull(jobTitle), blankToNull(company),
                        blankToNull(notes)));
                }
            } else if (upper.startsWith("N:") || upper.startsWith("N;")) {
                String[] name = parseStructuredName(rawAfterColon(line), firstName);
                lastName = name[0];
                firstName = name[1];
            } else if ((upper.startsWith("FN:") || upper.startsWith("FN;")) && firstName.isBlank()) {
                String[] split = splitFullName(valueAfterColon(line));
                firstName = split[0];
                lastName = split[1];
            } else if ((upper.startsWith("EMAIL:") || upper.startsWith("EMAIL;")) && email(email) == null) {
                String candidate = valueAfterColon(line);
                if (!candidate.isBlank() && (email.isBlank() || email(candidate) != null)) {
                    email = candidate;
                }
            } else if ((upper.startsWith("TEL:") || upper.startsWith("TEL;")) && phone.isBlank()) {
                phone = valueAfterColon(line);
            } else if ((upper.startsWith("TITLE:") || upper.startsWith("TITLE;")) && jobTitle.isBlank()) {
                jobTitle = valueAfterColon(line);
            } else if ((upper.startsWith("ORG:") || upper.startsWith("ORG;")) && company.isBlank()) {
                String[] orgParts = rawAfterColon(line).split("(?<!\\\\);");
                company = orgParts.length > 0 ? unescape(orgParts[0]).trim() : "";
            } else if ((upper.startsWith("NOTE:") || upper.startsWith("NOTE;")) && notes.isBlank()) {
                notes = unescapeVcardText(rawAfterColon(line));
            }
        }
        return contacts;
    }

    /** Splits a CSV payload into logical records, preserving line breaks inside double-quoted fields (RFC 4180). */
    private static String[] splitCsvRecords(String content) {
        List<String> records = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        int len = content.length();
        for (int i = 0; i < len; i++) {
            char c = content.charAt(i);
            if (c == '"') {
                current.append(c);
                if (inQuotes && i + 1 < len && content.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (!inQuotes && (c == '\r' || c == '\n')) {
                if (c == '\r' && i + 1 < len && content.charAt(i + 1) == '\n') {
                    i++;
                }
                records.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (!current.isEmpty()) {
            records.add(current.toString());
        }
        return records.toArray(String[]::new);
    }

    /** Splits a CSV line into fields, honouring double-quoted values and escaped quotes. */
    private List<String> parseCsvLine(String line, char separator) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        int index = 0;
        while (index < line.length()) {
            char character = line.charAt(index);
            if (character == '"') {
                if (inQuotes && index + 1 < line.length() && line.charAt(index + 1) == '"') {
                    current.append('"');
                    index++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (character == separator && !inQuotes) {
                fields.add(current.toString().trim());
                current.setLength(0);
            } else {
                current.append(character);
            }
            index++;
        }
        fields.add(current.toString().trim());
        return fields;
    }

    /** N's family and given names, split at its unescaped semicolons. */
    private String[] parseStructuredName(String value, String fallbackFirstName) {
        String[] parts = value.split("(?<!\\\\);");
        return new String[]{parts.length > 0 ? unescape(parts[0]).trim() : "",
            parts.length > 1 ? unescape(parts[1]).trim() : fallbackFirstName};
    }

    private int firstNonBlankIndex(String[] lines) {
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].isBlank()) {
                return i;
            }
        }
        return -1;
    }

    private String at(List<String> fields, int index) {
        return index >= 0 && index < fields.size() ? fields.get(index).trim() : "";
    }

    private String[] splitFullName(String fullName) {
        String trimmed = fullName == null ? "" : fullName.trim();
        int lastSpace = trimmed.lastIndexOf(' ');
        if (lastSpace < 0) {
            return new String[]{trimmed, ""};
        }
        return new String[]{trimmed.substring(0, lastSpace).trim(), trimmed.substring(lastSpace + 1).trim()};
    }

    /** A property's value, its escaped commas, semicolons and backslashes read back ({@code \\,} is a comma). */
    private String valueAfterColon(String line) {
        return unescape(rawAfterColon(line));
    }

    private static String rawAfterColon(String line) {
        int colon = line.indexOf(':');
        return colon >= 0 ? line.substring(colon + 1).trim() : "";
    }

    private static String unescape(String value) {
        return value.replaceAll("\\\\([,;\\\\])", "$1");
    }

    /** Single-pass RFC 6350 TEXT unescaping so {@code \\n} becomes literal {@code \n} while {@code \n} becomes a newline. */
    private static String unescapeVcardText(String value) {
        StringBuilder out = new StringBuilder(value.length());
        int len = value.length();
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < len) {
                char next = value.charAt(i + 1);
                if (next == 'n' || next == 'N') {
                    out.append('\n');
                    i++;
                    continue;
                }
                if (next == ',' || next == ';' || next == '\\') {
                    out.append(next);
                    i++;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    /** The vCard's lines, each folded one (continued on the next line after a space or a tab) joined back. */
    private static List<String> unfolded(String content) {
        List<String> lines = new ArrayList<>();
        for (String line : content.split("\\r?\\n")) {
            if (!lines.isEmpty() && !line.isEmpty() && (line.charAt(0) == ' ' || line.charAt(0) == '\t')) {
                lines.set(lines.size() - 1, lines.getLast() + line.substring(1));
            } else {
                lines.add(line);
            }
        }
        return lines;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /** The email as typed, or none when it is not one (a cell reading "N/A", say) or too long to keep. */
    private static String email(String value) {
        String email = value == null ? "" : value.strip();
        return EMAIL.matcher(email).matches() && email.length() <= FIELD_MAX ? email : null;
    }

    /** A value cut to what a contact's field holds. */
    private static String cut(String value) {
        return value == null || value.length() <= FIELD_MAX ? value : value.substring(0, FIELD_MAX).strip();
    }

    private String emptyToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
