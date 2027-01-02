package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.ContactEmailComposer;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.hibernate.Hibernate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Contact eligibility validation, interaction persistence, and email composition helpers
 * extracted from {@link ContactEmailService}.
 */
final class ContactEmailDeliveryHelper {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private ContactEmailDeliveryHelper() {
    }

    /** An email ready to go, recorded in the contact's exchanges, with the copy its sender asked for. */
    record Prepared(Email email, Long interactionId, ContactInteractionDto dto, Email copy) {

        @Override
        public String toString() {
            return "Prepared[interactionId=" + interactionId + "]";
        }
    }

    record Dependencies(ResendMailer mailer, ContactEmailComposer composer, ContactRepository contacts,
                        ContactInteractionRepository interactions, ProjectRepository projects,
                        FreelanceRepository freelances, UserRepository users, BookingPageRepository bookingPages,
                        MailProperties mailProperties, Clock clock) {
    }

    static Contact validateContactCanSend(Dependencies deps, Long userId, Long freelanceId, Long contactId) {
        if (!deps.mailer().configured()) {
            throw new InvalidStateException("Email cannot be sent from Indezy yet");
        }
        if (deps.users() != null && userId != null && deps.users().findById(userId).filter(User::isActive).isEmpty()) {
            throw new InvalidStateException("Account is not active");
        }
        Contact contact = deps.contacts().findById(contactId)
            .filter(found -> found.getFreelance() == null || freelanceId.equals(found.getFreelance().getId()))
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.CONTACT_NOT_FOUND, contactId)));
        if (Boolean.TRUE.equals(contact.getDoNotContact())) {
            throw new InvalidStateException("The contact asked not to be contacted");
        }
        if (contact.getEmailComplainedAt() != null) {
            throw new InvalidStateException("The contact reported a previous email as spam");
        }
        if (contact.getAnonymizedAt() != null) {
            throw new InvalidStateException("The contact has been anonymized");
        }
        if (contact.getEmail() == null || contact.getEmail().isBlank()) {
            throw new FieldRejectedException("contactId", "The contact has no email address");
        }
        Instant now = deps.clock().instant();
        if (deps.interactions().countByContactFreelanceIdAndEmailSentAtAfter(freelanceId, now.minus(Duration.ofDays(1))) >=
            ContactEmailService.DAILY_MAX) {
            throw new InvalidStateException("Up to " + ContactEmailService.DAILY_MAX +
                " emails a day go from Indezy: send this one from your mail app");
        }
        if (deps.interactions().countByContactId(contactId) >= ContactInteractionService.MAX_INTERACTIONS) {
            throw new InvalidStateException(
                String.format(ErrorMessages.CONTACT_INTERACTIONS_LIMIT, ContactInteractionService.MAX_INTERACTIONS));
        }
        // Eagerly initialize lazy client proxy inside the read transaction so off-TX asked(contact) never hits LazyInitializationException.
        if (contact.getClient() != null) {
            Hibernate.initialize(contact.getClient());
        }
        return contact;
    }

    static Prepared prepare(Dependencies deps, Long userId, Long freelanceId, Long contactId,
                            ContactEmailService.Message message, Email.Attachment extraAttachment,
                            ContactEmailAttachmentResolver.Attached preRenderedDossier) {
        Contact contact = validateContactCanSend(deps, userId, freelanceId, contactId);
        Freelance freelance = deps.freelances().findById(freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Workspace not found"));
        Instant now = deps.clock().instant();
        String bookingLink = ContactEmailAttachmentResolver.bookingLinkFor(deps.bookingPages(), deps.mailProperties(), freelanceId);
        String subject = ContactEmailAttachmentResolver.substituteBookingLink(message.subject().strip(), bookingLink);
        String body = ContactEmailAttachmentResolver.substituteBookingLink(message.body(), bookingLink);
        ContactInteraction interaction = new ContactInteraction();
        interaction.setContact(contact);
        interaction.setOccurredOn(LocalDate.now(deps.clock().withZone(PARIS)));
        interaction.setChannel(InteractionChannel.EMAIL);
        interaction.setDirection(InteractionDirection.OUTGOING);
        interaction.setSummary(subject.length() > ContactInteraction.SUMMARY_MAX ?
            subject.substring(0, ContactInteraction.SUMMARY_MAX) : subject);
        interaction.setProject(message.projectId() == null ? null : deps.projects().findById(message.projectId())
            .filter(project -> project.getFreelance() != null && freelanceId.equals(project.getFreelance().getId()))
            .orElse(null));
        interaction.setEmailSentAt(now);
        interaction.setEmailToken(message.track() ? ContactEmailTrackingHelper.token() : null);
        interaction.setEmailOpens(0);
        interaction.setCampaignId(message.campaignId());
        interaction.setObjectionToken(message.campaignId() == null ? null : ContactEmailTrackingHelper.token());
        // Answers come back through Indezy when a reply address is set up: the exchange is marked answered, the answer forwarded.
        boolean replies = deps.mailProperties() != null && deps.mailProperties().replies() &&
            deps.mailProperties().replyDomain() != null && !deps.mailProperties().replyDomain().isBlank();
        interaction.setReplyToken(replies ? ContactEmailTrackingHelper.replyToken() : null);
        deps.interactions().save(interaction);

        String sender = Stream.of(freelance.getFirstName(), freelance.getLastName()).filter(Objects::nonNull).map(String::strip)
            .filter(part -> !part.isEmpty()).collect(Collectors.joining(" "));
        String name = sender.isEmpty() ? "Indezy" : sender;
        DocumentLanguage language = message.language() == null ? DocumentLanguage.FR : message.language();
        String key = "contact-email-" + UUID.randomUUID();
        String replyTo = replies ?
            "reply+" + interaction.getReplyToken() + "@" + deps.mailProperties().replyDomain().strip() :
            freelance.getEmail();
        Email email = deps.composer().compose(contact.getEmail().strip(), subject, body, new ContactEmailComposer.Sender(name,
            replyTo), language, new ContactEmailComposer.Delivery(interaction.getEmailToken(), key, interaction.getObjectionToken()));
        List<Email.Attachment> files = new ArrayList<>();
        if (extraAttachment != null) {
            files.add(extraAttachment);
        }
        if (preRenderedDossier != null) {
            interaction.setCvProfileId(preRenderedDossier.profileId());
            interaction.setCvVersionId(preRenderedDossier.versionId());
            files.add(new Email.Attachment(preRenderedDossier.file().fileName(), preRenderedDossier.contentType(),
                preRenderedDossier.file().content()));
        }
        if (!files.isEmpty()) {
            email = email.withAttachments(files);
        }
        Email copy = message.copy() && freelance.getEmail() != null ?
            deps.composer().copy(freelance.getEmail(), contact.getFullName(), subject, body, language, key + "-copy") : null;
        return new Prepared(email, interaction.getId(), ContactInteractionService.toDto(interaction), copy);
    }
}
