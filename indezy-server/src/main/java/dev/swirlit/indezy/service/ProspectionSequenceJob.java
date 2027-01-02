package dev.swirlit.indezy.service;

import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.CampaignRecipient;
import dev.swirlit.indezy.model.CampaignSequenceStep;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.CampaignSequenceStepRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Dispatches due prospection drip sequence steps outside database transactions, advancing each
 * recipient to the next step or marking them {@link CampaignRecipientStatus#COMPLETED}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProspectionSequenceJob {

    private static final int BATCH_LIMIT = 50;
    private static final Duration LEASE_DURATION = Duration.ofMinutes(15);

    private final CampaignRecipientRepository recipients;
    private final CampaignSequenceStepRepository steps;
    private final ContactRepository contacts;
    private final ContactInteractionRepository interactions;
    private final FreelanceRepository freelances;
    private final UserRepository users;
    private final BookingPageRepository bookingPages;
    private final ContactEmailService contactEmails;
    private final MailProperties mailProperties;
    private final Transactions transactions;
    private final Clock clock;

    private record DispatchTask(Long recipientId, Long userId, Long freelanceId, Long contactId,
                                Long campaignId, int stepOrder, ContactEmailService.Message message) {
    }

    /** Polls due {@link CampaignRecipientStatus#ACTIVE} sequence recipients and sends their current step. */
    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT5M")
    public int dispatchDue() {
        Instant now = clock.instant();
        List<CampaignRecipient> due = transactions.read(() ->
            recipients.findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(
                CampaignRecipientStatus.ACTIVE, now, org.springframework.data.domain.PageRequest.of(0, BATCH_LIMIT)));
        int sent = 0;
        for (CampaignRecipient candidate : due) {
            DispatchTask task;
            try {
                task = transactions.write(() -> claimAndPrepare(candidate.getId(), now));
            } catch (org.springframework.dao.OptimisticLockingFailureException e) {
                log.debug("Sequence recipient {} claimed concurrently by another replica", candidate.getId());
                continue;
            }
            if (task == null) {
                continue;
            }
            try {
                contactEmails.send(task.userId(), task.freelanceId(), task.contactId(), task.message());
                transactions.write(() -> {
                    advanceAfterSend(task.recipientId(), task.campaignId(), task.stepOrder(), now);
                    return null;
                });
                sent++;
            } catch (InvalidStateException e) {
                log.debug("Sequence recipient {} skipped: {}", task.recipientId(), e.getMessage());
                transactions.write(() -> {
                    deferOrStop(task.recipientId(), e.getMessage(), now);
                    return null;
                });
            } catch (RuntimeException e) {
                log.warn("Sequence recipient {} delivery error ({}); will retry after lease",
                    task.recipientId(), e.getClass().getSimpleName());
            }
        }
        return sent;
    }

    private DispatchTask claimAndPrepare(Long recipientId, Instant now) {
        CampaignRecipient r = recipients.findById(recipientId).orElse(null);
        if (r == null || r.getStatus() != CampaignRecipientStatus.ACTIVE ||
            r.getNextSendAt() == null || r.getNextSendAt().isAfter(now)) {
            return null;
        }
        Contact contact = contacts.findWithClientById(r.getContactId()).orElse(null);
        if (contact == null || !ProspectionSequenceService.isContactable(contact)) {
            r.setStatus(CampaignRecipientStatus.STOPPED_DNC);
            r.setNextSendAt(null);
            recipients.saveAndFlush(r);
            return null;
        }
        Freelance freelance = freelances.findById(r.getFreelanceId()).orElse(null);
        User owner = freelance == null || freelance.getEmail() == null ? null :
            users.findByEmail(freelance.getEmail()).filter(User::isActive).orElse(null);
        if (owner == null) {
            return null;
        }
        List<ContactInteraction> exchanges = interactions.findByContactIdOrderByOccurredOnDescIdDesc(contact.getId());
        boolean inTouch = exchanges.stream()
            .filter(ex -> !isOwnCampaignEmail(ex, r.getCampaignId()))
            .map(ContactInteraction::getCreatedAt)
            .anyMatch(ts -> ts != null && r.getCreatedAt() != null && ts.isAfter(r.getCreatedAt()));
        if (inTouch) {
            r.setStatus(CampaignRecipientStatus.REPLIED);
            r.setNextSendAt(null);
            recipients.saveAndFlush(r);
            return null;
        }
        List<CampaignSequenceStep> ordered = steps.findByCampaignIdOrderByStepOrderAsc(r.getCampaignId());
        Optional<CampaignSequenceStep> stepOpt = ordered.stream()
            .filter(s -> s.getStepOrder() == r.getCurrentStep())
            .findFirst();
        if (stepOpt.isEmpty()) {
            r.setStatus(CampaignRecipientStatus.COMPLETED);
            r.setNextSendAt(null);
            recipients.saveAndFlush(r);
            return null;
        }
        CampaignSequenceStep step = stepOpt.get();
        // Push nextSendAt forward as a short HA lease before releasing the transaction for HTTP delivery.
        r.setNextSendAt(now.plus(LEASE_DURATION));
        recipients.saveAndFlush(r);

        String bookingUrl = step.isIncludeBookingLink() ? activeBookingUrl(r.getFreelanceId()) : null;
        String subject = renderTemplate(step.getSubjectTemplate(), contact, bookingUrl);
        String body = renderTemplate(step.getBodyTemplate(), contact, bookingUrl);
        if (bookingUrl != null && !body.contains(bookingUrl)) {
            body = body + "\n\n" + bookingUrl;
        }
        DocumentLanguage lang = "en".equalsIgnoreCase(owner.getLanguagePreference()) ?
            DocumentLanguage.EN : DocumentLanguage.FR;
        ContactEmailService.Message message = new ContactEmailService.Message(
            null, subject, body, true, false, lang, false, r.getCampaignId(),
            null, null, null, null, false);
        return new DispatchTask(r.getId(), owner.getId(), r.getFreelanceId(), contact.getId(),
            r.getCampaignId(), step.getStepOrder(), message);
    }

    private void advanceAfterSend(Long recipientId, Long campaignId, int sentStepOrder, Instant now) {
        CampaignRecipient r = recipients.findById(recipientId).orElse(null);
        if (r == null || r.getStatus() != CampaignRecipientStatus.ACTIVE || r.getCurrentStep() != sentStepOrder) {
            return;
        }
        Optional<CampaignSequenceStep> next = steps.findByCampaignIdOrderByStepOrderAsc(campaignId).stream()
            .filter(s -> s.getStepOrder() > sentStepOrder)
            .findFirst();
        if (next.isPresent()) {
            r.setCurrentStep(next.get().getStepOrder());
            r.setNextSendAt(ProspectionSequenceService.nextBusinessSlot(now, Math.max(1, next.get().getDelayBusinessDays())));
        } else {
            r.setStatus(CampaignRecipientStatus.COMPLETED);
            r.setNextSendAt(null);
        }
        recipients.saveAndFlush(r);
    }

    private void deferOrStop(Long recipientId, String message, Instant now) {
        CampaignRecipient r = recipients.findById(recipientId).orElse(null);
        if (r == null || r.getStatus() != CampaignRecipientStatus.ACTIVE) {
            return;
        }
        String lower = message == null ? "" : message.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("not to be contacted") || lower.contains("no email")) {
            r.setStatus(CampaignRecipientStatus.STOPPED_DNC);
            r.setNextSendAt(null);
        } else {
            r.setNextSendAt(ProspectionSequenceService.nextBusinessSlot(now, 1));
        }
        recipients.saveAndFlush(r);
    }

    private String activeBookingUrl(Long freelanceId) {
        BookingPage page = bookingPages.findByFreelanceId(freelanceId).orElse(null);
        if (page == null || !page.isEnabled() || page.getSlug() == null || page.getSlug().isBlank()) {
            return null;
        }
        String base = mailProperties != null ? mailProperties.appUrl() : "";
        return base.isEmpty() ? null : base + "/book/" + page.getSlug();
    }

    private static boolean isOwnCampaignEmail(ContactInteraction ex, Long campaignId) {
        return Objects.equals(campaignId, ex.getCampaignId()) && ex.getEmailSentAt() != null;
    }

    private static String renderTemplate(String template, Contact c, String bookingUrl) {
        String first = c.getFirstName() != null ? c.getFirstName().strip() : "";
        String last = c.getLastName() != null ? c.getLastName().strip() : "";
        String full = c.getFullName() != null ? c.getFullName().strip() : "";
        String company = c.getClient() != null && c.getClient().getCompanyName() != null ?
            c.getClient().getCompanyName().strip() : "";
        String result = template == null ? "" : template;
        result = result.replace("{{firstName}}", first)
            .replace("{{lastName}}", last)
            .replace("{{fullName}}", full)
            .replace("{{company}}", company)
            .replace("{{bookingLink}}", bookingUrl != null ? bookingUrl : "");
        return result.strip();
    }
}
