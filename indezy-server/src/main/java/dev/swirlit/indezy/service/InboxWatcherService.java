package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.AiService;
import dev.swirlit.indezy.ai.InboxReadingAiService;
import dev.swirlit.indezy.dto.InterviewStepDto;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.mail.ReplyForwardComposer;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.AutopilotDraft;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InboxEmail;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InboxEmailAction;
import dev.swirlit.indezy.model.enums.InboxEmailKind;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.RefusedBy;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The inbox watcher (see docs/features.md#inbox-watcher): emails the member forwards to their own address
 * {@code inbox+<token>@<reply domain>}, read by their AI. An interview invite adds an Interview step to the
 * opportunity with the sender's company, with the slots it offers, moves it to Interview and drafts the answer; a
 * rejection moves it to Abandoned with the reason guessed; a question on availability or rate drafts the answer. Each
 * is recorded as an exchange of the sender, added to the contacts when unknown; Gmail's forwarding confirmation is
 * sent on to the member. The drafts wait on the dashboard a week.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InboxWatcherService {

    static final String LOCAL_PART = "inbox+";
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int TOKEN_BYTES = 20;
    private static final Set<ProjectStatus> OPEN = EnumSet.of(ProjectStatus.CONTACT, ProjectStatus.INTERVIEW, ProjectStatus.OFFER);
    /** The original sender of an email forwarded by hand: the first "From:" or "De :" line of the forwarded message. */
    private static final Pattern FORWARDED_FROM = Pattern.compile("(?im)^[>\\s*]*+(?:from|de)\\s*+:\\s*+(.+)$");
    private static final Set<String> CONFIRMATIONS = Set.of("forwarding-noreply@google.com");
    /** Public mailbox providers: a sender's domain there says nothing of their company. */
    private static final Set<String> WEBMAIL = Set.of("gmail.com", "googlemail.com", "icloud.com", "me.com", "orange.fr", "wanadoo.fr",
        "free.fr", "sfr.fr", "neuf.fr", "laposte.net", "bbox.fr", "aol.com", "proton.me", "protonmail.com", "pm.me", "zoho.com",
        "yandex.com", "mail.com");
    private static final Set<String> WEBMAIL_PREFIXES = Set.of("outlook", "hotmail", "live", "msn", "yahoo", "gmx", "ymail");
    private static final DateTimeFormatter SLOT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final UserRepository users;
    private final FreelanceRepository freelances;
    private final ContactRepository contacts;
    private final dev.swirlit.indezy.repository.ClientRepository clients;
    private final ContactInteractionRepository interactions;
    private final ProjectRepository projects;
    private final ProjectService projectService;
    private final InterviewStepService steps;
    private final AutopilotDraftRepository drafts;
    private final InboxEmailRepository emails;
    private final InboxReadingAiService reading;
    private final AiService ai;
    private final BookingPageRepository bookingPages;
    private final MailProperties properties;
    private final ResendMailer mailer;
    private final ReplyForwardComposer composer;
    private final Clock clock;
    private final org.springframework.transaction.PlatformTransactionManager transactions;
    private InterviewStepRepository stepRepository;
    private BookingRepository bookingRepository;

    @Autowired(required = false)
    void setCalendarRepositories(InterviewStepRepository interviewSteps, BookingRepository bookingRepo) {
        this.stepRepository = interviewSteps;
        this.bookingRepository = bookingRepo;
    }

    /** The address and what came through it lately; the address null until asked for, or while answers cannot be received. */
    public record Watcher(boolean available, String address, List<Handled> recent) {

        public Watcher {
            recent = List.copyOf(recent);
        }
    }

    /** A forwarded email and what was done with it. */
    public record Handled(Long id, String sender, String subject, InboxEmailKind kind, InboxEmailAction action, Long contactId,
                          Long projectId, LocalDateTime receivedAt) {
    }

    @Transactional(readOnly = true)
    public Watcher watcher(Long userId, Long freelanceId) {
        User user = users.findById(userId).orElseThrow(() -> new ResourceNotFoundException("User not found"));
        List<Handled> recent = emails.findTop20ByFreelanceIdOrderByCreatedAtDescIdDesc(freelanceId).stream()
            .map(email -> new Handled(email.getId(), email.getSender(), email.getSubject(), email.getKind(), email.getAction(),
                email.getContactId(), email.getProjectId(), email.getCreatedAt())).toList();
        return new Watcher(properties.replies(), properties.replies() ? address(user.getInboxToken()) : null, recent);
    }

    /** A new address for the member, the previous one then receiving nothing. */
    @Transactional
    public Watcher renew(Long userId, Long freelanceId) {
        if (!properties.replies()) {
            return watcher(userId, freelanceId);
        }
        User user = users.findById(userId).orElseThrow(() -> new ResourceNotFoundException("User not found"));
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        user.setInboxToken(HexFormat.of().formatHex(bytes));
        users.save(user);
        return watcher(userId, freelanceId);
    }

    /** Pauses/disables the inbox watcher by clearing its private address until re-enabled. */
    @Transactional
    public Watcher disable(Long userId, Long freelanceId) {
        User user = users.findById(userId).orElseThrow(() -> new ResourceNotFoundException("User not found"));
        user.setInboxToken(null);
        users.save(user);
        return watcher(userId, freelanceId);
    }

    private String address(String token) {
        return token == null ? null : LOCAL_PART + token + "@" + properties.replyDomain().strip().toLowerCase(Locale.ROOT);
    }

    /** Whether this received email was already handled (a webhook delivered twice). */
    @Transactional(readOnly = true)
    public boolean seen(String emailId) {
        return emails.existsByEmailId(emailId);
    }

    /** Handles an email forwarded by {@code user}: {@code from} is the envelope's sender, {@code received} the email. */
    public void receive(User user, String emailId, String from, ResendMailer.Received received) throws InterruptedException {
        Freelance workspace = freelances.findByEmail(user.getEmail()).orElse(null);
        if (workspace == null) {
            return;
        }
        String subject = Objects.toString(received.subject(), "").strip();
        String header = received.from() == null || received.from().isBlank() ? from : received.from();
        Sender resolved = resolveSender(header, received.text(), user.getEmail());
        String sender = resolved.address();
        InboxEmail email = new InboxEmail();
        email.setFreelanceId(workspace.getId());
        email.setEmailId(emailId);
        email.setSender(cut(sender, InboxEmail.TEXT_MAX));
        email.setSubject(cut(subject, InboxEmail.TEXT_MAX));
        email.setKind(InboxEmailKind.OTHER);
        email.setAction(InboxEmailAction.NONE);
        if (sender != null && CONFIRMATIONS.contains(sender)) {
            email.setKind(InboxEmailKind.FORWARDING_CONFIRMATION);
            email.setAction(forwardConfirmation(user, emailId, sender, subject, received.text()) ? InboxEmailAction.FORWARDED : InboxEmailAction.NONE);
            emails.save(email);
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock.withZone(PARIS));
        LocalDate today = now.toLocalDate();
        try {
            if (ai.status(user.getId()).available()) {
                // In a transaction of its own: what fails there is undone alone, and the email is still recorded.
                // Asked outside any transaction; what it calls for done in one of its own, undone alone when it fails.
                InboxReadingAiService.Read read = reading.read(user.getId(), subject, received.text(), profile(user, workspace, now), today);
                isolated().executeWithoutResult(status -> act(user, workspace, email, resolved, received, read, today));
            }
        } catch (RuntimeException e) {
            log.warn("A forwarded email of workspace {} could not be read: {}", workspace.getId(), e.getMessage());
            email.setAction(InboxEmailAction.NONE);
            email.setContactId(null);
            email.setProjectId(null);
        }
        emails.save(email);
    }

    private org.springframework.transaction.support.TransactionTemplate isolated() {
        org.springframework.transaction.support.TransactionTemplate template = new org.springframework.transaction.support.TransactionTemplate(transactions);
        template.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    /** Who wrote: their address, and the header that named them. */
    private record Sender(String address, String header) {

        @Override
        public String toString() {
            return "Sender[…]";
        }
    }

    private void act(User user, Freelance workspace, InboxEmail email, Sender from, ResendMailer.Received received,
                     InboxReadingAiService.Read read, LocalDate today) {
        String subject = Objects.toString(received.subject(), "").strip();
        String sender = from.address();
        email.setKind(read.kind());
        if (read.kind() == InboxEmailKind.OTHER || sender == null) {
            return;
        }
        Contact contact = contact(workspace, sender, from.header(), read.kind());
        Project project = contact == null ? null : project(workspace, contact);
        if (read.kind() == InboxEmailKind.INTERVIEW_INVITE && contact != null && project == null && contact.getClient() != null) {
            project = createInterviewProject(workspace, contact, subject, received.text(), user);
        }
        email.setContactId(contact == null ? null : contact.getId());
        email.setProjectId(project == null ? null : project.getId());
        if (contact != null) {
            record(contact, project, subject, email.getEmailId(), today);
        }
        switch (read.kind()) {
            case INTERVIEW_INVITE -> {
                if (project != null) {
                    interview(project, read.slots(), user);
                    email.setAction(InboxEmailAction.INTERVIEW_STEP);
                }
                draft(workspace, contact, project, subject, read.answer(), email);
            }
            case REJECTION -> {
                if (project != null) {
                    projectService.updateStatus(project.getId(), ProjectStatus.LOST, RefusedBy.RECRUITER, read.reason());
                    email.setAction(InboxEmailAction.MARKED_LOST);
                }
            }
            case AVAILABILITY_ASK -> draft(workspace, contact, project, subject, read.answer(), email);
            default -> {
                // Nothing else to do.
            }
        }
    }

    private Project createInterviewProject(Freelance workspace, Contact contact, String subject, String bodyText, User user) {
        String cleanSubject = stripReplyPrefixes(subject);
        boolean english = "en".equalsIgnoreCase(user.getLanguagePreference());
        String role = !cleanSubject.isBlank() ? cut(cleanSubject, InboxEmail.TEXT_MAX) :
            (english ? "Interview — " : "Entretien — ") + contact.getClient().getCompanyName();
        ProjectDto dto = new ProjectDto();
        dto.setRole(role);
        dto.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.REGIE);
        dto.setStatus(ProjectStatus.INTERVIEW);
        dto.setDailyRate(user.getTargetDailyRate() != null && user.getTargetDailyRate() > 0 ? user.getTargetDailyRate() : 0);
        if (bodyText != null && !bodyText.isBlank()) {
            dto.setDescription(cut(bodyText.strip(), 4_000));
        }
        dto.setClientId(contact.getClient().getId());
        dto.setFreelanceId(workspace.getId());
        ProjectDto created = projectService.create(dto);
        return created == null || created.getId() == null ? null : projects.findById(created.getId()).orElse(null);
    }

    private static String stripReplyPrefixes(String subject) {
        if (subject == null) {
            return "";
        }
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

    private InboxReadingAiService.Profile profile(User user, Freelance workspace, LocalDateTime now) {
        String link = bookingPages.findByFreelanceId(workspace.getId()).filter(dev.swirlit.indezy.model.BookingPage::isEnabled)
            .map(page -> properties.appUrl() + "/book/" + page.getSlug()).orElse(null);
        List<String> busy = new ArrayList<>();
        if (stepRepository != null) {
            stepRepository.findByFreelanceIdAndDateBetween(workspace.getId(), now, now.plusDays(14)).stream()
                .filter(step -> step.getDate() != null && step.getStatus() != StepStatus.CANCELED && step.getStatus() != StepStatus.FAILED)
                .map(InterviewStep::getDate)
                .sorted()
                .forEach(dt -> busy.add(dt + " to " + dt.plusHours(1)));
        }
        if (bookingRepository != null) {
            Instant instantNow = clock.instant();
            Instant horizon = instantNow.plus(Duration.ofDays(14));
            bookingRepository.findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(workspace.getId(), instantNow).stream()
                .filter(b -> b.getCancelledAt() == null && b.getStartsAt().isBefore(horizon))
                .forEach((Booking b) -> busy.add(LocalDateTime.ofInstant(b.getStartsAt(), PARIS) + " to " +
                    LocalDateTime.ofInstant(b.getEndsAt(), PARIS)));
        }
        return new InboxReadingAiService.Profile(workspace.getFullName(), workspace.getAvailabilityDate(), user.getTargetDailyRate(), link, busy, now);
    }

    /**
     * The sender's contact in the workspace; when unknown and the email asks something, a new contact with their
     * company: the one whose domain is the email's, else that of a contact on the same domain, else one created from
     * the domain. From a public mailbox provider, whose domain says nothing of the company, none unless already known.
     */
    private Contact contact(Freelance workspace, String sender, String header, InboxEmailKind kind) {
        List<Contact> all = contacts.findByFreelanceId(workspace.getId());
        Optional<Contact> known = all.stream().filter(contact -> contact.getEmail() != null && contact.getEmail().strip().equalsIgnoreCase(sender))
            .findFirst();
        if (known.isPresent()) {
            return known.get();
        }
        String domain = sender.substring(sender.indexOf('@') + 1);
        if (kind == InboxEmailKind.REJECTION || webmail(domain)) {
            return null;
        }
        Contact contact = new Contact();
        contact.setFreelance(workspace);
        String[] name = displayName(header, sender).orElseGet(() -> name(sender.substring(0, sender.indexOf('@'))));
        contact.setFirstName(cut(name[0], InboxEmail.TEXT_MAX));
        contact.setLastName(name[1] == null ? null : cut(name[1], InboxEmail.TEXT_MAX));
        contact.setEmail(sender);
        contact.setClient(company(workspace, domain, all));
        return contacts.save(contact);
    }

    /** The labels a country's registry puts under its code before the company's own: {@code co} of {@code acme.co.uk}. */
    private static final Set<String> SECOND_LEVELS = Set.of("co", "com", "org", "net", "gov", "gouv", "ac", "edu", "asso");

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

    /** The workspace's company of {@code domain}, found by its domain or a contact's, else created from the domain. */
    private Client company(Freelance workspace, String domain, List<Contact> all) {
        List<Client> companies = clients.findByFreelanceId(workspace.getId());
        Optional<Client> byDomain = companies.stream().filter(client -> client.getDomain() != null &&
            bare(client.getDomain()).equals(domain)).findFirst();
        if (byDomain.isPresent()) {
            return byDomain.get();
        }
        Optional<Client> byContact = all.stream().filter(other -> other.getClient() != null && other.getEmail() != null &&
            other.getEmail().strip().toLowerCase(Locale.ROOT).endsWith("@" + domain)).map(Contact::getClient).findFirst();
        if (byContact.isPresent()) {
            return byContact.get();
        }
        String name = companyName(domain);
        return clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(workspace.getId(), name).orElseGet(() -> {
            Client client = new Client();
            client.setCompanyName(cut(name, InboxEmail.TEXT_MAX));
            client.setCity("France");
            client.setIsFinal(false);
            client.setDomain(domain);
            client.setFreelance(workspace);
            return clients.save(client);
        });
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
        if (words.length < 2 || java.util.Arrays.stream(words).anyMatch(word -> !word.matches("\\p{L}++(?:['-]\\p{L}++)*+"))) {
            return Optional.empty();
        }
        return Optional.of(new String[] {words[0], String.join(" ", java.util.Arrays.asList(words).subList(1, words.length))});
    }

    /**
     * The first and last names an address's local part spells ("Jean", "Dupont" from {@code jean.dupont} or
     * {@code jean_dupont}, "Jean-Pierre" kept whole); a role or anything else ({@code recrutement}, {@code jdupont42})
     * as it is, with no last name.
     */
    static String[] name(String local) {
        String[] parts = local.split("[._]");
        if (parts.length < 2 || java.util.Arrays.stream(parts).anyMatch(part -> !part.matches("\\p{L}++(?:-\\p{L}++)*+"))) {
            return new String[] {local, null};
        }
        List<String> named = java.util.Arrays.stream(parts).map(InboxWatcherService::capitalized).toList();
        return new String[] {named.getFirst(), String.join(" ", named.subList(1, named.size()))};
    }

    /** "Jean-Pierre" from "jean-pierre". */
    private static String capitalized(String part) {
        return java.util.Arrays.stream(part.split("-")).map(word -> word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1))
            .collect(java.util.stream.Collectors.joining("-"));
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

    /** The open opportunity the contact last wrote about, else the latest changed one with their company. */
    private Project project(Freelance workspace, Contact contact) {
        // The contact's own exchanges, the latest first: not every exchange of the workspace for each email read.
        Optional<Project> last = interactions.findByContactIdOrderByOccurredOnDescIdDesc(contact.getId()).stream()
            .filter(interaction -> interaction.getProject() != null && open(interaction.getProject()))
            .map(ContactInteraction::getProject).findFirst();
        if (last.isPresent() || contact.getClient() == null) {
            return last.orElse(null);
        }
        return projects.findByClientIdOrMiddlemanId(contact.getClient().getId(), contact.getClient().getId()).stream()
            .filter(project -> project.getFreelance() != null && workspace.getId().equals(project.getFreelance().getId()) && open(project))
            .max(Comparator.comparing(project -> Objects.requireNonNullElse(project.getUpdatedAt(), LocalDateTime.MIN))).orElse(null);
    }

    private static boolean open(Project project) {
        return OPEN.contains(project.getStatus()) && project.getArchivedAt() == null;
    }

    private void record(Contact contact, Project project, String subject, String emailId, LocalDate today) {
        ContactInteraction exchange = new ContactInteraction();
        exchange.setContact(contact);
        exchange.setProject(project);
        exchange.setOccurredOn(today);
        exchange.setChannel(InteractionChannel.EMAIL);
        exchange.setDirection(InteractionDirection.INCOMING);
        exchange.setSummary(cut(subject.isEmpty() ? "Email" : subject, ContactInteraction.SUMMARY_MAX));
        exchange.setInboundEmailId(emailId);
        interactions.save(exchange);
    }

    /** An Interview step: on the slot when only one is offered, to plan with the slots in its notes otherwise. */
    private void interview(Project project, List<LocalDateTime> slots, User user) {
        boolean english = "en".equalsIgnoreCase(user.getLanguagePreference());
        InterviewStepDto step = new InterviewStepDto();
        step.setProjectId(project.getId());
        step.setTitle(english ? "Interview" : "Entretien");
        step.setStatus(slots.size() == 1 ? StepStatus.PLANNED : StepStatus.TO_PLAN);
        step.setDate(slots.size() == 1 ? slots.getFirst() : null);
        if (slots.size() > 1) {
            step.setNotes((english ? "Proposed slots: " : "Créneaux proposés : ") +
                String.join(", ", slots.stream().map(SLOT::format).toList()));
        }
        steps.create(step);
        if (project.getStatus() == ProjectStatus.CONTACT) {
            projectService.updateStatus(project.getId(), ProjectStatus.INTERVIEW, null, null);
        }
    }

    private void draft(Freelance workspace, Contact contact, Project project, String subject, String answer, InboxEmail email) {
        if (contact == null || answer == null || answer.isBlank()) {
            return;
        }
        AutopilotDraft draft = new AutopilotDraft();
        draft.setFreelanceId(workspace.getId());
        draft.setContactId(contact.getId());
        draft.setProjectId(project == null ? null : project.getId());
        String cleanSubject = stripReplyPrefixes(subject);
        String reply = cleanSubject.isEmpty() ? "Re:" : "Re: " + cleanSubject;
        draft.setSubject(cut(reply, AutopilotDraft.SUBJECT_MAX));
        draft.setBody(cut(answer, AutopilotDraft.BODY_MAX));
        draft.setAnswer(true);
        drafts.save(draft);
        if (email.getAction() == InboxEmailAction.NONE) {
            email.setAction(InboxEmailAction.DRAFTED);
        }
    }

    private boolean forwardConfirmation(User user, String emailId, String sender, String subject, String text) throws InterruptedException {
        DocumentLanguage language = "en".equalsIgnoreCase(user.getLanguagePreference()) ? DocumentLanguage.EN : DocumentLanguage.FR;
        try {
            mailer.send(composer.compose(new ReplyForwardComposer.Answer(user.getEmail().strip(), "Gmail", sender, subject, text, language,
                "inbox-forward-" + emailId)));
            return true;
        } catch (MailException e) {
            log.warn("The forwarding confirmation {} could not be sent on: {}", emailId, e.getMessage());
            return false;
        }
    }

    /** Resolves both the sender's email address and the header line carrying their display name (including forwarded headers). */
    static Sender resolveSender(String from, String text, String memberEmail) {
        String envelope = first(from);
        if (envelope != null && !envelope.equalsIgnoreCase(Objects.toString(memberEmail, "").strip())) {
            return new Sender(envelope, from);
        }
        Matcher line = FORWARDED_FROM.matcher(Objects.toString(text, ""));
        while (line.find()) {
            String rawLine = line.group(1);
            String found = first(rawLine);
            if (found != null && !found.equalsIgnoreCase(Objects.toString(memberEmail, "").strip())) {
                return new Sender(found, rawLine);
            }
        }
        return new Sender(null, from);
    }

    /**
     * Who wrote the email, in lower case: the envelope's sender, or, when the member forwarded it by hand (the sender is
     * the member), the first "From:" or "De :" line of the forwarded message.
     */
    static String sender(String from, String text, String memberEmail) {
        return resolveSender(from, text, memberEmail).address();
    }

    private static String first(String value) {
        return dev.swirlit.indezy.util.TextEmails.first(Objects.toString(value, ""))
            .map(address -> address.toLowerCase(Locale.ROOT))
            .orElse(null);
    }

    private static String cut(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
