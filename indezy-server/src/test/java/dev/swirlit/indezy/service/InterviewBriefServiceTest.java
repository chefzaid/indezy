package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.InterviewBriefDtos.InterviewBrief;
import dev.swirlit.indezy.dto.InterviewBriefDtos.NotesPatch;
import dev.swirlit.indezy.dto.InterviewBriefDtos.StepBrief;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.CvVersion;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.StepChecklistItem;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.CvVersionRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.ProjectAttachmentRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InterviewBriefServiceTest {

    @Mock
    private ProjectRepository projects;
    @Mock
    private InterviewStepRepository steps;
    @Mock
    private ContactRepository contacts;
    @Mock
    private ContactInteractionRepository interactions;
    @Mock
    private CvVersionRepository cvVersions;
    @Mock
    private ProjectAttachmentRepository attachments;
    @Mock
    private CvProfileRepository cvProfiles;

    private InterviewBriefService service;
    private Freelance freelance;
    private Project project;
    private InterviewStep step;

    @BeforeEach
    void setUp() {
        service = new InterviewBriefService(projects, steps, contacts, interactions);
        service.setCvRepos(cvVersions, attachments, cvProfiles);

        freelance = new Freelance();
        freelance.setId(1L);
        Client client = new Client();
        client.setId(10L);
        client.setCompanyName("Grand Compte");
        client.setCity("Paris");
        Client esn = new Client();
        esn.setId(11L);
        esn.setCompanyName("ESN Alpha");

        project = new Project();
        project.setId(20L);
        project.setFreelance(freelance);
        project.setClient(client);
        project.setMiddleman(esn);
        project.setRole("Staff Java");
        project.setStatus(ProjectStatus.INTERVIEW);
        project.setDailyRate(720);

        step = new InterviewStep();
        step.setId(30L);
        step.setProject(project);
        step.setTitle("Entretien CTO");
        step.setStatus(StepStatus.PLANNED);
        step.setVersion(2L);
        step.setChecklist(List.of(new StepChecklistItem("Prepare system design", true)));
    }

    @Test
    void getBriefAssemblesContactsInteractionsCvsAndHandlesNotFound() {
        Contact activeClientContact = new Contact();
        activeClientContact.setId(100L);
        activeClientContact.setFirstName("Marie");
        activeClientContact.setLastName("Curie");
        activeClientContact.setClient(project.getClient());
        Contact anonContact = new Contact();
        anonContact.setId(101L);
        anonContact.setAnonymizedAt(LocalDateTime.now());
        Contact esnContact = new Contact();
        esnContact.setId(102L);
        esnContact.setFirstName("Jean");
        esnContact.setClient(project.getMiddleman());

        ContactInteraction projInt = new ContactInteraction();
        projInt.setId(200L);
        projInt.setOccurredOn(LocalDate.of(2026, 6, 10));
        projInt.setChannel(InteractionChannel.PHONE);
        projInt.setContact(activeClientContact);
        projInt.setSummary("First screening");
        projInt.setCvProfileId(500L);

        ContactInteraction contactInt = new ContactInteraction();
        contactInt.setId(201L);
        contactInt.setOccurredOn(LocalDate.of(2026, 6, 12));
        contactInt.setChannel(InteractionChannel.EMAIL);
        contactInt.setContact(esnContact);
        contactInt.setSummary("Sent dossier");

        CvVersion cvVer = new CvVersion();
        cvVer.setId(300L);
        cvVer.setLabel("CV Java Senior");
        cvVer.setLanguage(DocumentLanguage.FR);
        CvVersion unnamedVer = new CvVersion();
        unnamedVer.setId(301L);
        unnamedVer.setLabel("  ");

        ProjectAttachmentRepository.Summary cvAtt = mock(ProjectAttachmentRepository.Summary.class);
        when(cvAtt.getId()).thenReturn(400L);
        when(cvAtt.getFileName()).thenReturn("Mon_Dossier_Competences.pdf");
        when(cvAtt.getCvProfileId()).thenReturn(500L);
        ProjectAttachmentRepository.Summary nonCvAtt = mock(ProjectAttachmentRepository.Summary.class);
        when(nonCvAtt.getFileName()).thenReturn("nda.pdf");
        when(nonCvAtt.getCvProfileId()).thenReturn(null);

        CvProfile profile = new CvProfile();
        profile.setId(500L);
        profile.setName("Backend Architect");
        profile.setLanguage(DocumentLanguage.EN);

        when(projects.findById(20L)).thenReturn(Optional.of(project));
        when(steps.findById(30L)).thenReturn(Optional.of(step));
        when(contacts.findByClientId(10L)).thenReturn(List.of(activeClientContact, anonContact));
        when(contacts.findByClientId(11L)).thenReturn(List.of(esnContact));
        when(interactions.findByProjectIdOrderByOccurredOnDescIdDesc(20L)).thenReturn(List.of(projInt));
        when(interactions.findByContactIdInOrderByOccurredOnDescIdDesc(Set.of(100L, 102L)))
            .thenReturn(List.of(projInt, contactInt));
        when(cvVersions.findByProjectIdOrderByCreatedAtDescIdDesc(20L)).thenReturn(List.of(cvVer, unnamedVer));
        when(attachments.findSummaries(20L)).thenReturn(List.of(cvAtt, nonCvAtt));
        when(cvProfiles.findByFreelanceIdOrdered(1L)).thenReturn(List.of(profile));

        InterviewBrief brief = service.getBrief(1L, 20L, 30L);
        assertThat(brief.contacts()).hasSize(2);
        assertThat(brief.recentInteractions()).hasSize(2);
        assertThat(brief.cvs()).extracting(c -> c.kind() + ":" + c.name())
            .containsExactly("VERSION:CV Java Senior", "VERSION:CV #301",
                "ATTACHMENT:Mon_Dossier_Competences.pdf", "PROFILE:Backend Architect");
        assertThat(brief.step().checklist()).hasSize(1);

        // Missing project / wrong step -> 404
        when(projects.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getBrief(1L, 99L, 30L)).isInstanceOf(ResourceNotFoundException.class);
        when(steps.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getBrief(1L, 20L, 99L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void patchNotesSavesUpdatesAndEnforcesOptimisticLockAndOwnership() {
        when(steps.findById(30L)).thenReturn(Optional.of(step));
        when(steps.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> service.patchNotes(1L, 30L, new NotesPatch("Stale", 1L)))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        StepBrief saved = service.patchNotes(1L, 30L, new NotesPatch("Great technical fit", 2L));
        assertThat(saved.notes()).isEqualTo("Great technical fit");

        assertThatThrownBy(() -> service.patchNotes(999L, 30L, new NotesPatch("Wrong owner", null)))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void handlesMinimalProjectWithoutOptionalCvReposAndNullFields() {
        InterviewBriefService bare = new InterviewBriefService(projects, steps, contacts, interactions);
        Project minimal = new Project();
        minimal.setId(21L);
        minimal.setFreelance(freelance);
        InterviewStep s = new InterviewStep();
        s.setId(31L);
        s.setProject(minimal);
        s.setVersion(null);
        ContactInteraction bareInt = new ContactInteraction();
        bareInt.setId(210L);
        Contact c = new Contact();
        c.setId(110L);
        c.setLastName("Solo");
        bareInt.setContact(c);

        when(projects.findById(21L)).thenReturn(Optional.of(minimal));
        when(steps.findById(31L)).thenReturn(Optional.of(s));
        when(interactions.findByProjectIdOrderByOccurredOnDescIdDesc(21L))
            .thenReturn(List.of(bareInt, bareInt, bareInt, bareInt, bareInt));

        InterviewBrief brief = bare.getBrief(1L, 21L, 31L);
        assertThat(brief.client()).isNull();
        assertThat(brief.middleman()).isNull();
        assertThat(brief.contacts()).isEmpty();
        assertThat(brief.cvs()).isEmpty();
        assertThat(brief.recentInteractions().get(0).contactName()).isEqualTo("Solo");

        // Attachments with null filename, cv/resume names, and optional repos wired without profile hits
        ProjectAttachmentRepository.Summary nullName = mock(ProjectAttachmentRepository.Summary.class);
        when(nullName.getCvProfileId()).thenReturn(null);
        ProjectAttachmentRepository.Summary cvName = mock(ProjectAttachmentRepository.Summary.class);
        when(cvName.getId()).thenReturn(401L);
        when(cvName.getCvProfileId()).thenReturn(null);
        when(cvName.getFileName()).thenReturn("my_CV_2026.pdf");
        ProjectAttachmentRepository.Summary resumeName = mock(ProjectAttachmentRepository.Summary.class);
        when(resumeName.getId()).thenReturn(402L);
        when(resumeName.getCvProfileId()).thenReturn(null);
        when(resumeName.getFileName()).thenReturn("John_Resume.pdf");
        when(cvVersions.findByProjectIdOrderByCreatedAtDescIdDesc(21L)).thenReturn(List.of());
        when(attachments.findSummaries(21L)).thenReturn(List.of(nullName, cvName, resumeName));
        assertThat(service.getBrief(1L, 21L, 31L).cvs()).hasSize(2);

        // patchNotes with null step version succeeds; null project rejected
        when(steps.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        assertThat(bare.patchNotes(1L, 31L, new NotesPatch("ok", 1L)).notes()).isEqualTo("ok");
        s.setProject(null);
        assertThatThrownBy(() -> bare.patchNotes(1L, 31L, new NotesPatch("x", null))).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversRemainingOwnershipNullGuardAndCvProfileBranches() {
        // Project with null freelance or wrong freelanceId -> 404
        Project noOwner = new Project();
        noOwner.setId(22L);
        when(projects.findById(22L)).thenReturn(Optional.of(noOwner));
        assertThatThrownBy(() -> service.getBrief(1L, 22L, 30L)).isInstanceOf(ResourceNotFoundException.class);
        when(projects.findById(20L)).thenReturn(Optional.of(project));
        assertThatThrownBy(() -> service.getBrief(999L, 20L, 30L)).isInstanceOf(ResourceNotFoundException.class);

        // Step with null project or different projectId -> 404
        InterviewStep orphanStep = new InterviewStep();
        orphanStep.setId(32L);
        when(steps.findById(32L)).thenReturn(Optional.of(orphanStep));
        assertThatThrownBy(() -> service.getBrief(1L, 20L, 32L)).isInstanceOf(ResourceNotFoundException.class);
        Project otherProject = new Project();
        otherProject.setId(99L);
        orphanStep.setProject(otherProject);
        assertThatThrownBy(() -> service.getBrief(1L, 20L, 32L)).isInstanceOf(ResourceNotFoundException.class);

        // patchNotes: project with null freelance -> 404; patch.version == null with non-null step version -> allowed
        orphanStep.setProject(noOwner);
        assertThatThrownBy(() -> service.patchNotes(1L, 32L, new NotesPatch("x", null)))
            .isInstanceOf(ResourceNotFoundException.class);
        when(steps.findById(30L)).thenReturn(Optional.of(step));
        when(steps.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        assertThat(service.patchNotes(1L, 30L, new NotesPatch("No version check", null)).notes())
            .isEqualTo("No version check");

        // Anonymized middleman contact skipped, contact with null client, interaction with null contact,
        // CvVersion with null label + null language, dossier attachment without cvProfileId,
        // CvProfile unmatched id + matched profile with null language
        Contact noClientContact = new Contact();
        noClientContact.setId(120L);
        noClientContact.setFirstName("Sam");
        Contact anonMiddleman = new Contact();
        anonMiddleman.setId(121L);
        anonMiddleman.setAnonymizedAt(LocalDateTime.now());
        ContactInteraction noContactInt = new ContactInteraction();
        noContactInt.setId(220L);
        noContactInt.setCvProfileId(600L);

        CvVersion nullLabelVer = new CvVersion();
        nullLabelVer.setId(310L);
        nullLabelVer.setLabel(null);
        nullLabelVer.setLanguage(null);

        ProjectAttachmentRepository.Summary dossierAtt = mock(ProjectAttachmentRepository.Summary.class);
        when(dossierAtt.getId()).thenReturn(410L);
        when(dossierAtt.getCvProfileId()).thenReturn(null);
        when(dossierAtt.getFileName()).thenReturn("Mon_Dossier.pdf");

        CvProfile matchedNullLang = new CvProfile();
        matchedNullLang.setId(600L);
        matchedNullLang.setName("Generalist");
        matchedNullLang.setLanguage(null);
        CvProfile unmatchedProfile = new CvProfile();
        unmatchedProfile.setId(601L);
        unmatchedProfile.setName("Other");

        when(contacts.findByClientId(10L)).thenReturn(List.of(noClientContact));
        when(contacts.findByClientId(11L)).thenReturn(List.of(anonMiddleman));
        when(interactions.findByProjectIdOrderByOccurredOnDescIdDesc(20L)).thenReturn(List.of(noContactInt));
        when(interactions.findByContactIdInOrderByOccurredOnDescIdDesc(Set.of(120L))).thenReturn(List.of());
        when(cvVersions.findByProjectIdOrderByCreatedAtDescIdDesc(20L)).thenReturn(List.of(nullLabelVer));
        when(attachments.findSummaries(20L)).thenReturn(List.of(dossierAtt));
        when(cvProfiles.findByFreelanceIdOrdered(1L)).thenReturn(List.of(matchedNullLang, unmatchedProfile));

        InterviewBrief brief = service.getBrief(1L, 20L, 30L);
        assertThat(brief.contacts()).hasSize(1);
        assertThat(brief.contacts().getFirst().companyName()).isNull();
        assertThat(brief.recentInteractions().getFirst().contactName()).isNull();
        assertThat(brief.cvs()).extracting(c -> c.kind() + ":" + c.name() + ":" + c.language())
            .containsExactly("VERSION:CV #310:null", "ATTACHMENT:Mon_Dossier.pdf:null", "PROFILE:Generalist:null");

        // < MAX_RECENT_INTERACTIONS with empty contacts skips contact-interaction lookup; cvProfiles == null with seenProfileIds
        InterviewBriefService noProfiles = new InterviewBriefService(projects, steps, contacts, interactions);
        when(contacts.findByClientId(10L)).thenReturn(List.of());
        when(contacts.findByClientId(11L)).thenReturn(List.of());
        assertThat(noProfiles.getBrief(1L, 20L, 30L).cvs()).isEmpty();
    }

    @Test
    void collectsPeerInterviewInsightsForClientAndEsnWithTagsAndFallbacks() {
        NetworkReviewRepository reviewRepo = mock(NetworkReviewRepository.class);
        service.setNetworkReviews(reviewRepo);

        project.getClient().setSiren("552100554");
        project.getClient().setIsFinal(true);
        project.getMiddleman().setIsFinal(false);

        NetworkReview iv1 = new NetworkReview();
        iv1.setTrack(NetworkReviewTrack.INTERVIEW);
        iv1.setProcessRating(4);
        iv1.setRateRating(5);
        iv1.setCommunicationRating(4);
        iv1.setTechnicalRelevanceRating(5);
        iv1.setProcessTags("FAST_AND_RESPECTFUL,UNKNOWN_TAG");
        iv1.setText("Quick and constructive technical call.");
        iv1.setCompanyKey("siren:552100554");
        iv1.setAdvice("Ask about cloud stack.");

        NetworkReview iv2 = new NetworkReview();
        iv2.setCompanyKey("siren:552100554");
        iv2.setTrack(NetworkReviewTrack.INTERVIEW);
        iv2.setProcessRating(0);
        iv2.setRateRating(0);
        iv2.setProcessTags("  ");
        iv2.setText("Unscored snippet");

        NetworkReview iv3 = new NetworkReview();
        iv3.setCompanyKey("name:grand compte");
        iv3.setTrack(NetworkReviewTrack.INTERVIEW);
        iv3.setProcessRating(3);
        iv3.setRateRating(3);
        iv3.setText("Third snippet");

        NetworkReview iv4 = new NetworkReview();
        iv4.setCompanyKey("siren:552100554");
        iv4.setTrack(NetworkReviewTrack.INTERVIEW);
        iv4.setProcessRating(2);
        iv4.setRateRating(2);
        iv4.setText("Fourth snippet capped at 3");

        NetworkReview missionOnly = new NetworkReview();
        missionOnly.setCompanyKey("name:esn alpha");
        missionOnly.setTrack(NetworkReviewTrack.MISSION);

        when(projects.findById(20L)).thenReturn(Optional.of(project));
        when(steps.findById(30L)).thenReturn(Optional.of(step));
        when(contacts.findByClientId(10L)).thenReturn(List.of());
        when(contacts.findByClientId(11L)).thenReturn(List.of());
        when(interactions.findByProjectIdOrderByOccurredOnDescIdDesc(20L)).thenReturn(List.of());
        when(cvVersions.findByProjectIdOrderByCreatedAtDescIdDesc(20L)).thenReturn(List.of());
        when(attachments.findSummaries(20L)).thenReturn(List.of());
        when(reviewRepo.findByCompanyKeyInAndStatusOrderByUpdatedAtDescIdDesc(
            List.of("siren:552100554", "name:grand compte", "name:esn alpha"), NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(iv1, iv2, iv3, iv4, missionOnly));

        InterviewBrief brief = service.getBrief(1L, 20L, 30L);
        assertThat(brief.peerInsights()).singleElement().satisfies(pi -> {
            assertThat(pi.companyName()).isEqualTo("Grand Compte");
            assertThat(pi.kind()).isEqualTo(NetworkReviewKind.CLIENT);
            assertThat(pi.reviewCount()).isEqualTo(4);
            assertThat(pi.snippets()).hasSize(3);
            assertThat(pi.tagCounts()).containsEntry(ReviewProcessTag.FAST_AND_RESPECTFUL, 1L);
            assertThat(pi.interviewOverall()).isNotNull();
        });

        // Also test ESN with unscored interview only (overall == null) and blank company name skipped
        project.getClient().setCompanyName("   ");
        NetworkReview esnIv = new NetworkReview();
        esnIv.setCompanyKey("name:esn alpha");
        esnIv.setTrack(NetworkReviewTrack.INTERVIEW);
        esnIv.setProcessRating(0);
        esnIv.setRateRating(0);
        esnIv.setText("ESN unscored snippet");
        when(reviewRepo.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("name:esn alpha", NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of(esnIv));
        InterviewBrief esnBrief = service.getBrief(1L, 20L, 30L);
        assertThat(esnBrief.peerInsights()).singleElement().satisfies(pi -> {
            assertThat(pi.kind()).isEqualTo(NetworkReviewKind.ESN);
            assertThat(pi.interviewOverall()).isNull();
        });

        // Null client & middleman with networkReviews wired, plus null companyName and punctuation-only name with SIREN
        project.setClient(null);
        project.setMiddleman(null);
        assertThat(service.getBrief(1L, 20L, 30L).peerInsights()).isEmpty();

        Client nullNameClient = new Client();
        nullNameClient.setId(15L);
        nullNameClient.setCompanyName(null);
        Client symbolWithSiren = new Client();
        symbolWithSiren.setId(16L);
        symbolWithSiren.setCompanyName("!!!");
        symbolWithSiren.setSiren("552100554");
        project.setClient(nullNameClient);
        project.setMiddleman(symbolWithSiren);
        when(contacts.findByClientId(15L)).thenReturn(List.of());
        when(contacts.findByClientId(16L)).thenReturn(List.of());
        when(reviewRepo.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc("siren:552100554", NetworkReviewStatus.PUBLISHED))
            .thenReturn(List.of());
        assertThat(service.getBrief(1L, 20L, 30L).peerInsights()).isEmpty();
    }
}
