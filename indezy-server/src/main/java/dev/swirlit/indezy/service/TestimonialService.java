package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.TestimonialDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Testimonial;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.Tokens;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Testimonials (see docs/features.md#testimonials): the freelancer asks a contact through a link, the author writes
 * once without an account and agrees to be named, and the freelancer shows it on the public profile or keeps it hidden.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TestimonialService {

    static final Duration LINK_VALIDITY = Duration.ofDays(30);
    /** Requests not yet answered a workspace may have at once. */
    static final int MAX_OPEN_REQUESTS = 50;
    /** Requests emailed a workspace may ask in a day, so that Indezy's address is never a way to reach many strangers. */
    static final int MAX_EMAILED_A_DAY = 20;
    private static final int MAX_TOKEN_LENGTH = 128;
    private static final String LINK_INVALID = "This testimonial link is not valid or has expired";

    private final TestimonialRepository testimonials;
    private final ContactRepository contacts;
    private final FreelanceRepository freelances;
    private final UserRepository users;
    private final Clock clock;
    private WebhookPublisher webhooks;

    @Autowired(required = false)
    void setWebhooks(WebhookPublisher webhookPublisher) {
        this.webhooks = webhookPublisher;
    }

    @Transactional(readOnly = true)
    public List<TestimonialDtos.Testimonial> list(Long freelanceId) {
        return testimonials.findByFreelanceIdOrderByIdDesc(freelanceId).stream().map(TestimonialService::dto).toList();
    }

    /**
     * Asks a testimonial of a contact of the workspace (checked by the caller), with their email when they have one, or of
     * an external person, named with the email their link goes to (or, as before, of someone named, the link given by
     * hand); the token is shown once.
     */
    @Transactional
    public TestimonialDtos.Link request(Long freelanceId, TestimonialDtos.Request request) {
        if (testimonials.countByFreelanceIdAndStatus(freelanceId, TestimonialStatus.REQUESTED) >= MAX_OPEN_REQUESTS) {
            throw new InvalidStateException("At most " + MAX_OPEN_REQUESTS + " testimonials can wait for their author at once");
        }
        String recipient;
        String email;
        if (request.contactId() != null) {
            Contact contact = contacts.findById(request.contactId())
                .filter(c -> c.getFreelance() != null && freelanceId.equals(c.getFreelance().getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Contact not found"));
            recipient = name(contact);
            email = blankToNull(contact.getEmail());
        } else if (request.recipientEmail() != null || request.recipientFirstName() != null || request.recipientLastName() != null) {
            recipient = join(request.recipientFirstName(), request.recipientLastName());
            email = blankToNull(request.recipientEmail());
            if (blankToNull(request.recipientFirstName()) == null || blankToNull(request.recipientLastName()) == null || email == null) {
                throw new IllegalArgumentException("An external person is asked with their first name, last name and email");
            }
        } else {
            recipient = blankToNull(request.recipientName());
            email = null;
        }
        if (recipient == null || recipient.isBlank()) {
            throw new IllegalArgumentException("A testimonial is asked of a contact or of someone named");
        }
        // Creation times are written in the server's zone.
        if (email != null && testimonials.countByFreelanceIdAndRecipientEmailIsNotNullAndCreatedAtAfter(freelanceId,
            LocalDateTime.ofInstant(clock.instant().minus(Duration.ofDays(1)), ZoneId.systemDefault())) >= MAX_EMAILED_A_DAY) {
            throw new InvalidStateException("At most " + MAX_EMAILED_A_DAY + " testimonials can be emailed a day");
        }
        String token = Tokens.random();
        Testimonial testimonial = new Testimonial();
        testimonial.setFreelanceId(freelanceId);
        testimonial.setContactId(request.contactId());
        testimonial.setRecipientName(recipient);
        testimonial.setRecipientEmail(email == null ? null : email.toLowerCase(Locale.ROOT));
        testimonial.setTokenHash(Tokens.sha256Hex(token));
        testimonial.setExpiresAt(clock.instant().plus(LINK_VALIDITY));
        Testimonial saved = testimonials.save(testimonial);
        log.info("Asked testimonial {}", saved.getId());
        return new TestimonialDtos.Link(token, dto(saved));
    }

    /** Imports an external recommendation (e.g. from LinkedIn) as a pending (hidden) testimonial, idempotently. */
    @Transactional
    public TestimonialDtos.Testimonial importRecommendation(Long freelanceId, TestimonialDtos.ImportRequest request) {
        String author = request.authorName().strip();
        String text = request.text().strip();
        Optional<Testimonial> existing = testimonials.findByFreelanceIdOrderByIdDesc(freelanceId).stream()
            .filter(t -> t.getAuthorName() != null && t.getText() != null &&
                t.getAuthorName().strip().equalsIgnoreCase(author) && t.getText().strip().equals(text))
            .findFirst();
        if (existing.isPresent()) {
            return dto(existing.get());
        }
        Testimonial testimonial = new Testimonial();
        testimonial.setFreelanceId(freelanceId);
        testimonial.setRecipientName(author);
        testimonial.setAuthorName(author);
        testimonial.setAuthorTitle(blankToNull(request.authorTitle()));
        testimonial.setText(text);
        testimonial.setStatus(TestimonialStatus.HIDDEN);
        testimonial.setTokenHash(Tokens.sha256Hex(Tokens.random()));
        testimonial.setExpiresAt(clock.instant());
        testimonial.setReceivedAt(clock.instant());
        return dto(testimonials.save(testimonial));
    }

    /** Shows a received testimonial on the public profile, or hides it; one not yet written can be neither. */
    @Transactional
    public TestimonialDtos.Testimonial setStatus(Long freelanceId, Long id, TestimonialStatus status) {
        return setStatus(freelanceId, id, status, null);
    }

    /** Shows or hides a received testimonial, checking optimistic-lock version when supplied. */
    @Transactional
    public TestimonialDtos.Testimonial setStatus(Long freelanceId, Long id, TestimonialStatus status, Long expectedVersion) {
        if (status != TestimonialStatus.APPROVED && status != TestimonialStatus.HIDDEN) {
            throw new IllegalArgumentException("A testimonial is approved or hidden");
        }
        Testimonial testimonial = owned(freelanceId, id);
        OptimisticLocks.check(Testimonial.class, id, expectedVersion, testimonial.getVersion());
        if (testimonial.getStatus() == TestimonialStatus.REQUESTED) {
            throw new InvalidStateException("This testimonial has not been written yet");
        }
        testimonial.setStatus(status);
        return dto(testimonials.saveAndFlush(testimonial));
    }

    /** What the freelancer is emailed when an author submits a testimonial. */
    public record ReceivedNotice(Long testimonialId, Long freelanceId, String authorName, String authorTitle, String text) {

        @Override
        public String toString() {
            return "ReceivedNotice[testimonialId=" + testimonialId + "]";
        }
    }

    /** Renews an unanswered testimonial request: rotates the token and extends expiration by 30 days. */
    @Transactional
    public TestimonialDtos.Link renew(Long freelanceId, Long id) {
        return renew(freelanceId, id, null);
    }

    /** Renews an unanswered testimonial request with optional optimistic-lock version check. */
    @Transactional
    public TestimonialDtos.Link renew(Long freelanceId, Long id, Long version) {
        Testimonial testimonial = owned(freelanceId, id);
        OptimisticLocks.check(Testimonial.class, id, version, testimonial.getVersion());
        if (testimonial.getStatus() != TestimonialStatus.REQUESTED) {
            throw new InvalidStateException("Only a pending testimonial request can be renewed");
        }
        if (testimonial.getRecipientEmail() != null && testimonials.countByFreelanceIdAndRecipientEmailIsNotNullAndCreatedAtAfter(freelanceId,
            LocalDateTime.ofInstant(clock.instant().minus(Duration.ofDays(1)), ZoneId.systemDefault())) >= MAX_EMAILED_A_DAY) {
            throw new InvalidStateException("At most " + MAX_EMAILED_A_DAY + " testimonials can be emailed a day");
        }
        String token = Tokens.random();
        testimonial.setTokenHash(Tokens.sha256Hex(token));
        testimonial.setExpiresAt(clock.instant().plus(LINK_VALIDITY));
        Testimonial saved = testimonials.saveAndFlush(testimonial);
        log.info("Renewed testimonial request {}", saved.getId());
        return new TestimonialDtos.Link(token, dto(saved));
    }

    @Transactional
    public void delete(Long freelanceId, Long id) {
        delete(freelanceId, id, null);
    }

    @Transactional
    public void delete(Long freelanceId, Long id, Long version) {
        Testimonial existing = owned(freelanceId, id);
        OptimisticLocks.check(existing, version);
        testimonials.delete(existing);
    }

    /** What the author sees behind the link. */
    @Transactional(readOnly = true)
    public TestimonialDtos.PublicRequest open(String token) {
        Testimonial testimonial = byToken(token);
        String authorTitle = testimonial.getAuthorTitle() != null ? testimonial.getAuthorTitle() : defaultAuthorTitle(testimonial);
        return new TestimonialDtos.PublicRequest(freelancerName(testimonial.getFreelanceId()), testimonial.getRecipientName(),
            testimonial.getStatus() != TestimonialStatus.REQUESTED, authorTitle);
    }

    /** The author writes the testimonial, once; the freelancer then decides whether to show it. */
    @Transactional
    public TestimonialDtos.PublicRequest answer(String token, TestimonialDtos.Answer answer) {
        Testimonial testimonial = byToken(token);
        if (testimonial.getStatus() != TestimonialStatus.REQUESTED) {
            throw new InvalidStateException("This testimonial has already been written");
        }
        testimonial.setAuthorName(answer.authorName().strip());
        testimonial.setAuthorTitle(blankToNull(answer.authorTitle()));
        testimonial.setText(answer.text().strip());
        testimonial.setStatus(TestimonialStatus.RECEIVED);
        testimonial.setReceivedAt(clock.instant());
        testimonials.saveAndFlush(testimonial);
        if (webhooks != null) {
            webhooks.publish(testimonial.getFreelanceId(), WebhookEvent.TESTIMONIAL_RECEIVED, WebhookPayloads.testimonial(testimonial));
        }
        log.info("Received testimonial {}", testimonial.getId());
        return new TestimonialDtos.PublicRequest(freelancerName(testimonial.getFreelanceId()), testimonial.getRecipientName(), true,
            testimonial.getAuthorTitle());
    }

    /** Notification details for a received testimonial, read after the answer transaction commits. */
    @Transactional(readOnly = true)
    public Optional<ReceivedNotice> receivedNotice(String token) {
        Testimonial testimonial = byToken(token);
        if (testimonial.getStatus() != TestimonialStatus.RECEIVED) {
            return Optional.empty();
        }
        return Optional.of(new ReceivedNotice(testimonial.getId(), testimonial.getFreelanceId(), testimonial.getAuthorName(),
            testimonial.getAuthorTitle(), testimonial.getText()));
    }

    /** The approved testimonials, for the public profile, the latest first. */
    @Transactional(readOnly = true)
    public List<TestimonialDtos.Shown> approved(Long freelanceId) {
        return testimonials.findByFreelanceIdAndStatusOrderByReceivedAtDesc(freelanceId, TestimonialStatus.APPROVED).stream()
            .map(testimonial -> new TestimonialDtos.Shown(testimonial.getAuthorName(), testimonial.getAuthorTitle(), testimonial.getText()))
            .toList();
    }

    private Testimonial owned(Long freelanceId, Long id) {
        return testimonials.findByIdAndFreelanceId(id, freelanceId).orElseThrow(() -> new ResourceNotFoundException("Testimonial not found"));
    }

    private Testimonial byToken(String token) {
        if (token == null || token.isBlank() || token.length() > MAX_TOKEN_LENGTH) {
            throw new ResourceNotFoundException(LINK_INVALID);
        }
        return testimonials.findByTokenHash(Tokens.sha256Hex(token.strip()))
            .filter(testimonial -> testimonial.getExpiresAt().isAfter(clock.instant()) || testimonial.getStatus() != TestimonialStatus.REQUESTED)
            .filter(testimonial -> ownerActive(testimonial.getFreelanceId()))
            .orElseThrow(() -> new ResourceNotFoundException(LINK_INVALID));
    }

    private boolean ownerActive(Long freelanceId) {
        return freelances.findById(freelanceId)
            .flatMap(freelance -> users.findByEmail(freelance.getEmail()))
            .map(User::isActive)
            .orElse(false);
    }

    private String freelancerName(Long freelanceId) {
        return freelances.findById(freelanceId).map(TestimonialService::name).orElse("");
    }

    private static String name(Contact contact) {
        return join(contact.getFirstName(), contact.getLastName());
    }

    private static String name(Freelance freelance) {
        return join(freelance.getFirstName(), freelance.getLastName());
    }

    private static String join(String first, String last) {
        return String.join(" ", Stream.of(first, last).filter(Objects::nonNull).map(String::strip).filter(part -> !part.isEmpty()).toList());
    }

    private String defaultAuthorTitle(Testimonial testimonial) {
        if (testimonial.getContactId() == null) {
            return null;
        }
        return contacts.findById(testimonial.getContactId())
            .map(contact -> {
                String job = blankToNull(contact.getJobTitle());
                String company = contact.getClient() == null ? null : blankToNull(contact.getClient().getCompanyName());
                if (job != null && company != null) {
                    return job + ", " + company;
                }
                return job != null ? job : company;
            })
            .orElse(null);
    }

    private static TestimonialDtos.Testimonial dto(Testimonial testimonial) {
        return new TestimonialDtos.Testimonial(testimonial.getId(), testimonial.getContactId(), testimonial.getRecipientName(),
            testimonial.getRecipientEmail(), testimonial.getStatus(), testimonial.getExpiresAt(), testimonial.getAuthorName(), testimonial.getAuthorTitle(),
            testimonial.getText(), testimonial.getReceivedAt(), testimonial.getVersion());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
