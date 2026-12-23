package dev.swirlit.indezy.ai;

import com.anthropic.models.messages.OutputConfig;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ProjectNoteRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.service.Transactions;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The workspace's opportunities, journal notes, clients, contacts and interactions searched by what a question means
 * rather than by its words (see docs/features.md#ai-features): the latest records, each shortened, are given to the
 * AI, which answers the ones that fit with why; only ids it was given are kept.
 */
@Service
@RequiredArgsConstructor
public class SemanticSearchAiService {

    public static final int QUERY_MAX = 300;
    static final int OPPORTUNITIES_MAX = 200;
    static final int NOTES_MAX = 300;
    static final int CLIENTS_MAX = 100;
    static final int CONTACTS_MAX = 150;
    static final int INTERACTIONS_MAX = 150;
    static final int HITS_MAX = 10;
    private static final int TEXT_CHARS = 240;
    private static final long MAX_TOKENS = 2_000;
    private static final String SYSTEM = """
        You search a French freelance IT consultant's own records by meaning. You get a question and a list of records,
        each with an id such as O12 (an opportunity), N7 (a note on an opportunity), C4 (a client/ESN), P9 (a contact),
        or I15 (an exchange with a contact). Answer the records that fit the question best, the best first, at most ten,
        each with one short sentence saying why, in the question's language. Answer only ids from the list; none when
        nothing fits.""";

    private final AiService ai;
    private final Transactions transactions;
    private final ProjectRepository projects;
    private final ProjectNoteRepository notes;
    private ClientRepository clients;
    private ContactRepository contacts;
    private ContactInteractionRepository interactions;

    @Autowired(required = false)
    void setCrmRepositories(ClientRepository clientRepo, ContactRepository contactRepo,
                            ContactInteractionRepository interactionRepo) {
        this.clients = clientRepo;
        this.contacts = contactRepo;
        this.interactions = interactionRepo;
    }

    /** What the AI answers. */
    public record Reading(@JsonPropertyDescription("The records that fit, the best first") List<Found> found) {

        public Reading {
            found = found == null ? List.of() : List.copyOf(found.stream().filter(Objects::nonNull).toList());
        }
    }

    /** One record found. */
    public record Found(@JsonPropertyDescription("The record's id, as O12, N7, C4, P9 or I15") String id,
                        @JsonPropertyDescription("One short sentence saying why it fits") String why) {
    }

    /** A record found: an opportunity, note, client, contact or interaction, what it opens, what it says, and why it fits. */
    public record Hit(String kind, Long projectId, Long noteId, String title, String excerpt, String why,
                      Long clientId, Long contactId) {

        public Hit(String kind, Long projectId, Long noteId, String title, String excerpt, String why) {
            this(kind, projectId, noteId, title, excerpt, why, null, null);
        }
    }

    private record Asked(String text, Map<String, Hit> records) {
    }

    public List<Hit> search(Long userId, Long freelanceId, String query) {
        Asked read = transactions.read(() -> {
            Map<String, Hit> records = new LinkedHashMap<>();
            StringBuilder list = new StringBuilder();
            projects.findByFreelanceId(freelanceId).stream()
                .sorted(Comparator.comparing(Project::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(OPPORTUNITIES_MAX).forEach(project -> {
                    String id = "O" + project.getId();
                    String title = title(project);
                    String stepNotes = project.getSteps() == null ? null : project.getSteps().stream()
                        .map(InterviewStep::getNotes)
                        .filter(n -> n != null && !n.isBlank())
                        .collect(Collectors.joining(" · "));
                    String text = shorten(Stream.of(
                        project.getTechStack(),
                        project.getMiddleman() == null ? null : "ESN " + project.getMiddleman().getCompanyName(),
                        project.getWorkAddress(),
                        project.getLostReason() == null ? null : project.getLostReason().name(),
                        project.getDescription(),
                        project.getNotes(),
                        project.getEndReason(),
                        stepNotes)
                        .filter(part -> part != null && !part.isBlank()).collect(Collectors.joining(" · ")));
                    records.put(id, new Hit("OPPORTUNITY", project.getId(), null, title, text, null, null, null));
                    list.append(id).append(" | ").append(title).append(" | ").append(project.getStatus()).append(" | ").append(text).append('\n');
                });
            notes.findByFreelanceId(freelanceId).stream().limit(NOTES_MAX).forEach(note -> {
                String id = "N" + note.getId();
                String text = shorten(note.getContent());
                records.put(id, new Hit("NOTE", note.getProject().getId(), note.getId(), title(note.getProject()), text, null, null, null));
                list.append(id).append(" | on ").append(title(note.getProject())).append(" | ").append(text).append('\n');
            });
            if (clients != null) {
                clients.findByFreelanceId(freelanceId).stream().limit(CLIENTS_MAX).forEach((Client client) -> {
                    String id = "C" + client.getId();
                    String text = shorten(Stream.of(client.getCity(), client.getDomain(), client.getNotes(), client.getBlacklistReason())
                        .filter(part -> part != null && !part.isBlank()).collect(Collectors.joining(" · ")));
                    records.put(id, new Hit("CLIENT", null, null, client.getCompanyName(), text, null, client.getId(), null));
                    list.append(id).append(" | ").append(client.getCompanyName()).append(" | ").append(text).append('\n');
                });
            }
            if (contacts != null) {
                contacts.findByFreelanceId(freelanceId).stream()
                    .filter(c -> c.getAnonymizedAt() == null)
                    .limit(CONTACTS_MAX).forEach((Contact contact) -> {
                        String id = "P" + contact.getId();
                        String company = contact.getClient() == null ? null : contact.getClient().getCompanyName();
                        String title = company == null ? contact.getFullName() : contact.getFullName() + " · " + company;
                        String text = shorten(Stream.of(contact.getJobTitle(), contact.getEmail(), contact.getNotes())
                            .filter(part -> part != null && !part.isBlank()).collect(Collectors.joining(" · ")));
                        records.put(id, new Hit("CONTACT", null, null, title, text, null,
                            contact.getClient() == null ? null : contact.getClient().getId(), contact.getId()));
                        list.append(id).append(" | ").append(title).append(" | ").append(text).append('\n');
                    });
            }
            if (interactions != null) {
                interactions.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(freelanceId).stream()
                    .filter(i -> i.getSummary() != null && !i.getSummary().isBlank())
                    .limit(INTERACTIONS_MAX).forEach((ContactInteraction interaction) -> {
                        String id = "I" + interaction.getId();
                        Contact contact = interaction.getContact();
                        String title = (contact == null ? "" : contact.getFullName()) + " (" + interaction.getOccurredOn() + ")";
                        String text = shorten(interaction.getSummary());
                        records.put(id, new Hit("INTERACTION",
                            interaction.getProject() == null ? null : interaction.getProject().getId(),
                            null, title, text, null,
                            contact != null && contact.getClient() != null ? contact.getClient().getId() : null,
                            contact == null ? null : contact.getId()));
                        list.append(id).append(" | ").append(title).append(" | ").append(text).append('\n');
                    });
            }
            if (records.isEmpty()) {
                return null;
            }
            String text = "<question>\n" + query.strip() + "\n</question>\n<records>\n" + list + "</records>";
            return new Asked(text, records);
        });
        if (read == null) {
            return List.of();
        }
        Reading reading = ai.structured(userId, AiFeature.SEARCH, SYSTEM, read.text(), Reading.class, MAX_TOKENS, OutputConfig.Effort.LOW);
        return hits(reading, read.records());
    }

    /** The records the AI found, those it was given only, once each, ten at most. */
    static List<Hit> hits(Reading reading, Map<String, Hit> records) {
        Map<String, Hit> kept = new LinkedHashMap<>();
        for (Found found : reading.found()) {
            String id = found.id() == null ? "" : found.id().strip().toUpperCase(java.util.Locale.ROOT);
            Hit record = records.get(id);
            if (record != null && !kept.containsKey(id) && kept.size() < HITS_MAX) {
                kept.put(id, new Hit(record.kind(), record.projectId(), record.noteId(), record.title(), record.excerpt(),
                    found.why() == null ? null : found.why().strip(), record.clientId(), record.contactId()));
            }
        }
        return List.copyOf(kept.values());
    }

    private static String title(Project project) {
        String client = project.getClient() == null ? null : project.getClient().getCompanyName();
        return client == null ? project.getRole() : project.getRole() + " · " + client;
    }

    private static String shorten(String text) {
        if (text == null) {
            return "";
        }
        String flat = text.replaceAll("\\s+", " ").strip();
        return flat.length() <= TEXT_CHARS ? flat : flat.substring(0, TEXT_CHARS - 1) + "…";
    }
}
