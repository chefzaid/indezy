package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.ScheduledContactEmail;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.FrenchPublicHolidays;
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
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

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
    private static final Duration RETRY = Duration.ofHours(1);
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
        java.util.Map<Long, Contact> contactsById = loadWorkspaceContacts(freelanceId, plan.emails());
        if (plan.dossier() && cvProfiles != null) {
            java.util.Set<Long> profileIds = new java.util.HashSet<>();
            if (plan.cvProfileId() != null) {
                profileIds.add(plan.cvProfileId());
            }
            for (Draft draft : plan.emails()) {
                if (draft.cvProfileId() != null) {
                    profileIds.add(draft.cvProfileId());
                }
            }
            if (!profileIds.isEmpty()) {
                java.util.Set<Long> found = cvProfiles.existingIds(freelanceId, profileIds);
                for (Long profileId : profileIds) {
                    if (!found.contains(profileId)) {
                        throw new ResourceNotFoundException("CV profile not found: " + profileId);
                    }
                }
            }
        }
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
        return saved.stream().map(ContactEmailScheduleService::toWaiting).toList();
    }

    @Transactional(readOnly = true)
    public List<Waiting> waiting(Long freelanceId) {
        return scheduled.findWaiting(freelanceId).stream().map(ContactEmailScheduleService::toWaiting).toList();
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
    public int cancelBulk(Long freelanceId, java.util.Collection<Long> ids) {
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
        return toWaiting(scheduled.saveAndFlush(email));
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
        // Batch-preload all claimed emails, active owners, and contact exchanges in one transaction before sending outside TX.
        java.util.Map<Long, Due> prepared = transaction.execute(status -> loadDueBatch(claimedIds));
        if (prepared == null) {
            prepared = java.util.Map.of();
        }
        for (Long id : claimedIds) {
            try {
                Due due = prepared.get(id);
                if (due != null) {
                    emails.send(due.userId(), due.freelanceId(), due.contactId(), due.message());
                }
                transaction.executeWithoutResult(status -> scheduled.findById(id).ifPresent(scheduled::delete));
            } catch (RuntimeException e) {
                log.debug("Scheduled email {} not sent: {}", id, e.getClass().getSimpleName());
                String reason = e.getMessage() != null && !e.getMessage().isBlank() ? e.getMessage() : e.getClass().getSimpleName();
                transaction.executeWithoutResult(status -> retry(id, e instanceof InvalidStateException, reason));
            }
        }
    }

    /** A planned email to send now. */
    private record Due(Long userId, Long freelanceId, Long contactId, ContactEmailService.Message message) {
    }

    /** Batch-evaluates all claimed scheduled emails, dropping any whose contact was in touch since or opted out. */
    private java.util.Map<Long, Due> loadDueBatch(List<Long> ids) {
        List<ScheduledContactEmail> batch = scheduled.findWithContactByIdIn(ids);
        if (batch.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Set<Long> activeUserIds = null;
        if (users != null) {
            java.util.Set<Long> userIds = batch.stream()
                .map(ScheduledContactEmail::getUserId)
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
            activeUserIds = new java.util.HashSet<>();
            if (!userIds.isEmpty()) {
                for (User user : users.findAllById(userIds)) {
                    if (user.isActive()) {
                        activeUserIds.add(user.getId());
                    }
                }
            }
        }
        java.util.Set<Long> contactIds = batch.stream()
            .map(ScheduledContactEmail::getContact)
            .filter(java.util.Objects::nonNull)
            .map(Contact::getId)
            .filter(java.util.Objects::nonNull)
            .collect(java.util.stream.Collectors.toSet());
        java.util.Map<Long, List<ContactInteraction>> exchangesByContact = contactIds.isEmpty() ?
            java.util.Map.of() :
            interactions.exchangesOf(contactIds);
        java.util.Map<Long, Due> result = new java.util.HashMap<>();
        for (ScheduledContactEmail email : batch) {
            if (activeUserIds != null && email.getUserId() != null && !activeUserIds.contains(email.getUserId())) {
                continue;
            }
            Contact contact = email.getContact();
            if (contact == null) {
                continue;
            }
            List<ContactInteraction> exchanges = exchangesByContact.getOrDefault(contact.getId(), List.of());
            boolean reminder = Boolean.TRUE.equals(email.getReminder());
            // A reminder follows its campaign's first email: that email does not count as being in touch, and without it nothing goes.
            boolean inTouch = exchanges.stream().filter(exchange -> !reminder || !ofCampaign(exchange, email.getCampaignId()))
                .map(ContactInteraction::getCreatedAt)
                .anyMatch(created -> created != null && email.getCreatedAt() != null && created.isAfter(email.getCreatedAt()));
            boolean first = !reminder || exchanges.stream().anyMatch(exchange -> ofCampaign(exchange, email.getCampaignId()));
            if (Boolean.TRUE.equals(contact.getDoNotContact()) || inTouch || !first || contact.getAnonymizedAt() != null) {
                continue;
            }
            result.put(email.getId(), new Due(email.getUserId(), email.getFreelanceId(), contact.getId(),
                new ContactEmailService.Message(null, email.getSubject(), email.getBody(), false, false,
                    email.getLanguage(), email.isDossier(), email.getCampaignId(), email.getCvProfileId(), null,
                    null, null, false)));
        }
        return result;
    }

    private static boolean ofCampaign(ContactInteraction exchange, Long campaignId) {
        return campaignId != null && campaignId.equals(exchange.getCampaignId()) && exchange.getEmailSentAt() != null;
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
        java.util.Map<Long, Instant> firstAt = new java.util.HashMap<>();
        scheduled.findByCampaignIdIn(List.of(campaignId)).stream().filter(waiting -> !Boolean.TRUE.equals(waiting.getReminder()))
            .forEach(waiting -> firstAt.merge(waiting.getContact().getId(), waiting.getSendAt(), (one, other) -> one.isBefore(other) ? one : other));
        java.util.Map<Long, Contact> contactsById = loadWorkspaceContacts(freelanceId, reminders);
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
        return saved.stream().map(ContactEmailScheduleService::toWaiting).toList();
    }

    private java.util.Map<Long, Contact> loadWorkspaceContacts(Long freelanceId, List<Draft> drafts) {
        List<Long> ids = drafts.stream().map(Draft::contactId).filter(java.util.Objects::nonNull).distinct().toList();
        java.util.Map<Long, Contact> result = new java.util.HashMap<>();
        if (ids.isEmpty()) {
            return result;
        }
        for (Contact found : contacts.findWithClientByIdInAndFreelanceId(ids, freelanceId)) {
            if (found.getFreelance() != null && freelanceId.equals(found.getFreelance().getId())) {
                result.put(found.getId(), found);
            }
        }
        return result;
    }

    /** The same time of day {@code days} working days later, kept within working hours. */
    static Instant afterWorkingDays(Instant from, int days) {
        ZonedDateTime at = from.atZone(PARIS);
        LocalDate day = at.toLocalDate();
        int left = days;
        while (left > 0) {
            day = day.plusDays(1);
            if (working(day)) {
                left--;
            }
        }
        LocalTime time = at.toLocalTime();
        LocalTime kept = time.isBefore(OPENS) ? OPENS : time.isAfter(CLOSES) ? CLOSES.minusHours(1) : time;
        return day.atTime(kept).atZone(PARIS).withNano(0).toInstant();
    }

    /** Tries again later, or marks the email permanently failed after {@value #ATTEMPTS_MAX} tries instead of silently deleting it. */
    private void retry(Long id, boolean refused, String errorMessage) {
        scheduled.findById(id).ifPresent(email -> {
            String clipped = errorMessage.length() > 500 ? errorMessage.substring(0, 500) : errorMessage;
            Instant now = clock.instant();
            if (email.getAttempts() + 1 >= ATTEMPTS_MAX) {
                email.setAttempts(ATTEMPTS_MAX);
                email.setClaimedAt(null);
                email.setFailedAt(now);
                email.setLastError(clipped);
                return;
            }
            email.setAttempts(email.getAttempts() + 1);
            email.setClaimedAt(null);
            email.setLastError(clipped);
            email.setSendAt(refused ? nextMorning(now) : now.plus(RETRY));
        });
    }

    /**
     * The times {@code count} emails go from {@code now}: over {@code days} working days at most from the first, as
     * evenly as the daily cap allows (more days when it does not), within working hours, the first of today not before
     * {@link #FIRST_DELAY}.
     */
    static List<Instant> slots(Instant now, int count, int days, int dailyMax) {
        int perDay = Math.min(dailyMax, Math.max(1, (count + days - 1) / days));
        List<Instant> times = new ArrayList<>();
        ZonedDateTime earliest = now.plus(FIRST_DELAY).atZone(PARIS);
        LocalDate day = earliest.toLocalDate();
        while (times.size() < count) {
            if (working(day)) {
                ZonedDateTime opens = day.atTime(OPENS).atZone(PARIS);
                ZonedDateTime start = opens.isAfter(earliest) ? opens : earliest;
                ZonedDateTime end = day.atTime(CLOSES).atZone(PARIS);
                if (start.isBefore(end)) {
                    int today = Math.min(perDay, count - times.size());
                    long gap = Duration.between(start, end).toSeconds() / today;
                    for (int index = 0; index < today; index++) {
                        times.add(start.plusSeconds(gap * index).withNano(0).toInstant());
                    }
                }
            }
            day = day.plusDays(1);
        }
        return times;
    }

    private static Instant nextMorning(Instant now) {
        LocalDate day = now.atZone(PARIS).toLocalDate().plusDays(1);
        while (!working(day)) {
            day = day.plusDays(1);
        }
        return day.atTime(OPENS).atZone(PARIS).toInstant();
    }

    private static boolean working(LocalDate day) {
        return !FrenchPublicHolidays.isWeekend(day) && !FrenchPublicHolidays.of(day.getYear()).containsKey(day);
    }

    private static Waiting toWaiting(ScheduledContactEmail email) {
        Contact contact = email.getContact();
        return new Waiting(email.getId(), contact.getId(), contact.getFullName(),
            contact.getClient() == null ? null : contact.getClient().getCompanyName(), email.getSubject(), email.getSendAt(),
            Boolean.TRUE.equals(email.getReminder()), email.getFailedAt(), email.getLastError(), email.getVersion());
    }
}
