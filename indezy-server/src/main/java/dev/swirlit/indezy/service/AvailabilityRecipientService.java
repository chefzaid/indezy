package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.util.SkillNames;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Ranks ESN availability-announcement recipients and resolves company-requested skills from recent job-feed offers
 * (extracted from {@link ContactEmailService}).
 */
final class AvailabilityRecipientService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private final ProjectRepository projects;
    private final ContactInteractionRepository interactions;
    private final ContactRepository contacts;
    private final FreelanceRepository freelances;
    private final JobOfferRepository offers;
    private final Clock clock;

    AvailabilityRecipientService(ProjectRepository projects, ContactInteractionRepository interactions,
                                 ContactRepository contacts, FreelanceRepository freelances,
                                 JobOfferRepository offers, Clock clock) {
        this.projects = projects;
        this.interactions = interactions;
        this.contacts = contacts;
        this.freelances = freelances;
        this.offers = offers;
        this.clock = clock;
    }

    List<ContactEmailService.Recipient> availabilityRecipients(Long freelanceId) {
        Set<Long> workedWith = new HashSet<>();
        List<Project> pipeline = projects.findByFreelanceId(freelanceId);
        pipeline.forEach(project -> Stream.of(project.getClient(), project.getMiddleman())
            .filter(Objects::nonNull).forEach(company -> workedWith.add(company.getId())));
        // The best daily rate each company paid on a mission won through it, as the ESN or the client.
        Map<Long, Integer> ratePaid = new HashMap<>();
        pipeline.stream().filter(project -> project.getStatus() == ProjectStatus.WON && project.getDailyRate() != null)
            .forEach(project -> Stream.of(project.getClient(), project.getMiddleman()).filter(Objects::nonNull)
                .forEach(company -> ratePaid.merge(company.getId(), project.getDailyRate(), Math::max)));
        // The nearest last day, within ENDING_DAYS, of a mission won through each company, as the ESN or the client.
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        Map<Long, LocalDate> endsOn = new HashMap<>();
        pipeline.stream().filter(project -> project.getStatus() == ProjectStatus.WON)
            .filter(project -> project.lastDay() != null && !project.lastDay().isBefore(today) &&
                !project.lastDay().isAfter(today.plusDays(ContactEmailService.ENDING_DAYS)))
            .forEach(project -> Stream.of(project.getClient(), project.getMiddleman()).filter(Objects::nonNull)
                .forEach(company -> endsOn.merge(company.getId(), project.lastDay(), (one, other) -> one.isBefore(other) ? one : other)));
        Map<Long, int[]> answers = new HashMap<>();
        Map<Long, LocalDate> lastInTouch = new HashMap<>();
        Set<Long> answeringCompanies = new HashSet<>();
        Map<Long, List<ContactInteraction>> exchanges = new HashMap<>();
        for (ContactInteraction interaction : interactions.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(freelanceId)) {
            Contact contact = interaction.getContact();
            exchanges.computeIfAbsent(contact.getId(), id -> new ArrayList<>()).add(interaction);
            lastInTouch.merge(contact.getId(), interaction.getOccurredOn(), (one, other) -> one.isAfter(other) ? one : other);
            if (interaction.getDirection() == InteractionDirection.INCOMING || Boolean.TRUE.equals(interaction.getReplied())) {
                answers.computeIfAbsent(contact.getId(), id -> new int[1])[0]++;
                if (contact.getClient() != null) {
                    answeringCompanies.add(contact.getClient().getId());
                }
            }
        }
        LocalDate recent = today.minusDays(ContactEmailService.RECENT_DAYS);
        List<Contact> reachable = contacts.findByFreelanceId(freelanceId).stream()
            .filter(contact -> contact.getEmail() != null && !contact.getEmail().isBlank() && contact.getAnonymizedAt() == null)
            .filter(contact -> !Boolean.TRUE.equals(contact.getDoNotContact()) && contact.getEmailComplainedAt() == null)
            .filter(contact -> contact.getClient() != null && !Boolean.TRUE.equals(contact.getClient().getIsFinal()) &&
                !Boolean.TRUE.equals(contact.getClient().getIsBlacklisted()))
            .filter(contact -> lastInTouch.get(contact.getId()) == null || lastInTouch.get(contact.getId()).isBefore(recent))
            .toList();
        Map<String, ContactEmailService.Postings> postings = postings(freelanceId, reachable);
        ContactEmailService.Postings none = new ContactEmailService.Postings(0, null);
        Map<Long, Integer> silent = new HashMap<>();
        Map<Long, Integer> opportunities = campaignOpportunities(exchanges, pipeline, silent);
        Predicate<Contact> related = contact -> workedWith.contains(contact.getClient().getId()) ||
            answeringCompanies.contains(contact.getClient().getId()) || postings.containsKey(JobOffer.companyKeyOf(contact.getClient().getCompanyName()));
        return reachable.stream()
            .map(contact -> new ContactEmailService.Recipient(contact.getId(), contact.getFirstName(), contact.getFullName(),
                contact.getClient().getCompanyName(), contact.getEmail().strip(),
                answers.getOrDefault(contact.getId(), new int[1])[0], lastInTouch.get(contact.getId()),
                postings.getOrDefault(JobOffer.companyKeyOf(contact.getClient().getCompanyName()), none).count(),
                postings.getOrDefault(JobOffer.companyKeyOf(contact.getClient().getCompanyName()), none).latest(),
                silent.getOrDefault(contact.getId(), 0), opportunities.getOrDefault(contact.getClient().getId(), 0),
                ratePaid.get(contact.getClient().getId()), endsOn.get(contact.getClient().getId()), related.test(contact),
                contact.getEmailBouncedAt(), contact.getEmailBounceReason()))
            .sorted(Comparator.comparing((ContactEmailService.Recipient recipient) -> recipient.missionEndsOn() == null)
                .thenComparing(ContactEmailService.Recipient::related, Comparator.reverseOrder())
                .thenComparing(Comparator.comparingInt(ContactEmailService.Recipient::answers).reversed())
                .thenComparing(Comparator.comparingInt(ContactEmailService.Recipient::campaignOpportunities).reversed())
                .thenComparingInt(ContactEmailService.Recipient::silentCampaigns)
                .thenComparing(Comparator.comparingInt(ContactEmailService.Recipient::postings).reversed())
                .thenComparing(Comparator.comparingInt((ContactEmailService.Recipient recipient) -> recipient.ratePaid() == null ? 0 : recipient.ratePaid()).reversed())
                .thenComparing(ContactEmailService.Recipient::company, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(ContactEmailService.Recipient::name, String.CASE_INSENSITIVE_ORDER))
            .toList();
    }

    Map<Long, Set<String>> askedEach(List<Contact> each) {
        Map<Long, String> keyOf = new HashMap<>();
        each.forEach(contact -> {
            String key = contact.getClient() == null ? null : JobOffer.companyKeyOf(contact.getClient().getCompanyName());
            if (key != null) {
                keyOf.put(contact.getId(), key);
            }
        });
        Map<String, Set<String>> byKey = new HashMap<>();
        if (offers != null && !keyOf.isEmpty()) {
            for (Object[] row : offers.findPublishersSkills(new HashSet<>(keyOf.values()),
                clock.instant().minus(Duration.ofDays(ContactEmailService.POSTINGS_DAYS)))) {
                if (row[2] instanceof String skill) {
                    byKey.computeIfAbsent((String) row[1], ignored -> new HashSet<>()).add(SkillNames.key(SkillNames.canonical(skill)));
                }
            }
        }
        Map<Long, Set<String>> asked = new HashMap<>();
        each.forEach(contact -> {
            Set<String> skills = new HashSet<>(byKey.getOrDefault(keyOf.get(contact.getId()), Set.of()));
            skills.remove("");
            asked.put(contact.getId(), skills);
        });
        return asked;
    }

    Set<String> asked(Contact contact) {
        String key = contact.getClient() == null ? null : JobOffer.companyKeyOf(contact.getClient().getCompanyName());
        if (offers == null || key == null) {
            return Set.of();
        }
        Set<String> skills = new HashSet<>();
        for (Object[] row : offers.findPublishersSkills(Set.of(key),
            clock.instant().minus(Duration.ofDays(ContactEmailService.POSTINGS_DAYS)))) {
            if (row[2] instanceof String skill) {
                skills.add(SkillNames.key(SkillNames.canonical(skill)));
            }
        }
        skills.remove("");
        return skills;
    }

    private static Map<Long, Integer> campaignOpportunities(Map<Long, List<ContactInteraction>> exchanges, List<Project> pipeline,
                                                            Map<Long, Integer> silent) {
        Map<Long, LocalDate> firstWritten = new HashMap<>();
        exchanges.forEach((contactId, history) -> {
            Set<Long> unanswered = new HashSet<>();
            for (ContactInteraction email : history) {
                if (email.getCampaignId() == null || email.getDirection() == InteractionDirection.INCOMING) {
                    continue;
                }
                if (email.getContact().getClient() != null) {
                    firstWritten.merge(email.getContact().getClient().getId(), email.getOccurredOn(),
                        (one, other) -> one.isBefore(other) ? one : other);
                }
                if (!ProspectionCampaignService.answered(email, history)) {
                    unanswered.add(email.getCampaignId());
                }
            }
            if (!unanswered.isEmpty()) {
                silent.put(contactId, unanswered.size());
            }
        });
        Map<Long, Integer> opened = new HashMap<>();
        if (firstWritten.isEmpty()) {
            return opened;
        }
        for (Project project : pipeline) {
            if (project.getCreatedAt() == null) {
                continue;
            }
            LocalDate created = project.getCreatedAt().toLocalDate();
            Stream.of(project.getClient(), project.getMiddleman()).filter(Objects::nonNull).map(Client::getId).distinct()
                .filter(id -> firstWritten.containsKey(id) && !created.isBefore(firstWritten.get(id)))
                .forEach(id -> opened.merge(id, 1, Integer::sum));
        }
        return opened;
    }

    private Map<String, ContactEmailService.Postings> postings(Long freelanceId, List<Contact> reachable) {
        Set<String> keys = new HashSet<>();
        reachable.forEach(contact -> {
            String key = JobOffer.companyKeyOf(contact.getClient().getCompanyName());
            if (key != null) {
                keys.add(key);
            }
        });
        Set<String> skills = new HashSet<>();
        freelances.findProfileSkills(freelanceId).forEach(skill -> skills.add(SkillNames.key(SkillNames.canonical(skill))));
        skills.remove("");
        if (offers == null || keys.isEmpty() || skills.isEmpty()) {
            return Map.of();
        }
        Map<String, Set<Long>> matching = new HashMap<>();
        Map<String, Object[]> newest = new HashMap<>();
        for (Object[] row : offers.findPublishersSkills(keys,
            clock.instant().minus(Duration.ofDays(ContactEmailService.POSTINGS_DAYS)))) {
            if (row[2] instanceof String skill && skills.contains(SkillNames.key(SkillNames.canonical(skill)))) {
                String key = (String) row[1];
                matching.computeIfAbsent(key, ignored -> new HashSet<>()).add((Long) row[0]);
                newest.merge(key, row, (kept, other) -> ((Instant) other[4]).isAfter((Instant) kept[4]) ? other : kept);
            }
        }
        Map<String, ContactEmailService.Postings> counts = new HashMap<>();
        matching.forEach((key, ids) -> counts.put(key, new ContactEmailService.Postings(ids.size(), (String) newest.get(key)[3])));
        return counts;
    }
}
