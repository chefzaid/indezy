package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ScheduledContactEmail;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Emails to contacts sent later from Indezy, spread over working days (see docs/features.md#emails-sent-from-indezy):
 * Monday to Friday but public holidays, 9:00 to 17:00 in Paris, a daily cap, evenly apart within a day. Each goes as
 * {@link ContactEmailService#send} sends it, recorded in the contact's exchanges then; one whose contact was in touch since
 * it was planned, or asked not to be contacted, is dropped unsent.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ContactEmailScheduleService {

    static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    static final LocalTime OPENS = LocalTime.of(9, 0);
    static final LocalTime CLOSES = LocalTime.of(17, 0);
    /** The first email of a plan made today goes this long after it at the earliest. */
    static final Duration FIRST_DELAY = Duration.ofMinutes(5);
    static final int DAYS_MAX = 10;
    /** A workspace keeps at most this many emails waiting. */
    static final int WAITING_MAX = 200;
    static final int ATTEMPTS_MAX = 5;
    /** A replica that took an email this long ago and did not send it stopped: another may take it. */
    private static final Duration STALE = Duration.ofMinutes(10);
    private static final int BATCH = 20;

    private final ScheduledContactEmailRepository scheduled;
    private final ContactRepository contacts;
    private final ContactInteractionRepository interactions;
    private final ContactEmailService emails;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private UserRepository users;
    private CvProfileService cvProfiles;

    @Autowired(required = false)
    void setUsers(UserRepository users) {
        this.users = users;
    }

    @Autowired(required = false)
    void setCvProfiles(CvProfileService cvProfiles) {
        this.cvProfiles = cvProfiles;
    }

    /** An email to plan: its contact, subject and body, and the CV profile it carries in place of the plan's (none for the plan's). */
    public record Draft(Long contactId, String subject, String body, Long cvProfileId) {

        public Draft(Long contactId, String subject, String body) {
            this(contactId, subject, body, null);
        }

        // Spring MVC logs bodies through toString at DEBUG: never the subject or the message.
        @Override
        public String toString() {
            return "Draft[contactId=" + contactId + "]";
        }
    }

    /** The plan: the emails, sent over this many working days, at most this many a day. */
    public record Plan(List<Draft> emails, boolean dossier, DocumentLanguage language, int days, int dailyMax, Long campaignId, Long cvProfileId) {

        public Plan(List<Draft> emails, boolean dossier, DocumentLanguage language, int days, int dailyMax) {
            this(emails, dossier, language, days, dailyMax, null, null);
        }

        public Plan {
            emails = List.copyOf(emails);
        }

        @Override
        public String toString() {
            return "Plan[count=" + emails.size() + ", days=" + days + ", dailyMax=" + dailyMax + "]";
        }
    }

    /** An email waiting to go (or failed after retries): to whom, about what, when, and any failure details. */
    public record Waiting(Long id, Long contactId, String name, String company, String subject, Instant sendAt, boolean reminder,
                          Instant failedAt, String lastError, Long version) {

        public Waiting(Long id, Long contactId, String name, String company, String subject, Instant sendAt, boolean reminder) {
            this(id, contactId, name, company, subject, sendAt, reminder, null, null, null);
        }

        @Override
        public String toString() {
            return "Waiting[id=" + id + ", contactId=" + contactId + ", reminder=" + reminder + "]";
        }
    }

    /** Full scheduled email representation for the GDPR account export (including the authored body text). */
    public record ExportedWaiting(Long id, Long contactId, String name, String company, String subject, String body,
                                  boolean dossier, DocumentLanguage language, Instant sendAt, boolean reminder,
                                  Instant failedAt, String lastError) {

        @Override
        public String toString() {
            return "ExportedWaiting[id=" + id + ", contactId=" + contactId + ", reminder=" + reminder + "]";
        }
    }

    /** Plans the emails, the first soonest; the times they go, in order. */
    @Transactional
    public List<Waiting> schedule(Long userId, Long freelanceId, Plan plan) {
        if (plan.days() < 1 || plan.days() > DAYS_MAX || plan.dailyMax() < 1 || plan.dailyMax() > ContactEmailService.DAILY_MAX) {
            throw new IllegalArgumentException("Emails are spread over 1 to " + DAYS_MAX + " working days, 1 to " + ContactEmailService.DAILY_MAX + " a day");
        }
        if (scheduled.countByFreelanceIdAndFailedAtIsNull(freelanceId) + plan.emails().size() > WAITING_MAX) {
            throw new InvalidStateException("Up to " + WAITING_MAX + " emails wait to go at a time");
        }
        List<Instant> times = slots(clock.instant(), plan.emails().size(), plan.days(), plan.dailyMax());
        Map<Long, Contact> contactsById = ContactEmailScheduleSlotAndDispatchHelper.loadWorkspaceContacts(
            contacts, freelanceId, plan.emails());
        ContactEmailScheduleSlotAndDispatchHelper.validateCvProfiles(cvProfiles, freelanceId, plan);
        List<ScheduledContactEmail> batch = new ArrayList<>();
        for (int index = 0; index < plan.emails().size(); index++) {
            Draft draft = plan.emails().get(index);
            Contact contact = contactsById.get(draft.contactId());
            if (contact == null) {
                throw new ResourceNotFoundException("Contact not found with id: " + draft.contactId());
            }
            ScheduledContactEmail email = new ScheduledContactEmail();
            email.setFreelanceId(freelanceId);
            email.setUserId(userId);
            email.setContact(contact);
            email.setSubject(draft.subject().strip());
            email.setBody(draft.body());
            email.setDossier(plan.dossier());
            email.setCvProfileId(!plan.dossier() ? null : draft.cvProfileId() != null ? draft.cvProfileId() : plan.cvProfileId());
            email.setLanguage(plan.language());
            email.setCampaignId(plan.campaignId());
            email.setSendAt(times.get(index));
            batch.add(email);
        }
        List<ScheduledContactEmail> saved = scheduled.saveAllAndFlush(batch);
        return saved.stream().map(ContactEmailScheduleSlotAndDispatchHelper::toWaiting).toList();
    }

    @Transactional(readOnly = true)
    public List<Waiting> waiting(Long freelanceId) {
        return scheduled.findWaiting(freelanceId).stream().map(ContactEmailScheduleSlotAndDispatchHelper::toWaiting).toList();
    }

    @Transactional(readOnly = true)
    public List<ExportedWaiting> export(Long freelanceId) {
        return scheduled.findWaiting(freelanceId).stream().map(email -> {
            Contact contact = email.getContact();
            return new ExportedWaiting(email.getId(), contact.getId(), contact.getFullName(),
                contact.getClient() == null ? null : contact.getClient().getCompanyName(),
                email.getSubject(), email.getBody(), email.isDossier(), email.getLanguage(),
                email.getSendAt(), Boolean.TRUE.equals(email.getReminder()), email.getFailedAt(), email.getLastError());
        }).toList();
    }

    @Transactional
    public void cancel(Long freelanceId, Long id) {
        scheduled.delete(scheduled.findByIdAndFreelanceId(id, freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Scheduled email not found with id: " + id)));
    }

    /** Cancels selected scheduled/failed emails (or all waiting emails for the workspace when {@code ids} is empty). */
    @Transactional
    public int cancelBulk(Long freelanceId, Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return scheduled.deleteByFreelanceId(freelanceId);
        }
        return scheduled.deleteByFreelanceIdAndIdIn(freelanceId, ids);
    }

    /** Cancels all waiting scheduled emails belonging to a prospection campaign. */
    @Transactional
    public int cancelCampaign(Long freelanceId, Long campaignId) {
        return scheduled.deleteByFreelanceIdAndCampaignId(freelanceId, campaignId);
    }

    /** Re-queues a permanently failed scheduled email to be tried again shortly. */
    @Transactional
    public Waiting retryFailed(Long freelanceId, Long id) {
        return retryFailed(freelanceId, id, null);
    }

    /** Re-queues a permanently failed scheduled email, enforcing an optional optimistic-lock version. */
    @Transactional
    public Waiting retryFailed(Long freelanceId, Long id, Long version) {
        ScheduledContactEmail email = scheduled.findByIdAndFreelanceId(id, freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Scheduled email not found with id: " + id));
        OptimisticLocks.check(ScheduledContactEmail.class, id, version, email.getVersion());
        if (email.getFailedAt() == null) {
            throw new InvalidStateException("Only a failed scheduled email can be retried");
        }
        email.setFailedAt(null);
        email.setLastError(null);
        email.setAttempts(0);
        email.setClaimedAt(null);
        email.setSendAt(clock.instant().plus(Duration.ofMinutes(1)));
        return ContactEmailScheduleSlotAndDispatchHelper.toWaiting(scheduled.saveAndFlush(email));
    }

    /** Sends, every minute, the emails whose time came, each taken by one replica only. */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M")
    public void sendDue() {
        Instant now = clock.instant();
        List<Long> dueIds = scheduled.findDue(now, now.minus(STALE), PageRequest.of(0, BATCH));
        List<Long> claimedIds = new ArrayList<>();
        for (Long id : dueIds) {
            Integer taken = transaction.execute(status -> scheduled.claim(id, now, now.minus(STALE)));
            if (taken != null && taken > 0) {
                claimedIds.add(id);
            }
        }
        if (claimedIds.isEmpty()) {
            return;
        }
        Map<Long, ContactEmailScheduleSlotAndDispatchHelper.Due> prepared = transaction.execute(
            status -> ContactEmailScheduleSlotAndDispatchHelper.loadDueBatch(scheduled, users, interactions, claimedIds));
        if (prepared == null) {
            prepared = Map.of();
        }
        for (Long id : claimedIds) {
            try {
                ContactEmailScheduleSlotAndDispatchHelper.Due due = prepared.get(id);
                if (due != null) {
                    emails.send(due.userId(), due.freelanceId(), due.contactId(), due.message());
                }
                transaction.executeWithoutResult(status -> scheduled.findById(id).ifPresent(scheduled::delete));
            } catch (RuntimeException e) {
                log.debug("Scheduled email {} not sent: {}", id, e.getClass().getSimpleName());
                String reason = e.getMessage() != null && !e.getMessage().isBlank() ? e.getMessage() : e.getClass().getSimpleName();
                transaction.executeWithoutResult(
                    status -> ContactEmailScheduleSlotAndDispatchHelper.retry(scheduled, clock, id, e instanceof InvalidStateException, reason));
            }
        }
    }

    /** A campaign's reminders go this many working days after its first email. */
    static final int REMINDER_DAYS = 5;

    /**
     * Plans one reminder per draft, {@value #REMINDER_DAYS} working days after the campaign's first email to that
     * contact (when it waits to go, its time; else now), within working hours; it goes only if that email went and the
     * contact was not in touch otherwise since.
     */
    @Transactional
    public List<Waiting> remind(Long userId, Long freelanceId, Long campaignId, List<Draft> reminders, DocumentLanguage language) {
        if (scheduled.countByFreelanceIdAndFailedAtIsNull(freelanceId) + reminders.size() > WAITING_MAX) {
            throw new InvalidStateException("Up to " + WAITING_MAX + " emails wait to go at a time");
        }
        Instant now = clock.instant();
        Map<Long, Instant> firstAt = new HashMap<>();
        scheduled.findByCampaignIdIn(List.of(campaignId)).stream().filter(waiting -> !Boolean.TRUE.equals(waiting.getReminder()))
            .forEach(waiting -> firstAt.merge(waiting.getContact().getId(), waiting.getSendAt(),
                (one, other) -> one.isBefore(other) ? one : other));
        Map<Long, Contact> contactsById = ContactEmailScheduleSlotAndDispatchHelper.loadWorkspaceContacts(
            contacts, freelanceId, reminders);
        List<ScheduledContactEmail> batch = new ArrayList<>();
        for (Draft draft : reminders) {
            Contact contact = contactsById.get(draft.contactId());
            if (contact == null) {
                throw new ResourceNotFoundException("Contact not found with id: " + draft.contactId());
            }
            ScheduledContactEmail email = new ScheduledContactEmail();
            email.setFreelanceId(freelanceId);
            email.setUserId(userId);
            email.setContact(contact);
            email.setSubject(draft.subject().strip());
            email.setBody(draft.body());
            email.setDossier(false);
            email.setLanguage(language);
            email.setCampaignId(campaignId);
            email.setReminder(true);
            email.setSendAt(afterWorkingDays(firstAt.getOrDefault(contact.getId(), now), REMINDER_DAYS));
            batch.add(email);
        }
        List<ScheduledContactEmail> saved = scheduled.saveAllAndFlush(batch);
        return saved.stream().map(ContactEmailScheduleSlotAndDispatchHelper::toWaiting).toList();
    }

    /** The same time of day {@code days} working days later, kept within working hours. */
    static Instant afterWorkingDays(Instant from, int days) {
        return ContactEmailScheduleSlotAndDispatchHelper.afterWorkingDays(from, days);
    }

    /** The times {@code count} emails go from {@code now} across working days within working hours. */
    static List<Instant> slots(Instant now, int count, int days, int dailyMax) {
        return ContactEmailScheduleSlotAndDispatchHelper.slots(now, count, days, dailyMax);
    }
}
