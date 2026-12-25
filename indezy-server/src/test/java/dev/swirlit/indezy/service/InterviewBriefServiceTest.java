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
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.StepChecklistItem;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.CvVersionRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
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
}
