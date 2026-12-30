package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.CvVersion;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.CvVersionRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Which CV works best (see docs/features.md#cv-profiles): for each CV profile the emails from Indezy carried over the
 * months asked, the contacts written to, those who answered, the opportunities whose application kept its dossier, and the
 * opportunities opened since with their companies,
 * the calls booked on them and the missions won with their average daily rate; ranked by reply rate once a profile was sent often enough to mean
 * something. An opportunity's CV version, tailored for it, counts on its own line after the profiles, by what its
 * emails came to.
 */
@Service
@RequiredArgsConstructor
public class CvResultsService {

    /** A profile's rates are compared once it went out in at least this many emails. */
    static final int ENOUGH = 5;

    private final ContactInteractionRepository interactions;
    private final CvProfileRepository profiles;
    private final ProjectRepository projects;
    private final dev.swirlit.indezy.repository.ProjectAttachmentRepository attachments;
    private final CvVersionRepository versions;
    private final Clock clock;

    /**
     * What came of a CV profile's emails and applications: the rates are over the contacts written to; {@code applications}
     * the opportunities that kept its dossier as their CV, counted with those the emails opened; {@code wonRate} is the
     * average daily rate of the missions won, none without any won at a known rate. A CV version's line has no
     * {@code profileId} but its {@code versionId} and the opportunity it was tailored for, {@code projectId}.
     */
    public record Result(Long profileId, String name, int sent, int contacts, int answered, int applications, int opportunities, int interviews,
                         int won, Integer wonRate, boolean enough, Long versionId, Long projectId) {

        /** The share of the contacts written to who answered, 0 without any. */
        public double replyRate() {
            return contacts == 0 ? 0 : (double) answered / contacts;
        }
    }

    @Transactional(readOnly = true)
    public List<Result> results(Long freelanceId, int months) {
        LocalDate since = LocalDate.now(clock.withZone(dev.swirlit.indezy.scraping.FrenchDates.PARIS)).minusMonths(months);
        List<ContactInteraction> emails = interactions.findByContactFreelanceIdAndCvProfileIdNotNullAndOccurredOnGreaterThanEqual(freelanceId, since);
        List<ContactInteraction> versionEmails = versions == null ? List.of() :
            interactions.findByContactFreelanceIdAndCvVersionIdNotNullAndOccurredOnGreaterThanEqual(freelanceId, since);
        // The applications that went with a profile's dossier: by profile, the opportunities.
        Map<Long, Set<Long>> applied = new LinkedHashMap<>();
        if (attachments != null) {
            java.time.LocalDateTime sinceLocal = since.atStartOfDay(dev.swirlit.indezy.scraping.FrenchDates.PARIS)
                .withZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDateTime();
            for (Object[] use : attachments.findCvProfileUses(freelanceId, sinceLocal)) {
                applied.computeIfAbsent((Long) use[0], key -> new java.util.LinkedHashSet<>()).add((Long) use[1]);
            }
        }
        if (emails.isEmpty() && applied.isEmpty() && versionEmails.isEmpty()) {
            return List.of();
        }
        Map<Long, String> names = profiles.findByFreelanceIdOrderByCreatedAtAscIdAsc(freelanceId).stream()
            .collect(Collectors.toMap(CvProfile::getId, CvProfile::getName, (first, second) -> first, LinkedHashMap::new));
        Map<Long, List<ContactInteraction>> exchanges = interactions.exchangesOf(Stream.concat(emails.stream(), versionEmails.stream())
            .map(email -> email.getContact().getId()).distinct().toList());
        List<Project> pipeline = projects.findByFreelanceId(freelanceId);
        Map<Long, List<ContactInteraction>> byProfile = new LinkedHashMap<>();
        emails.forEach(email -> byProfile.computeIfAbsent(email.getCvProfileId(), key -> new java.util.ArrayList<>()).add(email));
        applied.keySet().forEach(profile -> byProfile.computeIfAbsent(profile, key -> new java.util.ArrayList<>()));
        Comparator<Result> best = Comparator.comparing(Result::enough).reversed().thenComparing(Comparator.comparingDouble(Result::replyRate).reversed())
            .thenComparing(Comparator.comparingInt(Result::sent).reversed());
        List<Result> results = new java.util.ArrayList<>(byProfile.entrySet().stream().filter(entry -> names.containsKey(entry.getKey()))
            .map(entry -> result(entry.getKey(), names.get(entry.getKey()), entry.getValue(), applied.getOrDefault(entry.getKey(), Set.of()), exchanges,
                pipeline))
            .sorted(best).toList());
        results.addAll(versionResults(freelanceId, versionEmails, exchanges, pipeline).stream().sorted(best).toList());
        return results;
    }

    /** A line per CV version the emails carried, named by its label or its opportunity's role; a version deleted since is left out. */
    private List<Result> versionResults(Long freelanceId, List<ContactInteraction> sent, Map<Long, List<ContactInteraction>> exchanges,
                                        List<Project> pipeline) {
        if (sent.isEmpty()) {
            return List.of();
        }
        Map<Long, CvVersion> kept = versions.findByFreelanceIdOrderByCreatedAtDescIdDesc(freelanceId).stream()
            .collect(Collectors.toMap(CvVersion::getId, version -> version));
        Map<Long, String> roles = pipeline.stream().filter(project -> project.getId() != null)
            .collect(Collectors.toMap(Project::getId, project -> Objects.toString(project.getRole(), ""), (first, second) -> first));
        Map<Long, List<ContactInteraction>> byVersion = new LinkedHashMap<>();
        sent.forEach(email -> byVersion.computeIfAbsent(email.getCvVersionId(), key -> new java.util.ArrayList<>()).add(email));
        return byVersion.entrySet().stream().filter(entry -> kept.containsKey(entry.getKey())).map(entry -> {
            CvVersion version = kept.get(entry.getKey());
            String name = version.getLabel() != null && !version.getLabel().isBlank() ? version.getLabel().strip() :
                roles.getOrDefault(version.getProjectId(), "");
            Result counted = result(null, name, entry.getValue(), Set.of(), exchanges, pipeline);
            return new Result(null, name, counted.sent(), counted.contacts(), counted.answered(), 0, counted.opportunities(), counted.interviews(),
                counted.won(), counted.wonRate(), counted.enough(), version.getId(), version.getProjectId());
        }).toList();
    }

    /** Whether the opportunity was opened once the email had gone: after its sending, else on or after its day. */
    private static boolean openedAfter(Project project, ContactInteraction email) {
        return email.getEmailSentAt() != null ?
            !project.getCreatedAt().atZone(java.time.ZoneId.systemDefault()).toInstant().isBefore(email.getEmailSentAt()) :
            !project.getCreatedAt().atZone(java.time.ZoneId.systemDefault())
                .withZoneSameInstant(dev.swirlit.indezy.scraping.FrenchDates.PARIS).toLocalDate().isBefore(email.getOccurredOn());
    }

    private Result result(Long profileId, String name, List<ContactInteraction> sent, Set<Long> applications,
                          Map<Long, List<ContactInteraction>> exchanges, List<Project> pipeline) {
        Set<Long> contacts = new HashSet<>();
        Set<Long> answered = new HashSet<>();
        Set<Project> opened = new HashSet<>();
        for (ContactInteraction email : sent) {
            Long contactId = email.getContact().getId();
            contacts.add(contactId);
            if (ProspectionCampaignService.answered(email, exchanges.getOrDefault(contactId, List.of()))) {
                answered.add(contactId);
            }
            Client company = email.getContact().getClient();
            if (company == null) {
                continue;
            }
            // The opportunities opened with the contact's company on or after the day the email went.
            pipeline.stream().filter(project -> project.getCreatedAt() != null && openedAfter(project, email))
                .filter(project -> Stream.of(project.getClient(), project.getMiddleman()).filter(Objects::nonNull).map(Client::getId)
                    .anyMatch(company.getId()::equals))
                .forEach(opened::add);
        }
        pipeline.stream().filter(project -> project.getId() != null && applications.contains(project.getId())).forEach(opened::add);
        int interviews = opened.stream().mapToInt(project -> project.getSteps().size()).sum();
        List<Project> wonMissions = opened.stream().filter(project -> project.getStatus() == ProjectStatus.WON).toList();
        java.util.OptionalDouble rate = wonMissions.stream().map(Project::getDailyRate).filter(Objects::nonNull).mapToDouble(Number::doubleValue).average();
        return new Result(profileId, name, sent.size(), contacts.size(), answered.size(), applications.size(), opened.size(), interviews, wonMissions.size(),
            rate.isPresent() ? (Integer) (int) Math.round(rate.getAsDouble()) : null, sent.size() >= ENOUGH, null, null);
    }
}
