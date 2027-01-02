package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.InboxReadingAiService;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InboxEmail;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.InboxEmailKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.ProjectRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Sender/contact/company/project resolution and availability-profile assembly helpers extracted from
 * {@link InboxWatcherService}.
 */
final class InboxEmailSenderResolver {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final Set<ProjectStatus> OPEN = EnumSet.of(
        ProjectStatus.CONTACT, ProjectStatus.INTERVIEW, ProjectStatus.OFFER
    );

    private InboxEmailSenderResolver() {
    }

    /** Dependencies needed to build the member's availability profile for the inbox-reading AI. */
    record ProfileDeps(BookingPageRepository bookingPages, MailProperties properties,
                       InterviewStepRepository stepRepository, BookingRepository bookingRepository, Clock clock) {
    }

    static InboxReadingAiService.Profile buildProfile(User user, Freelance workspace, LocalDateTime now, ProfileDeps deps) {
        String link = deps.bookingPages().findByFreelanceId(workspace.getId()).filter(BookingPage::isEnabled)
            .map(page -> deps.properties().appUrl() + "/book/" + page.getSlug()).orElse(null);
        List<String> busy = new ArrayList<>();
        if (deps.stepRepository() != null) {
            deps.stepRepository().findByFreelanceIdAndDateBetween(workspace.getId(), now, now.plusDays(14)).stream()
                .filter(step -> step.getDate() != null && step.getStatus() != StepStatus.CANCELED && step.getStatus() != StepStatus.FAILED)
                .map(InterviewStep::getDate)
                .sorted()
                .forEach(dt -> busy.add(dt + " to " + dt.plusHours(1)));
        }
        if (deps.bookingRepository() != null) {
            Instant instantNow = deps.clock().instant();
            Instant horizon = instantNow.plus(Duration.ofDays(14));
            deps.bookingRepository().findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(workspace.getId(), instantNow).stream()
                .filter(b -> b.getCancelledAt() == null && b.getStartsAt().isBefore(horizon))
                .forEach((Booking b) -> busy.add(LocalDateTime.ofInstant(b.getStartsAt(), PARIS) + " to " +
                    LocalDateTime.ofInstant(b.getEndsAt(), PARIS)));
        }
        return new InboxReadingAiService.Profile(
            workspace.getFullName(), workspace.getAvailabilityDate(), user.getTargetDailyRate(), link, busy, now
        );
    }

    /**
     * The sender's contact in the workspace; when unknown and the email asks something, a new contact with their
     * company: the one whose domain is the email's, else that of a contact on the same domain, else one created from
     * the domain. From a public mailbox provider, whose domain says nothing of the company, none unless already known.
     */
    static Contact resolveContact(Freelance workspace, String sender, String header, InboxEmailKind kind,
                                  ContactRepository contacts, ClientRepository clients) {
        List<Contact> all = contacts.findByFreelanceId(workspace.getId());
        Optional<Contact> known = all.stream()
            .filter(contact -> contact.getEmail() != null && contact.getEmail().strip().equalsIgnoreCase(sender))
            .findFirst();
        if (known.isPresent()) {
            return known.get();
        }
        String domain = sender.substring(sender.indexOf('@') + 1);
        if (kind == InboxEmailKind.REJECTION || InboxEmailMatcherHelper.webmail(domain)) {
            return null;
        }
        Contact contact = new Contact();
        contact.setFreelance(workspace);
        String[] name = InboxEmailMatcherHelper.displayName(header, sender)
            .orElseGet(() -> InboxEmailMatcherHelper.name(sender.substring(0, sender.indexOf('@'))));
        contact.setFirstName(InboxEmailMatcherHelper.cut(name[0], InboxEmail.TEXT_MAX));
        contact.setLastName(name[1] == null ? null : InboxEmailMatcherHelper.cut(name[1], InboxEmail.TEXT_MAX));
        contact.setEmail(sender);
        contact.setClient(resolveCompany(workspace, domain, all, clients));
        return contacts.save(contact);
    }

    /** The workspace's company of {@code domain}, found by its domain or a contact's, else created from the domain. */
    static Client resolveCompany(Freelance workspace, String domain, List<Contact> all, ClientRepository clients) {
        List<Client> companies = clients.findByFreelanceId(workspace.getId());
        Optional<Client> byDomain = companies.stream()
            .filter(client -> client.getDomain() != null && InboxEmailMatcherHelper.bare(client.getDomain()).equals(domain))
            .findFirst();
        if (byDomain.isPresent()) {
            return byDomain.get();
        }
        Optional<Client> byContact = all.stream()
            .filter(other -> other.getClient() != null && other.getEmail() != null &&
                other.getEmail().strip().toLowerCase(Locale.ROOT).endsWith("@" + domain))
            .map(Contact::getClient)
            .findFirst();
        if (byContact.isPresent()) {
            return byContact.get();
        }
        String name = InboxEmailMatcherHelper.companyName(domain);
        return clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(workspace.getId(), name).orElseGet(() -> {
            Client client = new Client();
            client.setCompanyName(InboxEmailMatcherHelper.cut(name, InboxEmail.TEXT_MAX));
            client.setCity("France");
            client.setIsFinal(false);
            client.setDomain(domain);
            client.setFreelance(workspace);
            return clients.save(client);
        });
    }

    /** The open opportunity the contact last wrote about, else the latest changed one with their company. */
    static Project resolveProject(Freelance workspace, Contact contact,
                                  ContactInteractionRepository interactions, ProjectRepository projects) {
        // The contact's own exchanges, the latest first: not every exchange of the workspace for each email read.
        Optional<Project> last = interactions.findByContactIdOrderByOccurredOnDescIdDesc(contact.getId()).stream()
            .filter(interaction -> interaction.getProject() != null && isOpen(interaction.getProject()))
            .map(ContactInteraction::getProject)
            .findFirst();
        if (last.isPresent() || contact.getClient() == null) {
            return last.orElse(null);
        }
        return projects.findByClientIdOrMiddlemanId(contact.getClient().getId(), contact.getClient().getId()).stream()
            .filter(project -> project.getFreelance() != null && workspace.getId().equals(project.getFreelance().getId()) && isOpen(project))
            .max(Comparator.comparing(project -> Objects.requireNonNullElse(project.getUpdatedAt(), LocalDateTime.MIN)))
            .orElse(null);
    }

    static boolean isOpen(Project project) {
        return OPEN.contains(project.getStatus()) && project.getArchivedAt() == null;
    }
}
