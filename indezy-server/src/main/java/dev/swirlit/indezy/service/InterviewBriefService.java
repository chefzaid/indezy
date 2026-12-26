package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.InterviewBriefDtos.ChecklistItemBrief;
import dev.swirlit.indezy.dto.InterviewBriefDtos.CompanyBrief;
import dev.swirlit.indezy.dto.InterviewBriefDtos.ContactBrief;
import dev.swirlit.indezy.dto.InterviewBriefDtos.CvBrief;
import dev.swirlit.indezy.dto.InterviewBriefDtos.InteractionBrief;
import dev.swirlit.indezy.dto.InterviewBriefDtos.InterviewBrief;
import dev.swirlit.indezy.dto.InterviewBriefDtos.NotesPatch;
import dev.swirlit.indezy.dto.InterviewBriefDtos.PeerInterviewInsight;
import dev.swirlit.indezy.dto.InterviewBriefDtos.PeerReviewSnippet;
import dev.swirlit.indezy.dto.InterviewBriefDtos.StepBrief;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.CvVersion;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.CvVersionRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.ProjectAttachmentRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Assembles the distraction-free Live Interview Cheat Sheet payload in a single read and persists debounced live notes.
 */
@Service
@RequiredArgsConstructor
public class InterviewBriefService {

    private static final int MAX_RECENT_INTERACTIONS = 5;

    private final ProjectRepository projects;
    private final InterviewStepRepository steps;
    private final ContactRepository contacts;
    private final ContactInteractionRepository interactions;
    private CvVersionRepository cvVersions;
    private ProjectAttachmentRepository attachments;
    private CvProfileRepository cvProfiles;
    private NetworkReviewRepository networkReviews;

    @Autowired(required = false)
    void setCvRepos(CvVersionRepository versionRepo, ProjectAttachmentRepository attachmentRepo, CvProfileRepository profileRepo) {
        this.cvVersions = versionRepo;
        this.attachments = attachmentRepo;
        this.cvProfiles = profileRepo;
    }

    @Autowired(required = false)
    void setNetworkReviews(NetworkReviewRepository networkReviews) {
        this.networkReviews = networkReviews;
    }

