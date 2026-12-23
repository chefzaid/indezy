package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.GlobalSearchResultDto;
import dev.swirlit.indezy.dto.GlobalSearchResultDto.Hit;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProjectNote;
import dev.swirlit.indezy.model.PurchaseOrder;
import dev.swirlit.indezy.model.Quote;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ComplianceDocumentRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.EmailTemplateRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectNoteRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.PurchaseOrderRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import dev.swirlit.indezy.repository.SourceRepository;
import dev.swirlit.indezy.repository.TrainingRepository;
import dev.swirlit.indezy.util.TextFolding;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Searches a workspace's opportunities, clients, contacts, notes, billing documents, purchase orders, trainings,
 * compliance documents, interactions, CV profiles, email templates and network records at once, accents and case aside.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class GlobalSearchService {

    static final int MIN_QUERY = 2;
    static final int MAX_QUERY = 100;
    static final int HITS_PER_KIND = 8;
    private static final int EXCERPT_BEFORE = 40;
    private static final int EXCERPT_LENGTH = 140;

    private final ProjectRepository projects;
    private final ClientRepository clients;
    private final ContactRepository contacts;
    private final ProjectNoteRepository notes;
    private final NetworkSearchService networkSearch;
    private InvoiceRepository invoices;
    private QuoteRepository quotes;
    private ExpenseRepository expenses;
    private SourceRepository sources;
    private PurchaseOrderRepository purchaseOrders;
    private TrainingRepository trainings;
    private ComplianceDocumentRepository complianceDocuments;
    private ContactInteractionRepository contactInteractions;
    private CvProfileRepository cvProfiles;
    private EmailTemplateRepository emailTemplates;

    @Autowired(required = false)
    void setInvoices(InvoiceRepository invoiceRepository) {
        this.invoices = invoiceRepository;
    }

    @Autowired(required = false)
    void setQuotes(QuoteRepository quoteRepository) {
        this.quotes = quoteRepository;
    }

    @Autowired(required = false)
    void setExpenses(ExpenseRepository expenseRepository) {
        this.expenses = expenseRepository;
    }

    @Autowired(required = false)
    void setSources(SourceRepository sourceRepository) {
        this.sources = sourceRepository;
    }

    @Autowired(required = false)
    void setPurchaseOrders(PurchaseOrderRepository repo) {
        this.purchaseOrders = repo;
    }

    @Autowired(required = false)
    void setTrainings(TrainingRepository repo) {
        this.trainings = repo;
    }

    @Autowired(required = false)
    void setComplianceDocuments(ComplianceDocumentRepository repo) {
        this.complianceDocuments = repo;
    }

    @Autowired(required = false)
    void setContactInteractions(ContactInteractionRepository repo) {
        this.contactInteractions = repo;
    }

    @Autowired(required = false)
    void setCvProfiles(CvProfileRepository repo) {
        this.cvProfiles = repo;
    }

    @Autowired(required = false)
    void setEmailTemplates(EmailTemplateRepository repo) {
        this.emailTemplates = repo;
    }

    /** The workspace's records holding every word, and, for its member, the network's records. */
    public GlobalSearchResultDto search(Long freelanceId, Long userId, String query) {
        List<String> words = words(query);
        String typed = query == null ? "" : query.strip();
        if (typed.length() < MIN_QUERY || typed.length() > MAX_QUERY || words.isEmpty()) {
            throw new IllegalArgumentException(
                String.format("Search for %d to %d characters", MIN_QUERY, MAX_QUERY));
        }
        List<Client> allClients = clients.findByFreelanceId(freelanceId);
        Map<Long, String> clientNames = new HashMap<>();
        for (Client client : allClients) {
            if (client.getId() != null) {
                clientNames.put(client.getId(), client.getCompanyName());
            }
        }
        List<Hit> projectHits = projects.findByFreelanceId(freelanceId).stream()
            .sorted(Comparator.comparing(Project::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
            .map(project -> hit(words, project.getId(), project.getRole(), clientName(project.getClient()),
                project.getRole(), clientName(project.getClient()), clientName(project.getMiddleman()),
                project.getSource() == null ? null : project.getSource().getName(),
                project.getWorkAddress(), project.getTechStack(), project.getDescription(), project.getNotes()))
            .filter(Objects::nonNull).limit(HITS_PER_KIND).toList();
        List<Hit> clientHits = allClients.stream()
            .sorted(Comparator.comparing(Client::getCompanyName, String.CASE_INSENSITIVE_ORDER))
            .map(client -> hit(words, client.getId(), client.getCompanyName(), client.getCity(),
                client.getCompanyName(), client.getCity(), client.getDomain(), client.getAddress(),
                client.getSiret(), client.getSiren(), client.getVatNumber(), client.getNotes()))
            .filter(Objects::nonNull).limit(HITS_PER_KIND).toList();
        List<Hit> contactHits = contacts.findByFreelanceId(freelanceId).stream()
            .sorted(Comparator.comparing(Contact::getFullName, String.CASE_INSENSITIVE_ORDER))
            .map(contact -> hit(words, contact.getId(), contact.getFullName(), clientName(contact.getClient()),
                contact.getFullName(), clientName(contact.getClient()), contact.getJobTitle(), contact.getEmail(), contact.getPhone(), contact.getNotes()))
            .filter(Objects::nonNull).limit(HITS_PER_KIND).toList();
        List<Hit> noteHits = notes.findByFreelanceId(freelanceId).stream()
            .map(note -> noteHit(words, note))
            .filter(Objects::nonNull).limit(HITS_PER_KIND).toList();
        List<Hit> invoiceHits = searchInvoices(freelanceId, words, clientNames);
        List<Hit> quoteHits = searchQuotes(freelanceId, words, clientNames);
        List<Hit> expenseHits = searchExpenses(freelanceId, words);
        List<Hit> sourceHits = searchSources(freelanceId, words);
        List<Hit> purchaseOrderHits = searchPurchaseOrders(freelanceId, words);
        List<Hit> trainingHits = searchTrainings(freelanceId, words);
        List<Hit> documentHits = searchDocuments(freelanceId, words);
        List<Hit> interactionHits = searchInteractions(freelanceId, words);
        List<Hit> cvProfileHits = searchCvProfiles(freelanceId, words);
        List<Hit> emailTemplateHits = searchEmailTemplates(freelanceId, words);
        NetworkSearchService.Found network = networkSearch.search(userId, words, HITS_PER_KIND);
        return new GlobalSearchResultDto(
            projectHits, clientHits, contactHits, noteHits,
            network.members(), network.posts(), network.messages(),
            invoiceHits, quoteHits, expenseHits, sourceHits,
            purchaseOrderHits, trainingHits, documentHits, interactionHits, cvProfileHits, emailTemplateHits,
            network.communities(), network.events(), network.ideas());
    }

    private List<Hit> searchInvoices(Long freelanceId, List<String> words, Map<Long, String> clientNames) {
        InvoiceRepository repo = this.invoices;
        if (repo == null) {
            return List.of();
        }
        return repo.findByFreelanceIdOrderByCreatedAtDesc(freelanceId).stream()
            .map(invoice -> invoiceHit(words, invoice, clientNames.get(invoice.getClientId())))
            .filter(Objects::nonNull).limit(HITS_PER_KIND).toList();
    }

    private static Hit invoiceHit(List<String> words, Invoice invoice, String buyer) {
        String title = invoice.getNumber() != null && !invoice.getNumber().isBlank() ? invoice.getNumber() : invoice.getProjectRole();
        String subtitle = buyer != null ? buyer : invoice.getProjectRole();
        String lineDescriptions = invoice.getLines() == null ? null : invoice.getLines().stream()
            .map(InvoiceLine::getDescription).filter(Objects::nonNull).collect(Collectors.joining(" · "));
        return hit(words, invoice.getId(), title != null ? title : "#" + invoice.getId(), subtitle,
            invoice.getNumber(), buyer, invoice.getProjectRole(), invoice.getPurchaseOrderNumber(),
            invoice.getQuoteNumber(), invoice.getCreditedNumber(), lineDescriptions, invoice.getNotes());
    }

    private List<Hit> searchQuotes(Long freelanceId, List<String> words, Map<Long, String> clientNames) {
        QuoteRepository repo = this.quotes;
        if (repo == null) {
            return List.of();
        }
        return repo.findByFreelanceIdOrderByCreatedAtDesc(freelanceId).stream()
            .map(quote -> quoteHit(words, quote, clientNames.get(quote.getClientId())))
            .filter(Objects::nonNull).limit(HITS_PER_KIND).toList();
    }

    private static Hit quoteHit(List<String> words, Quote quote, String buyer) {
        String title = quote.getNumber() != null && !quote.getNumber().isBlank() ? quote.getNumber() : quote.getProjectRole();
        String subtitle = buyer != null ? buyer : quote.getProjectRole();
        String lineDescriptions = quote.getLines() == null ? null : quote.getLines().stream()
            .map(InvoiceLine::getDescription).filter(Objects::nonNull).collect(Collectors.joining(" · "));
        return hit(words, quote.getId(), title != null ? title : "#" + quote.getId(), subtitle,
            quote.getNumber(), buyer, quote.getProjectRole(), lineDescriptions, quote.getTerms(), quote.getNotes());
    }

    private List<Hit> searchExpenses(Long freelanceId, List<String> words) {
        ExpenseRepository repo = this.expenses;
        if (repo == null) {
            return List.of();
        }
        return repo.findByFreelanceIdOrderBySpentOnDescIdDesc(freelanceId).stream()
            .map(expense -> expenseHit(words, expense))
            .filter(Objects::nonNull).limit(HITS_PER_KIND).toList();
    }

    private static Hit expenseHit(List<String> words, Expense expense) {
        String categoryName = expense.getCategory() == null ? null : expense.getCategory().name();
        String categoryFr = expense.getCategory() == null ? null : expense.getCategory().label(DocumentLanguage.FR);
        String categoryEn = expense.getCategory() == null ? null : expense.getCategory().label(DocumentLanguage.EN);
        String title = expense.getLabel() != null && !expense.getLabel().isBlank() ? expense.getLabel() : categoryFr;
        String date = expense.getSpentOn() != null ? expense.getSpentOn().toString() : null;
        String subtitle = expense.getProjectRole() != null && date != null ? expense.getProjectRole() + " · " + date :
            expense.getProjectRole() != null ? expense.getProjectRole() : date;
        return hit(words, expense.getId(), title != null ? title : "#" + expense.getId(), subtitle,
            expense.getLabel(), expense.getProjectRole(), categoryFr, categoryEn, categoryName, expense.getNotes());
    }

    private List<Hit> searchSources(Long freelanceId, List<String> words) {
        SourceRepository repo = this.sources;
        if (repo == null) {
            return List.of();
        }
        return repo.findByFreelanceId(freelanceId).stream()
            .sorted(Comparator.comparing(Source::getName, String.CASE_INSENSITIVE_ORDER))
            .map(source -> hit(words, source.getId(), source.getName(),
                source.getType() == null ? null : source.getType().name(),
                source.getName(), source.getLink(), source.getNotes()))
            .filter(Objects::nonNull).limit(HITS_PER_KIND).toList();
    }

    private List<Hit> searchPurchaseOrders(Long freelanceId, List<String> words) {
        PurchaseOrderRepository repo = this.purchaseOrders;
        if (repo == null) {
            return List.of();
        }
        return repo.findByProjectFreelanceIdOrderByIdAsc(freelanceId).stream()
            .map(order -> purchaseOrderHit(words, order))
            .filter(Objects::nonNull).limit(HITS_PER_KIND).toList();
    }

    private static Hit purchaseOrderHit(List<String> words, PurchaseOrder order) {
        Project project = order.getProject();
        String role = project == null ? null : project.getRole();
        Hit matched = hit(words, order.getId(), order.getNumber(), role, order.getNumber(), role, order.getNotes());
        return matched == null ? null : new Hit(matched.id(), matched.title(), matched.subtitle(), matched.excerpt(),
            project == null ? null : project.getId());
    }

    private List<Hit> searchTrainings(Long freelanceId, List<String> words) {
        TrainingRepository repo = this.trainings;
        if (repo == null) {
            return List.of();
        }
        return repo.findByFreelanceIdOrderByStartsOnDescIdDesc(freelanceId).stream()
            .map(training -> hit(words, training.getId(), training.getTitle(), training.getProvider(),
                training.getTitle(), training.getProvider(), training.getCertification(), training.getNotes()))
            .filter(Objects::nonNull).limit(HITS_PER_KIND).toList();
    }

    private List<Hit> searchDocuments(Long freelanceId, List<String> words) {
        ComplianceDocumentRepository repo = this.complianceDocuments;
        if (repo == null) {
            return List.of();
        }
        return repo.findSummaries(freelanceId).stream()
            .map(doc -> {
                String typeName = doc.getType() == null ? null : doc.getType().name();
                String title = doc.getLabel() != null && !doc.getLabel().isBlank() ? doc.getLabel() : doc.getFileName();
                return hit(words, doc.getId(), title != null ? title : typeName, doc.getFileName(),
                    doc.getLabel(), doc.getFileName(), typeName);
            })
            .filter(Objects::nonNull).limit(HITS_PER_KIND).toList();
    }

    private List<Hit> searchInteractions(Long freelanceId, List<String> words) {
        ContactInteractionRepository repo = this.contactInteractions;
        if (repo == null) {
            return List.of();
        }
        return repo.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(freelanceId).stream()
            .sorted(Comparator.comparing(ContactInteraction::getOccurredOn, Comparator.nullsLast(Comparator.reverseOrder())))
            .map(interaction -> interactionHit(words, interaction))
            .filter(Objects::nonNull).limit(HITS_PER_KIND).toList();
    }

    private static Hit interactionHit(List<String> words, ContactInteraction interaction) {
        Contact contact = interaction.getContact();
        if (contact == null) {
            return null;
        }
        String role = interaction.getProject() == null ? null : interaction.getProject().getRole();
        String subtitle = role != null ? role : (interaction.getOccurredOn() == null ? null : interaction.getOccurredOn().toString());
        Hit matched = hit(words, contact.getId(), contact.getFullName(), subtitle,
            contact.getFullName(), role, interaction.getSummary());
        return matched == null ? null : new Hit(contact.getId(), matched.title(), matched.subtitle(), matched.excerpt(),
            interaction.getProject() == null ? null : interaction.getProject().getId());
    }

    private List<Hit> searchCvProfiles(Long freelanceId, List<String> words) {
        CvProfileRepository repo = this.cvProfiles;
        if (repo == null) {
            return List.of();
        }
        return repo.findByFreelanceIdOrderByCreatedAtAscIdAsc(freelanceId).stream()
            .filter(profile -> !profile.isArchived())
            .map(profile -> hit(words, profile.getId(), profile.getName(), profile.getHeadline(),
                profile.getName(), profile.getHeadline(), profile.getSummary(), profile.getSkills()))
            .filter(Objects::nonNull).limit(HITS_PER_KIND).toList();
    }

    private List<Hit> searchEmailTemplates(Long freelanceId, List<String> words) {
        EmailTemplateRepository repo = this.emailTemplates;
        if (repo == null) {
            return List.of();
        }
        return repo.findByFreelanceIdOrderByNameAsc(freelanceId).stream()
            .map(template -> hit(words, template.getId(), template.getName(), template.getSubject(),
                template.getName(), template.getSubject(), template.getBody()))
            .filter(Objects::nonNull).limit(HITS_PER_KIND).toList();
    }

    /**
     * The record as a hit when its fields hold every word (in one field or across fields): the first two are its title
     * and subtitle, and a passage is shown when a match comes from another field.
     */
    static Hit hit(List<String> words, Long id, String title, String subtitle, String... fields) {
        for (int i = 0; i < fields.length; i++) {
            if (containsAll(fields[i], words)) {
                String excerpt = i < 2 ? null : excerpt(fields[i], words.getFirst());
                return new Hit(id, title, subtitle, excerpt, null);
            }
        }
        String[] folded = new String[fields.length];
        for (int i = 0; i < fields.length; i++) {
            folded[i] = TextFolding.fold(fields[i]);
        }
        int excerptIndex = -1;
        String excerptWord = null;
        for (String word : words) {
            int matchedAt = -1;
            for (int i = 0; i < folded.length; i++) {
                if (folded[i] != null && folded[i].contains(word)) {
                    matchedAt = i;
                    break;
                }
            }
            if (matchedAt < 0) {
                return null;
            }
            if (matchedAt >= 2 && excerptIndex < 0) {
                excerptIndex = matchedAt;
                excerptWord = word;
            }
        }
        String excerpt = excerptIndex < 0 ? null : excerpt(fields[excerptIndex], excerptWord);
        return new Hit(id, title, subtitle, excerpt, null);
    }

    private static Hit noteHit(List<String> words, ProjectNote note) {
        if (!containsAll(note.getContent(), words)) {
            return null;
        }
        Project project = note.getProject();
        return new Hit(note.getId(), project.getRole(), clientName(project.getClient()), excerpt(note.getContent(), words.getFirst()),
            project.getId());
    }

    /** The words typed, folded, longest first so the excerpt centres on the most telling one. */
    static List<String> words(String query) {
        String folded = TextFolding.fold(query == null ? "" : query);
        return Stream.of(folded.split("\\s+")).filter(word -> !word.isEmpty()).distinct()
            .sorted(Comparator.comparingInt(String::length).reversed()).toList();
    }

    static boolean containsAll(String field, List<String> words) {
        String folded = TextFolding.fold(field);
        return folded != null && words.stream().allMatch(folded::contains);
    }

    /** About {@value #EXCERPT_LENGTH} characters of {@code text} around {@code word}, on one line, cut at spaces. */
    static String excerpt(String text, String word) {
        String line = text.replaceAll("\\s+", " ").strip();
        String folded = TextFolding.fold(line);
        // Folding keeps the length of accented letters; should it not, the passage starts at the beginning.
        int at = folded.length() == line.length() ? Math.max(folded.indexOf(word), 0) : 0;
        int start = Math.max(0, at - EXCERPT_BEFORE);
        int end = Math.min(line.length(), start + EXCERPT_LENGTH);
        if (start > 0) {
            int space = line.indexOf(' ', start);
            start = space >= 0 && space < at ? space + 1 : start;
        }
        if (end < line.length()) {
            int space = line.lastIndexOf(' ', end);
            end = space > at ? space : end;
        }
        return (start > 0 ? "…" : "") + line.substring(start, end) + (end < line.length() ? "…" : "");
    }

    private static String clientName(Client client) {
        return client == null ? null : client.getCompanyName();
    }
}
