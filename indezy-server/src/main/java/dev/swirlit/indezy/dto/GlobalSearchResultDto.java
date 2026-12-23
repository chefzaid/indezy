package dev.swirlit.indezy.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** What the global search found in a workspace, by kind, each list at most a few hits, best first. */
public record GlobalSearchResultDto(
    List<Hit> projects,
    List<Hit> clients,
    List<Hit> contacts,
    List<Hit> notes,
    List<Hit> members,
    List<Hit> posts,
    List<Hit> messages,
    List<Hit> invoices,
    List<Hit> quotes,
    List<Hit> expenses,
    List<Hit> sources,
    List<Hit> purchaseOrders,
    List<Hit> trainings,
    List<Hit> documents,
    List<Hit> interactions,
    List<Hit> cvProfiles,
    List<Hit> emailTemplates,
    List<Hit> communities,
    List<Hit> events,
    List<Hit> ideas
) {

    public GlobalSearchResultDto {
        projects = projects == null ? List.of() : List.copyOf(projects);
        clients = clients == null ? List.of() : List.copyOf(clients);
        contacts = contacts == null ? List.of() : List.copyOf(contacts);
        notes = notes == null ? List.of() : List.copyOf(notes);
        members = members == null ? List.of() : List.copyOf(members);
        posts = posts == null ? List.of() : List.copyOf(posts);
        messages = messages == null ? List.of() : List.copyOf(messages);
        invoices = invoices == null ? List.of() : List.copyOf(invoices);
        quotes = quotes == null ? List.of() : List.copyOf(quotes);
        expenses = expenses == null ? List.of() : List.copyOf(expenses);
        sources = sources == null ? List.of() : List.copyOf(sources);
        purchaseOrders = purchaseOrders == null ? List.of() : List.copyOf(purchaseOrders);
        trainings = trainings == null ? List.of() : List.copyOf(trainings);
        documents = documents == null ? List.of() : List.copyOf(documents);
        interactions = interactions == null ? List.of() : List.copyOf(interactions);
        cvProfiles = cvProfiles == null ? List.of() : List.copyOf(cvProfiles);
        emailTemplates = emailTemplates == null ? List.of() : List.copyOf(emailTemplates);
        communities = communities == null ? List.of() : List.copyOf(communities);
        events = events == null ? List.of() : List.copyOf(events);
        ideas = ideas == null ? List.of() : List.copyOf(ideas);
    }

    public GlobalSearchResultDto(List<Hit> projects, List<Hit> clients, List<Hit> contacts, List<Hit> notes, List<Hit> members,
                                 List<Hit> posts, List<Hit> messages) {
        this(projects, clients, contacts, notes, members, posts, messages,
            List.of(), List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of());
    }

    /**
     * One record found: its title (an opportunity's role, a client's or contact's name, a note's opportunity), what places
     * it (a client, a city), and, when the words were found elsewhere, the passage they were found in. A note's hit
     * names its opportunity's {@code projectId}; a member's or a post's names the member's {@code handle}; a community's
     * hit puts its {@code slug} in {@code handle}; a message's id is its conversation's.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Hit(Long id, String title, String subtitle, String excerpt, Long projectId, String handle) {

        public Hit(Long id, String title, String subtitle, String excerpt, Long projectId) {
            this(id, title, subtitle, excerpt, projectId, null);
        }

        // Spring MVC logs bodies through toString at DEBUG: the id only, never a name or a note (see docs/security.md).
        @Override
        public String toString() {
            return "Hit[id=" + id + "]";
        }
    }
}