    @Transactional(readOnly = true)
    public InterviewBrief getBrief(Long freelanceId, Long projectId, Long stepId) {
        Project project = projects.findById(projectId)
            .filter(p -> p.getFreelance() != null && Objects.equals(p.getFreelance().getId(), freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("Project not found"));
        InterviewStep step = steps.findById(stepId)
            .filter(s -> s.getProject() != null && Objects.equals(s.getProject().getId(), projectId))
            .orElseThrow(() -> new ResourceNotFoundException("Interview step not found"));

        CompanyBrief clientBrief = toCompany(project.getClient());
        CompanyBrief middlemanBrief = toCompany(project.getMiddleman());

        Map<Long, Contact> contactMap = new LinkedHashMap<>();
        if (project.getClient() != null) {
            for (Contact c : contacts.findByClientId(project.getClient().getId())) {
                if (c.getAnonymizedAt() == null) {
                    contactMap.putIfAbsent(c.getId(), c);
                }
            }
        }
        if (project.getMiddleman() != null) {
            for (Contact c : contacts.findByClientId(project.getMiddleman().getId())) {
                if (c.getAnonymizedAt() == null) {
                    contactMap.putIfAbsent(c.getId(), c);
                }
            }
        }
        List<ContactBrief> contactBriefs = contactMap.values().stream()
            .map(c -> new ContactBrief(c.getId(), c.getFirstName(), c.getLastName(), c.getJobTitle(),
                c.getEmail(), c.getPhone(), c.getClient() != null ? c.getClient().getCompanyName() : null))
            .toList();

        List<ContactInteraction> allInteractions = new ArrayList<>(interactions.findByProjectIdOrderByOccurredOnDescIdDesc(projectId));
        if (allInteractions.size() < MAX_RECENT_INTERACTIONS && !contactMap.isEmpty()) {
            List<ContactInteraction> byContacts = interactions.findByContactIdInOrderByOccurredOnDescIdDesc(contactMap.keySet());
            for (ContactInteraction ci : byContacts) {
                boolean already = allInteractions.stream().anyMatch(e -> Objects.equals(e.getId(), ci.getId()));
                if (!already) {
                    allInteractions.add(ci);
                }
            }
        }
        List<InteractionBrief> recent = allInteractions.stream()
            .sorted(Comparator.comparing(ContactInteraction::getOccurredOn, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(ContactInteraction::getId, Comparator.nullsLast(Comparator.reverseOrder())))
            .limit(MAX_RECENT_INTERACTIONS)
            .map(ci -> new InteractionBrief(
                ci.getId(),
                ci.getOccurredOn(),
                ci.getChannel() != null ? ci.getChannel().name() : null,
                ci.getContact() != null ? fullName(ci.getContact()) : null,
                ci.getSummary()))
            .toList();

        List<CvBrief> cvs = collectCvs(freelanceId, projectId, allInteractions);
        List<PeerInterviewInsight> peerInsights = collectPeerInsights(project.getClient(), project.getMiddleman());

        return new InterviewBrief(
            project.getId(),
            project.getRole(),
            project.getStatus(),
            project.getDailyRate(),
            project.getAskedDailyRate(),
            project.getOfferedDailyRate(),
            project.getFixedBudget(),
            project.getWorkMode(),
            project.getPlace(),
            project.getTechStack(),
            project.getDescription(),
            project.getAdvantages(),
            project.getNotes(),
            project.getLink(),
            clientBrief,
            middlemanBrief,
            contactBriefs,
            recent,
            toStep(step),
            cvs,
            peerInsights
        );
    }

    private List<PeerInterviewInsight> collectPeerInsights(Client client, Client middleman) {
        if (networkReviews == null) {
            return List.of();
        }
        List<PeerInterviewInsight> insights = new ArrayList<>();
        for (Client target : List.of(client == null ? new Client() : client, middleman == null ? new Client() : middleman)) {
            if (target.getId() == null || target.getCompanyName() == null || target.getCompanyName().isBlank()) {
                continue;
            }
            String primary = NetworkReviewService.key(target);
            String folded = NetworkReviewFilter.fold(target.getCompanyName());
            String nameKey = folded == null || folded.isBlank() ? null : "name:" + folded;
            List<String> keys = primary.startsWith("siren:") && nameKey != null && !nameKey.equals(primary) ?
                List.of(primary, nameKey) : List.of(primary);
            List<NetworkReview> published = keys.size() == 1 ?
                networkReviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc(keys.getFirst(), NetworkReviewStatus.PUBLISHED) :
                networkReviews.findByCompanyKeyInAndStatusOrderByUpdatedAtDescIdDesc(keys, NetworkReviewStatus.PUBLISHED);
            List<NetworkReview> interviews = published.stream()
                .filter(r -> r.getTrack() == NetworkReviewTrack.INTERVIEW)
                .toList();
            if (interviews.isEmpty()) {
                continue;
            }
            Map<ReviewProcessTag, Long> tagCounts = new java.util.EnumMap<>(ReviewProcessTag.class);
            List<PeerReviewSnippet> snippets = new ArrayList<>();
            double sum = 0.0;
            int scored = 0;
            for (NetworkReview r : interviews) {
                List<ReviewProcessTag> tags = parseTags(r.getProcessTags());
                tags.forEach(t -> tagCounts.merge(t, 1L, Long::sum));
                double s = interviewReviewScore(r);
                if (s > 0) {
                    sum += s;
                    scored++;
                }
                if (snippets.size() < 3) {
                    snippets.add(new PeerReviewSnippet(r.getProcessRating(), r.getRateRating(),
                        r.getCommunicationRating(), r.getTechnicalRelevanceRating(), tags, r.getText(), r.getAdvice()));
                }
            }
            Double overall = scored == 0 ? null : Math.round((sum / scored) * 10.0) / 10.0;
            NetworkReviewKind kind = Boolean.FALSE.equals(target.getIsFinal()) ? NetworkReviewKind.ESN : NetworkReviewKind.CLIENT;
            insights.add(new PeerInterviewInsight(target.getCompanyName(), kind, interviews.size(), overall, tagCounts, snippets));
        }
        return insights;
    }

    private static double interviewReviewScore(NetworkReview r) {
        int sum = 0;
        int cnt = 0;
        for (Integer v : new Integer[] {r.getProcessRating(), r.getRateRating(),
            r.getCommunicationRating(), r.getTechnicalRelevanceRating()}) {
            if (v != null && v > 0) {
                sum += v;
                cnt++;
            }
        }
        return cnt == 0 ? 0.0 : (double) sum / cnt;
    }

    private static List<ReviewProcessTag> parseTags(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<ReviewProcessTag> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            try {
                out.add(ReviewProcessTag.valueOf(part.strip()));
            } catch (IllegalArgumentException ignored) {
                // Skip unknown tags.
            }
        }
        return out;
    }

    private List<CvBrief> collectCvs(Long freelanceId, Long projectId, List<ContactInteraction> projectInteractions) {
        List<CvBrief> result = new ArrayList<>();
        java.util.Set<Long> seenProfileIds = new java.util.LinkedHashSet<>();
        if (cvVersions != null) {
            for (CvVersion v : cvVersions.findByProjectIdOrderByCreatedAtDescIdDesc(projectId)) {
                String label = v.getLabel() != null && !v.getLabel().isBlank() ? v.getLabel() : "CV #" + v.getId();
                result.add(new CvBrief("VERSION", v.getId(), label, v.getLanguage() != null ? v.getLanguage().name() : null));
            }
        }
        if (attachments != null) {
            for (ProjectAttachmentRepository.Summary att : attachments.findSummaries(projectId)) {
                if (att.getCvProfileId() != null) {
                    seenProfileIds.add(att.getCvProfileId());
                }
                if (att.getCvProfileId() != null || isLikelyCv(att.getFileName())) {
                    result.add(new CvBrief("ATTACHMENT", att.getId(), att.getFileName(), null));
                }
            }
        }
        for (ContactInteraction ci : projectInteractions) {
            if (ci.getCvProfileId() != null) {
                seenProfileIds.add(ci.getCvProfileId());
            }
        }
        if (cvProfiles != null && !seenProfileIds.isEmpty()) {
            for (CvProfile p : cvProfiles.findByFreelanceIdOrdered(freelanceId)) {
                if (seenProfileIds.contains(p.getId())) {
                    result.add(new CvBrief("PROFILE", p.getId(), p.getName(), p.getLanguage() != null ? p.getLanguage().name() : null));
                }
            }
        }
        return result;
    }

    private static boolean isLikelyCv(String fileName) {
        if (fileName == null) {
            return false;
        }
        String lower = fileName.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("cv") || lower.contains("dossier") || lower.contains("resume");
    }

    @Transactional
    public StepBrief patchNotes(Long freelanceId, Long stepId, NotesPatch patch) {
        InterviewStep step = steps.findById(stepId)
            .filter(s -> s.getProject() != null && s.getProject().getFreelance() != null &&
                Objects.equals(s.getProject().getFreelance().getId(), freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("Interview step not found"));
        if (patch.version() != null && step.getVersion() != null && !patch.version().equals(step.getVersion())) {
            throw new ObjectOptimisticLockingFailureException(InterviewStep.class, stepId);
        }
        step.setNotes(patch.notes());
        InterviewStep saved = steps.saveAndFlush(step);
        return toStep(saved);
    }

    private static CompanyBrief toCompany(Client c) {
        if (c == null) {
            return null;
        }
        return new CompanyBrief(c.getId(), c.getCompanyName(), c.getCity(), c.getDomain(), c.getIsFinal(), c.getNotes());
    }

    private static StepBrief toStep(InterviewStep s) {
        List<ChecklistItemBrief> list = s.getChecklist().stream()
            .map(item -> new ChecklistItemBrief(item.getLabel(), item.isDone()))
            .toList();
        return new StepBrief(s.getId(), s.getTitle(), s.getDate(), s.getStatus(), s.getNotes(), list, s.getVersion());
    }

    private static String fullName(Contact c) {
        String first = c.getFirstName() != null ? c.getFirstName().strip() : "";
        String last = c.getLastName() != null ? c.getLastName().strip() : "";
        return (first + " " + last).strip();
    }
}
