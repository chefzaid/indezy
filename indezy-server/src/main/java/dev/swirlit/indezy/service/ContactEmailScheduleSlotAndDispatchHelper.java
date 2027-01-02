package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.ScheduledContactEmail;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.FrenchPublicHolidays;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Working-day slot calculation, batch due-email evaluation, retry handling, and DTO mapping helpers
 * extracted from {@link ContactEmailScheduleService}.
 */
final class ContactEmailScheduleSlotAndDispatchHelper {

    private static final Duration RETRY = Duration.ofHours(1);

    private ContactEmailScheduleSlotAndDispatchHelper() {
    }

    /** A planned email ready to send now. */
    record Due(Long userId, Long freelanceId, Long contactId, ContactEmailService.Message message) {
    }

    static void validateCvProfiles(CvProfileService cvProfiles, Long freelanceId, ContactEmailScheduleService.Plan plan) {
        if (!plan.dossier() || cvProfiles == null) {
            return;
        }
        Set<Long> profileIds = new HashSet<>();
        if (plan.cvProfileId() != null) {
            profileIds.add(plan.cvProfileId());
        }
        for (ContactEmailScheduleService.Draft draft : plan.emails()) {
            if (draft.cvProfileId() != null) {
                profileIds.add(draft.cvProfileId());
            }
        }
        if (profileIds.isEmpty()) {
            return;
        }
        Set<Long> found = cvProfiles.existingIds(freelanceId, profileIds);
        for (Long profileId : profileIds) {
            if (!found.contains(profileId)) {
                throw new ResourceNotFoundException("CV profile not found: " + profileId);
            }
        }
    }

    static Map<Long, Contact> loadWorkspaceContacts(ContactRepository contacts, Long freelanceId,
                                                    List<ContactEmailScheduleService.Draft> drafts) {
        List<Long> ids = drafts.stream().map(ContactEmailScheduleService.Draft::contactId)
            .filter(Objects::nonNull).distinct().toList();
        Map<Long, Contact> result = new HashMap<>();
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

    static Map<Long, Due> loadDueBatch(ScheduledContactEmailRepository scheduled, UserRepository users,
                                       ContactInteractionRepository interactions, List<Long> ids) {
        List<ScheduledContactEmail> batch = scheduled.findWithContactByIdIn(ids);
        if (batch.isEmpty()) {
            return Map.of();
        }
        Set<Long> activeUserIds = null;
        if (users != null) {
            Set<Long> userIds = batch.stream()
                .map(ScheduledContactEmail::getUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
            activeUserIds = new HashSet<>();
            if (!userIds.isEmpty()) {
                for (User user : users.findAllById(userIds)) {
                    if (user.isActive()) {
                        activeUserIds.add(user.getId());
                    }
                }
            }
        }
        Set<Long> contactIds = batch.stream()
            .map(ScheduledContactEmail::getContact)
            .filter(Objects::nonNull)
            .map(Contact::getId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        Map<Long, List<ContactInteraction>> exchangesByContact = contactIds.isEmpty() ?
            Map.of() :
            interactions.exchangesOf(contactIds);
        Map<Long, Due> result = new HashMap<>();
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

    static void retry(ScheduledContactEmailRepository scheduled, Clock clock, Long id, boolean refused, String errorMessage) {
        scheduled.findById(id).ifPresent(email -> {
            String clipped = errorMessage.length() > 500 ? errorMessage.substring(0, 500) : errorMessage;
            Instant now = clock.instant();
            if (email.getAttempts() + 1 >= ContactEmailScheduleService.ATTEMPTS_MAX) {
                email.setAttempts(ContactEmailScheduleService.ATTEMPTS_MAX);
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

    static Instant afterWorkingDays(Instant from, int days) {
        ZonedDateTime at = from.atZone(ContactEmailScheduleService.PARIS);
        LocalDate day = at.toLocalDate();
        int left = days;
        while (left > 0) {
            day = day.plusDays(1);
            if (working(day)) {
                left--;
            }
        }
        LocalTime time = at.toLocalTime();
        LocalTime kept = time.isBefore(ContactEmailScheduleService.OPENS) ?
            ContactEmailScheduleService.OPENS :
            time.isAfter(ContactEmailScheduleService.CLOSES) ?
                ContactEmailScheduleService.CLOSES.minusHours(1) :
                time;
        return day.atTime(kept).atZone(ContactEmailScheduleService.PARIS).withNano(0).toInstant();
    }

    static List<Instant> slots(Instant now, int count, int days, int dailyMax) {
        int perDay = Math.min(dailyMax, Math.max(1, (count + days - 1) / days));
        List<Instant> times = new ArrayList<>();
        ZonedDateTime earliest = now.plus(ContactEmailScheduleService.FIRST_DELAY).atZone(ContactEmailScheduleService.PARIS);
        LocalDate day = earliest.toLocalDate();
        while (times.size() < count) {
            if (working(day)) {
                ZonedDateTime opens = day.atTime(ContactEmailScheduleService.OPENS).atZone(ContactEmailScheduleService.PARIS);
                ZonedDateTime start = opens.isAfter(earliest) ? opens : earliest;
                ZonedDateTime end = day.atTime(ContactEmailScheduleService.CLOSES).atZone(ContactEmailScheduleService.PARIS);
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

    static ContactEmailScheduleService.Waiting toWaiting(ScheduledContactEmail email) {
        Contact contact = email.getContact();
        return new ContactEmailScheduleService.Waiting(email.getId(), contact.getId(), contact.getFullName(),
            contact.getClient() == null ? null : contact.getClient().getCompanyName(), email.getSubject(), email.getSendAt(),
            Boolean.TRUE.equals(email.getReminder()), email.getFailedAt(), email.getLastError(), email.getVersion());
    }

    private static boolean ofCampaign(ContactInteraction exchange, Long campaignId) {
        return campaignId != null && campaignId.equals(exchange.getCampaignId()) && exchange.getEmailSentAt() != null;
    }

    private static Instant nextMorning(Instant now) {
        LocalDate day = now.atZone(ContactEmailScheduleService.PARIS).toLocalDate().plusDays(1);
        while (!working(day)) {
            day = day.plusDays(1);
        }
        return day.atTime(ContactEmailScheduleService.OPENS).atZone(ContactEmailScheduleService.PARIS).toInstant();
    }

    private static boolean working(LocalDate day) {
        return !FrenchPublicHolidays.isWeekend(day) && !FrenchPublicHolidays.of(day.getYear()).containsKey(day);
    }
}
