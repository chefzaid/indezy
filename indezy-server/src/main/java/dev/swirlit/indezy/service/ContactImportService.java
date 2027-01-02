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

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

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

    private static final String FALLBACK_CLIENT_NAME = "Sans entreprise";
    private static final String DEFAULT_CLIENT_CITY = "France";

    private final ClientRepository clientRepository;
    private final ContactRepository contactRepository;
    private FreelanceRepository freelanceRepository;
    private Transactions transactions = Transactions.inline();

    @Autowired(required = false)
    void setTransactions(Transactions transactions) {
        if (transactions != null) {
            this.transactions = transactions;
        }
    }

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

        @Override
        public String toString() {
            return "ParsedContact[hasEmail=" + (email != null) + ", hasPhone=" + (phone != null) + "]";
        }
    }

    public ContactImportResultDto importForClient(Long clientId, String content) {
        List<ParsedContact> parsed = parse(content);
        if (parsed.size() > CONTACTS_MAX) {
            throw new IllegalArgumentException("Import at most 1,000 contacts at once");
        }
        return transactions.write(() -> persistForClient(clientId, parsed));
    }

    private ContactImportResultDto persistForClient(Long clientId, List<ParsedContact> parsed) {
        Client client = clientRepository.findById(clientId)
            .orElseThrow(() -> new ResourceNotFoundException("Client not found with id: " + clientId));
        Freelance freelance = client.getFreelance();
        Long freelanceId = freelance.getId();
        List<Contact> toSave = new ArrayList<>();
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
            toSave.add(contact);
        }
        if (!toSave.isEmpty()) {
            contactRepository.saveAllAndFlush(toSave);
        }
        int imported = toSave.size();
        log.debug("Imported {} contact(s), skipped {} duplicate(s) for client {}", imported, skipped, clientId);
        return new ContactImportResultDto(imported, skipped, parsed.size());
    }

    /**
     * Multi-company workspace import: matches each contact's CSV Company or vCard ORG against existing clients
     * (case-insensitively), creating missing clients on the fly, or falling back to {@code defaultClientId} /
     * {@value #FALLBACK_CLIENT_NAME}.
     */
    public ContactImportResultDto importForFreelance(Long freelanceId, String content, Long defaultClientId) {
        return importForFreelance(freelanceId, content, defaultClientId, Boolean.TRUE, null);
    }

    /**
     * Multi-company workspace import: matches each contact's CSV Company or vCard ORG against existing clients
     * (case-insensitively), creating missing clients on the fly with the chosen {@code newClientsFinal} flag and
     * {@code defaultCity}, or falling back to {@code defaultClientId} / {@value #FALLBACK_CLIENT_NAME}.
     */
    public ContactImportResultDto importForFreelance(Long freelanceId, String content, Long defaultClientId,
                                                     Boolean newClientsFinal, String defaultCity) {
        FreelanceRepository repo = this.freelanceRepository;
        if (repo == null) {
            throw new IllegalStateException("Freelance repository not configured");
        }
        List<ParsedContact> parsed = parse(content);
        if (parsed.size() > CONTACTS_MAX) {
            throw new IllegalArgumentException("Import at most 1,000 contacts at once");
        }
        return transactions.write(() -> persistForFreelance(repo, freelanceId, parsed, defaultClientId, newClientsFinal, defaultCity));
    }

    private ContactImportResultDto persistForFreelance(FreelanceRepository repo, Long freelanceId, List<ParsedContact> parsed,
                                                       Long defaultClientId, Boolean newClientsFinal, String defaultCity) {
        Freelance freelance = repo.findById(freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Freelance not found with id: " + freelanceId));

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

        List<Contact> toSave = new ArrayList<>();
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
            toSave.add(contact);
        }
        if (!toSave.isEmpty()) {
            contactRepository.saveAllAndFlush(toSave);
        }
        int imported = toSave.size();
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
        return ContactImportParser.parse(content);
    }

    /** The email as typed, or none when it is not one (a cell reading "N/A", say) or too long to keep. */
    private static String email(String value) {
        return ContactImportParser.email(value);
    }

    /** A value cut to what a contact's field holds. */
    private static String cut(String value) {
        return value == null || value.length() <= FIELD_MAX ? value : value.substring(0, FIELD_MAX).strip();
    }

    private String emptyToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
