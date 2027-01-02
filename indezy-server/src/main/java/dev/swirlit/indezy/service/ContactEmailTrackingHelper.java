package dev.swirlit.indezy.service;

import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import lombok.extern.slf4j.Slf4j;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Handles open tracking, GDPR objection links, sender copy delivery, and token generation for
 * {@link ContactEmailService}.
 */
@Slf4j
final class ContactEmailTrackingHelper {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final SecureRandom RANDOM = new SecureRandom();

    private ContactEmailTrackingHelper() {
    }

    static void opened(ContactInteractionRepository interactions, Clock clock, String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        Instant now = clock.instant();
        interactions.findByEmailToken(token).filter(interaction -> interaction.getEmailSentAt() != null)
            .filter(interaction -> !now.isBefore(interaction.getEmailSentAt().plus(ContactEmailService.SCAN_DELAY)))
            .filter(interaction -> now.isBefore(interaction.getEmailSentAt().plus(ContactEmailService.TRACKED_FOR)))
            // Counted in the database itself: a mail client fetching the image twice at once counts twice, neither failing.
            .ifPresent(interaction -> interactions.emailOpened(interaction.getId(), now));
    }

    static Optional<ContactEmailService.Objection> objection(ContactInteractionRepository interactions, String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return interactions.findByObjectionToken(token).map(interaction -> new ContactEmailService.Objection(
            interaction.getContact().getFullName(), senderOf(interaction.getContact())));
    }

    static boolean object(ContactInteractionRepository interactions, Clock clock,
                          ProspectionSequenceService prospectionSequences, String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        Optional<ContactInteraction> found = interactions.findByObjectionToken(token);
        if (found.isEmpty()) {
            return false;
        }
        Contact contact = found.get().getContact();
        if (!Boolean.TRUE.equals(contact.getDoNotContact())) {
            contact.setDoNotContact(true);
            ContactInteraction objection = new ContactInteraction();
            objection.setContact(contact);
            objection.setOccurredOn(LocalDate.now(clock.withZone(PARIS)));
            objection.setChannel(InteractionChannel.EMAIL);
            objection.setDirection(InteractionDirection.INCOMING);
            objection.setSummary("Asked not to be contacted again (link in a prospecting email)");
            interactions.save(objection);
        }
        if (prospectionSequences != null && contact.getId() != null) {
            prospectionSequences.stopForContact(contact.getId(), CampaignRecipientStatus.STOPPED_DNC);
        }
        return true;
    }

    static void sendCopy(ResendMailer mailer, Email copy) {
        try {
            mailer.send(copy);
        } catch (MailException e) {
            log.warn("The copy of an email sent through Indezy did not go: {}", e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 160 random bits in lower-case hex: a reply address's local part stays under 64 characters and survives lower-casing. */
    static String replyToken() {
        byte[] bytes = new byte[20];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    static String token() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String senderOf(Contact contact) {
        Freelance freelance = contact.getFreelance();
        String name = freelance == null ? "" : Stream.of(freelance.getFirstName(), freelance.getLastName()).filter(Objects::nonNull)
            .map(String::strip).filter(part -> !part.isEmpty()).collect(Collectors.joining(" "));
        return name.isEmpty() ? "Indezy" : name;
    }
}
