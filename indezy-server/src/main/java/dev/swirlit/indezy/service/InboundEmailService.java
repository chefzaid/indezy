package dev.swirlit.indezy.service;

import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.mail.ReplyForwardComposer;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.mail.WebhookSignature;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Answers to emails sent from Indezy (see docs/features.md#emails-sent-from-indezy): Resend's {@code email.received}
 * webhook, its signature checked, for a reply address {@code reply+<token>@<reply domain>}: the email it answers is
 * marked answered, the answer recorded as an incoming exchange of the contact (which stops a reminder and counts in the
 * campaigns' results), and forwarded to the freelancer, a webhook delivered twice counting once.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InboundEmailService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern ADDRESS = Pattern.compile("reply\\+([0-9a-f]{40})@(.+)");
    private static final Pattern INBOX = Pattern.compile("inbox\\+([0-9a-f]{40})@(.+)");
    private static final Pattern EXPENSE = Pattern.compile("expenses\\+([0-9a-f]{40})@(.+)");

    private final MailProperties properties;
    private final ResendMailer mailer;
    private final ReplyForwardComposer composer;
    private final ContactInteractionRepository interactions;
    private final UserRepository users;
    private final Clock clock;
    private final Transactions transactions;

    private AnswerFollowThroughService followThrough;
    private InboxWatcherService watcher;
    private RecurringExpenseService recurringExpenses;
    private ProspectionSequenceService prospectionSequences;
    private dev.swirlit.indezy.repository.ContactRepository contacts;

    /** What sorts the answers with the AI and acts on them; without it, they stay unsorted. */
    @Autowired(required = false)
    void setFollowThrough(AnswerFollowThroughService answerFollowThrough) {
        this.followThrough = answerFollowThrough;
    }

    /** The inbox watcher, for the emails forwarded to a member's {@code inbox+<token>} address. */
    @Autowired(required = false)
    void setWatcher(InboxWatcherService inboxWatcher) {
        this.watcher = inboxWatcher;
    }

    /** Expense forwarding receiver for {@code expenses+<token>@<reply domain>} emails. */
    @Autowired(required = false)
    void setRecurringExpenses(RecurringExpenseService service) {
        this.recurringExpenses = service;
    }

    /** Stops active drip sequences immediately when a contact replies, bounces or complains. */
    @Autowired(required = false)
    void setProspectionSequences(ProspectionSequenceService service) {
        this.prospectionSequences = service;
    }

    /** Contacts repository used to flag bounced/complained addresses from Resend delivery webhooks. */
    @Autowired(required = false)
    void setContacts(dev.swirlit.indezy.repository.ContactRepository contactRepository) {
        this.contacts = contactRepository;
    }

    /** What came of a webhook: refused (bad signature), ignored (not an answer to an email of Indezy), or recorded. */
    public enum Outcome {
        REFUSED,
        IGNORED,
        RECORDED
    }

    /** The webhook's headers and raw body, as Resend signs them. */
    public record Delivery(String id, String timestamp, String signature, String body) {

        @Override
        public String toString() {
            return "Delivery[" + id + "]";
        }
    }

    /** What recording an answer needs, read before the AI sorts it: the email of Indezy answered and who to forward it to. */
    private record Answered(Long originalId, String summary, String freelancer, DocumentLanguage language, String contactName, String contactEmail) {

        @Override
        public String toString() {
            return "Answered[originalId=" + originalId + "]";
        }
    }

    /**
     * Records an answer to an email of Indezy, or hands an email forwarded to a member's inbox address to the watcher.
     * The email is fetched and the AI asked outside any transaction, so neither holds a database connection while it
     * answers; what is read before and recorded after each runs in a short one.
     */
    public Outcome receive(Delivery delivery) throws InterruptedException {
        if (!properties.replies() || !WebhookSignature.valid(properties.inboundSecret(), delivery.id(), delivery.timestamp(),
                delivery.signature(), delivery.body(), clock.instant())) {
            return Outcome.REFUSED;
        }
        JsonNode event = JSON.readTree(delivery.body());
        JsonNode data = event.path("data");
        String eventType = event.path("type").asString("");
        if ("email.bounced".equals(eventType) || "email.complained".equals(eventType)) {
            return recordDeliveryProblem(eventType, data);
        }
        String emailId = data.path("email_id").asString("");
        if (!"email.received".equals(eventType) || emailId.isBlank() ||
                transactions.read(() -> interactions.existsByInboundEmailId(emailId))) {
            return Outcome.IGNORED;
        }
        List<String> recipients = recipients(data);
        Optional<Answered> answered = transactions.read(() -> answered(recipients).map(this::facts));
        if (answered.isEmpty()) {
            return forwarded(recipients, emailId, data.path("from").asString(""));
        }
        Answered facts = answered.get();
        ResendMailer.Received received = mailer.received(emailId);
        String subject = received.subject().isBlank() ? facts.summary() : received.subject().strip();
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        AnswerFollowThroughService sorter = followThrough;
        Optional<AnswerFollowThroughService.Sorted> sorted = sorter == null ? Optional.empty() :
            sorter.sort(facts.freelancer(), subject, received.text(), today);
        try {
            transactions.run(() -> record(facts.originalId(), emailId, subject, today, sorter, sorted));
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // Concurrent Resend webhook delivery already recorded this inbound_email_id.
            return Outcome.IGNORED;
        }
        if (facts.freelancer() != null && !facts.freelancer().isBlank()) {
            String from = data.path("from").asString(facts.contactEmail());
            try {
                mailer.send(composer.compose(new ReplyForwardComposer.Answer(facts.freelancer().strip(), facts.contactName(), from, subject,
                    received.text(), facts.language(), "reply-forward-" + emailId)));
            } catch (MailException e) {
                // The answer stays recorded: the member reads it in Resend's received emails or the contact's exchanges.
                log.warn("The answer {} could not be forwarded: {}", emailId, e.getMessage());
            }
        }
        return Outcome.RECORDED;
    }

    private Answered facts(ContactInteraction original) {
        Contact contact = original.getContact();
        String freelancer = contact.getFreelance() == null ? null : contact.getFreelance().getEmail();
        DocumentLanguage language = freelancer == null || freelancer.isBlank() ? DocumentLanguage.FR : users.findByEmail(freelancer)
            .map(user -> "en".equalsIgnoreCase(user.getLanguagePreference()) ? DocumentLanguage.EN : DocumentLanguage.FR).orElse(DocumentLanguage.FR);
        return new Answered(original.getId(), original.getSummary(), freelancer, language, contact.getFullName(), contact.getEmail());
    }

    /** The answer kept with the contact's exchanges, the email it answers marked replied, and what its sorting calls for done. */
    private void record(Long originalId, String emailId, String subject, LocalDate today, AnswerFollowThroughService sorter,
                        Optional<AnswerFollowThroughService.Sorted> sorted) {
        ContactInteraction original = interactions.findById(originalId).orElseThrow();
        original.setReplied(true);
        ContactInteraction answer = new ContactInteraction();
        answer.setContact(original.getContact());
        answer.setProject(original.getProject());
        answer.setOccurredOn(today);
        answer.setChannel(InteractionChannel.EMAIL);
        answer.setDirection(InteractionDirection.INCOMING);
        answer.setSummary(subject.length() > ContactInteraction.SUMMARY_MAX ? subject.substring(0, ContactInteraction.SUMMARY_MAX) : subject);
        answer.setInboundEmailId(emailId);
        sorted.ifPresent(found -> sorter.apply(found, answer, original, subject, today));
        interactions.save(answer);
        if (prospectionSequences != null && original.getContact() != null) {
            prospectionSequences.stopForContact(original.getContact().getId(),
                dev.swirlit.indezy.model.enums.CampaignRecipientStatus.REPLIED);
        }
    }

    /** Records a Resend {@code email.bounced} or {@code email.complained} event on matching workspace contacts. */
    private Outcome recordDeliveryProblem(String eventType, JsonNode data) {
        dev.swirlit.indezy.repository.ContactRepository repo = this.contacts;
        if (repo == null) {
            return Outcome.IGNORED;
        }
        List<String> targets = recipients(data);
        if (targets.isEmpty()) {
            return Outcome.IGNORED;
        }
        boolean complained = "email.complained".equals(eventType);
        String rawReason = complained ? "Spam complaint" : data.path("bounce").path("message").asString(
            data.path("bounce").path("type").asString("Email bounced"));
        String reason = rawReason != null && rawReason.length() > 255 ? rawReason.substring(0, 255) : rawReason;
        java.time.LocalDateTime now = java.time.LocalDateTime.now(clock.withZone(PARIS));
        List<String> addresses = targets.stream()
            .map(InboundEmailService::address)
            .filter(addr -> !addr.isBlank())
            .distinct()
            .toList();
        if (addresses.isEmpty()) {
            return Outcome.IGNORED;
        }
        Boolean updated = transactions.write(() -> {
            List<Contact> matched = repo.findByLowerEmailIn(addresses);
            if (matched.isEmpty()) {
                return false;
            }
            for (Contact contact : matched) {
                if (complained) {
                    contact.setEmailComplainedAt(now);
                    contact.setDoNotContact(true);
                } else {
                    contact.setEmailBouncedAt(now);
                    contact.setEmailBounceReason(reason);
                }
            }
            repo.saveAllAndFlush(matched);
            if (prospectionSequences != null) {
                List<Long> contactIds = matched.stream().map(Contact::getId).toList();
                prospectionSequences.stopForContacts(contactIds,
                    complained ? dev.swirlit.indezy.model.enums.CampaignRecipientStatus.STOPPED_DNC :
                        dev.swirlit.indezy.model.enums.CampaignRecipientStatus.OPTED_OUT);
            }
            return true;
        });
        return Boolean.TRUE.equals(updated) ? Outcome.RECORDED : Outcome.IGNORED;
    }

    /** "reply+…@replies.swirlit.dev" from "Name <reply+…@Replies.swirlit.dev>", in lower case. */
    static String address(String recipient) {
        int open = recipient.indexOf('<');
        int close = recipient.indexOf('>', open + 1);
        String address = open >= 0 && close > open ? recipient.substring(open + 1, close) : recipient;
        return address.strip().toLowerCase(Locale.ROOT);
    }

    private static List<String> recipients(JsonNode data) {
        List<String> recipients = new ArrayList<>();
        data.path("to").forEach(node -> recipients.add(node.asString("")));
        data.path("received_for").forEach(node -> recipients.add(node.asString("")));
        return recipients;
    }

    /** An email a member forwarded to their inbox watcher address, handed to the watcher once; ignored otherwise. */
    private Outcome forwarded(List<String> recipients, String emailId, String from) throws InterruptedException {
        InboxWatcherService inbox = watcher;
        RecurringExpenseService expenseService = recurringExpenses;
        String domain = properties.replyDomain().strip().toLowerCase(Locale.ROOT);
        for (String recipient : recipients) {
            String addr = address(recipient);
            Matcher expMatch = EXPENSE.matcher(addr);
            if (expenseService != null && expMatch.matches() && expMatch.group(2).equals(domain)) {
                Optional<User> owner = users.findByExpenseForwardToken(expMatch.group(1)).filter(User::isActive);
                if (owner.isPresent()) {
                    ResendMailer.Received received = mailer.received(emailId);
                    try {
                        return expenseService.ingestForwardedEmail(owner.get(), emailId, from, received) ?
                            Outcome.RECORDED : Outcome.IGNORED;
                    } catch (org.springframework.dao.DataIntegrityViolationException e) {
                        return Outcome.IGNORED;
                    }
                }
            }
            Matcher match = INBOX.matcher(addr);
            if (inbox != null && match.matches() && match.group(2).equals(domain)) {
                Optional<User> owner = users.findByInboxToken(match.group(1)).filter(User::isActive);
                if (owner.isPresent()) {
                    if (inbox.seen(emailId)) {
                        return Outcome.IGNORED;
                    }
                    try {
                        inbox.receive(owner.get(), emailId, from, mailer.received(emailId));
                        return Outcome.RECORDED;
                    } catch (org.springframework.dao.DataIntegrityViolationException e) {
                        return Outcome.IGNORED;
                    }
                }
            }
        }
        return Outcome.IGNORED;
    }

    /** The email of Indezy an answer is for: the first of its recipients that is a reply address of the reply domain. */
    private Optional<ContactInteraction> answered(List<String> recipients) {
        String domain = properties.replyDomain().strip().toLowerCase(Locale.ROOT);
        for (String recipient : recipients) {
            Matcher match = ADDRESS.matcher(address(recipient));
            if (match.matches() && match.group(2).equals(domain)) {
                Optional<ContactInteraction> found = interactions.findByReplyToken(match.group(1));
                if (found.isPresent()) {
                    return found;
                }
            }
        }
        return Optional.empty();
    }
}
