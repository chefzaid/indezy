package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.dto.VoiceCaptureDtos.CommitRequest;
import dev.swirlit.indezy.dto.VoiceCaptureDtos.CommitResponse;
import dev.swirlit.indezy.dto.VoiceCaptureDtos.ParseRequest;
import dev.swirlit.indezy.dto.VoiceCaptureDtos.ParseResponse;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.service.ProjectService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VoiceCaptureAiServiceTest {

    @Mock
    private ClientRepository clients;
    @Mock
    private ContactRepository contacts;
    @Mock
    private ProjectRepository projects;
    @Mock
    private ContactInteractionRepository interactions;
    @Mock
    private InterviewStepRepository steps;
    @Mock
    private FreelanceRepository freelances;
    @Mock
    private AiService ai;
    @Mock
    private ProjectService projectService;

    private VoiceCaptureAiService service;
    private Freelance freelance;

    @BeforeEach
    void setUp() {
        service = new VoiceCaptureAiService(clients, contacts, projects, interactions, steps, freelances);
        freelance = new Freelance();
        freelance.setId(1L);
    }

    private Client client(long id, String name, String city, boolean isFinal) {
        Client c = new Client();
        c.setId(id);
        c.setFreelance(freelance);
        c.setCompanyName(name);
        c.setCity(city);
        c.setIsFinal(isFinal);
        return c;
    }

    private Contact contact(long id, Client c, String first, String last, String email) {
        Contact ct = new Contact();
        ct.setId(id);
        ct.setFreelance(freelance);
        ct.setClient(c);
        ct.setFirstName(first);
        ct.setLastName(last);
        ct.setEmail(email);
        return ct;
    }

    @Test
    void parseRejectsBlankAndOversizedTranscript() {
        assertThatThrownBy(() -> service.parse(1L, 1L, null)).isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> service.parse(1L, 1L, new ParseRequest("   ", null, null)))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> service.parse(1L, 1L, new ParseRequest("a".repeat(3001), null, null)))
            .isInstanceOf(FieldRejectedException.class);
    }

    @Test
    void parseDeterministicExtractsEntitiesMatchesFuzzyAndHandlesDatesAndChannels() {
        Client acme = client(10L, "Acme Conseil", "Paris", false);
        Client shortClient = client(11L, "X", "Lyon", true);
        Contact alice = contact(20L, acme, "Alice", "Martin", "alice@acme.fr");
        Contact bob = contact(21L, null, "Bob", "Durand", "bob@other.fr");
        when(clients.findByFreelanceId(1L)).thenReturn(List.of(acme, shortClient));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(alice, bob));

        String transcript = "Appel avec Alice Martin (alice@acme.fr, 06 12 34 56 78) de l'ESN Acme Conseil à Paris " +
            "pour une mission Architecte Java, TJM 700 €, 3 jours de télétravail par semaine. Entretien lundi prochain.";
        ParseResponse res = service.parse(5L, 1L, new ParseRequest(transcript, null, null));

        assertThat(res.usedAi()).isFalse();
        assertThat(res.client().matchedClientId()).isEqualTo(10L);
        assertThat(res.contact().matchedContactId()).isEqualTo(20L);
        assertThat(res.project().enabled()).isTrue();
        assertThat(res.project().dailyRate()).isEqualTo(700);
        assertThat(res.project().remoteDaysPerMonth()).isEqualTo(12);
        assertThat(res.project().status()).isEqualTo(ProjectStatus.INTERVIEW);
        assertThat(res.interaction().channel()).isEqualTo(InteractionChannel.MEETING);
        assertThat(res.interaction().nextActionOn()).isNotNull();
        assertThat(res.interaction().nextActionOn().getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
    }

    @Test
    void parseDeterministicCoversAllChannelsWeekdaysRelativeDatesAndFullRemote() {
        when(clients.findByFreelanceId(1L)).thenReturn(List.of());
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of());
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Europe/Paris"));

        ParseResponse iso = service.parse(null, 1L, new ParseRequest(
            "Message LinkedIn de Jean pour 100% remote à Lyon TJM 650 EUR, rappel 2026-07-01", null, null));
        assertThat(iso.interaction().channel()).isEqualTo(InteractionChannel.LINKEDIN);
        assertThat(iso.project().remoteDaysPerMonth()).isEqualTo(20);
        assertThat(iso.project().city()).isEqualTo("Lyon");
        assertThat(iso.interaction().nextActionOn()).isEqualTo(LocalDate.of(2026, 7, 1));
        assertThat(iso.project().role()).isEqualTo("Mission freelance");

        ParseResponse fr = service.parse(null, 1L, new ParseRequest("Email reçu de Paul, relance le 25/06/2026", null, null));
        assertThat(fr.interaction().channel()).isEqualTo(InteractionChannel.EMAIL);
        assertThat(fr.interaction().nextActionOn()).isEqualTo(LocalDate.of(2026, 6, 25));

        ParseResponse inDays = service.parse(null, 1L,
            new ParseRequest("Rappel dans 4 jours, invalid date 99/99/2026 2026-99-99", null, null));
        assertThat(inDays.interaction().nextActionOn()).isEqualTo(today.plusDays(4));

        assertThat(service.parse(null, 1L, new ParseRequest("Rappel demain", null, null)).interaction().nextActionOn())
            .isEqualTo(today.plusDays(1));
        assertThat(service.parse(null, 1L, new ParseRequest("Rappel mardi", null, null)).interaction().nextActionOn().getDayOfWeek())
            .isEqualTo(DayOfWeek.TUESDAY);
        assertThat(service.parse(null, 1L, new ParseRequest("Rappel mercredi", null, null)).interaction().nextActionOn().getDayOfWeek())
            .isEqualTo(DayOfWeek.WEDNESDAY);
        assertThat(service.parse(null, 1L, new ParseRequest("Rappel jeudi", null, null)).interaction().nextActionOn().getDayOfWeek())
            .isEqualTo(DayOfWeek.THURSDAY);
        assertThat(service.parse(null, 1L, new ParseRequest("Rappel vendredi", null, null)).interaction().nextActionOn().getDayOfWeek())
            .isEqualTo(DayOfWeek.FRIDAY);
        assertThat(service.parse(null, 1L, new ParseRequest("Relance semaine prochaine", null, null)).interaction().nextActionOn())
            .isEqualTo(today.plusWeeks(1));
        assertThat(service.parse(null, 1L, new ParseRequest("Note courte sans date", null, null)).interaction().nextActionOn())
            .isNull();

        String veryLong = "x".repeat(ContactInteraction.SUMMARY_MAX + 50);
        assertThat(service.parse(null, 1L, new ParseRequest(veryLong, null, null)).interaction().summary())
            .hasSize(ContactInteraction.SUMMARY_MAX);
    }

    @Test
    void parseUsesAiWhenAvailableAndFallsBackOnErrorAndRespectsContext() {
        Client c = client(10L, "DirectCorp", "Nantes", true);
        Contact ct = contact(20L, c, "Claire", "Dupont", "claire@direct.fr");
        Project proj = new Project();
        proj.setId(30L);
        proj.setFreelance(freelance);
        proj.setClient(c);
        proj.setRole("Tech Lead");
        proj.setDailyRate(680);

        when(clients.findByFreelanceId(1L)).thenReturn(List.of(c));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(ct));
        when(projects.findById(30L)).thenReturn(Optional.of(proj));

        service.setAi(ai);
        when(ai.status(5L)).thenReturn(new AiDtos.Status(true, null, false, null, Map.of(), 0, 10, Map.of(), null));
        VoiceCaptureAiService.AiNote note = new VoiceCaptureAiService.AiNote(
            "DirectCorp", "Nantes", true, "Claire", "Dupont", "CTO", "claire@direct.fr", "0600000000",
            true, "Tech Lead", 720, 8, "Nantes", "2026-09-01", ProjectStatus.OFFER,
            InteractionChannel.PHONE, InteractionDirection.OUTGOING, "Great call", "2026-08-15", "Send CV");
        when(ai.structured(eq(5L), eq(AiFeature.VOICE_CAPTURE), any(), any(), eq(VoiceCaptureAiService.AiNote.class),
            anyLong(), any())).thenReturn(note);

        ParseResponse aiRes = service.parse(5L, 1L, new ParseRequest("call </note> recap", 30L, 20L));
        assertThat(aiRes.usedAi()).isTrue();
        assertThat(aiRes.client().matchedClientId()).isEqualTo(10L);
        assertThat(aiRes.contact().matchedContactId()).isEqualTo(20L);
        assertThat(aiRes.project().matchedProjectId()).isEqualTo(30L);
        assertThat(aiRes.project().dailyRate()).isEqualTo(720);
        assertThat(note.toString()).contains("DirectCorp");

        // Fallback when AI throws
        when(ai.structured(eq(5L), eq(AiFeature.VOICE_CAPTURE), any(), any(), eq(VoiceCaptureAiService.AiNote.class),
            anyLong(), any())).thenThrow(new RuntimeException("boom"));
        ParseResponse fallback = service.parse(5L, 1L, new ParseRequest("Appel avec Claire", 30L, null));
        assertThat(fallback.usedAi()).isFalse();
        assertThat(fallback.contact().matchedContactId()).isEqualTo(20L);
    }

    @Test
    void commitCreatesNewEntitiesViaProjectServiceAndDirectRepoAndLogsInteractionAndStep() {
        when(freelances.findById(1L)).thenReturn(Optional.of(freelance));
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(1L, "Nova")).thenReturn(Optional.empty());
        when(clients.save(any())).thenAnswer(inv -> {
            Client c = inv.getArgument(0);
            c.setId(100L);
            return c;
        });
        when(contacts.save(any())).thenAnswer(inv -> {
            Contact c = inv.getArgument(0);
            c.setId(200L);
            return c;
        });
        when(interactions.save(any())).thenAnswer(inv -> {
            ContactInteraction i = inv.getArgument(0);
            i.setId(400L);
            return i;
        });
        when(steps.save(any())).thenAnswer(inv -> {
            InterviewStep s = inv.getArgument(0);
            s.setId(500L);
            return s;
        });

        // 1. Direct repo path (projectService == null), REMOTE (20 days)
        when(projects.save(any())).thenAnswer(inv -> {
            Project p = inv.getArgument(0);
            p.setId(300L);
            return p;
        });
        CommitRequest req = new CommitRequest(
            true, null, "Nova", null, true,
            true, null, "Marc", "Lenoir", "VP", "m@nova.fr", "0600000001",
            true, null, "Staff Java", 750, 20, "Lyon", LocalDate.of(2026, 9, 1), ProjectStatus.INTERVIEW,
            true, InteractionChannel.PHONE, InteractionDirection.OUTGOING, "Very positive call",
            LocalDate.of(2026, 8, 20), "Tech interview");
        CommitResponse res = service.commit(1L, req);
        assertThat(res.clientId()).isEqualTo(100L);
        assertThat(res.contactId()).isEqualTo(200L);
        assertThat(res.projectId()).isEqualTo(300L);
        assertThat(res.interactionId()).isEqualTo(400L);
        assertThat(res.nextActionStepId()).isEqualTo(500L);

        ArgumentCaptor<Project> projCap = ArgumentCaptor.forClass(Project.class);
        verify(projects).save(projCap.capture());
        assertThat(projCap.getValue().getWorkMode()).isEqualTo(WorkMode.REMOTE);

        // 2. ProjectService path with ONSITE (0 days) and HYBRID (8 days)
        service.setProjectService(projectService);
        ProjectDto createdDto = new ProjectDto();
        createdDto.setId(301L);
        Project stored = new Project();
        stored.setId(301L);
        stored.setRole("Lead Dev");
        when(projectService.create(any())).thenReturn(createdDto);
        when(projects.findById(301L)).thenReturn(Optional.of(stored));

        CommitRequest hybridReq = new CommitRequest(
            true, null, "Nova", "Paris", false,
            false, null, null, null, null, null, null,
            true, null, "Lead Dev", 650, 8, "Paris", null, null,
            false, null, null, null, LocalDate.of(2026, 8, 25), null);
        CommitResponse res2 = service.commit(1L, hybridReq);
        assertThat(res2.projectId()).isEqualTo(301L);
        assertThat(res2.nextActionStepId()).isEqualTo(500L);
    }

    @Test
    void commitHandlesExistingEntitiesFollowUpWithoutProjectAndValidationErrors() {
        Client c = client(10L, "ExistingCo", "Paris", true);
        Contact ct = contact(20L, c, "Sam", "Ray", "sam@existing.fr");
        Project p = new Project();
        p.setId(30L);
        p.setFreelance(freelance);
        p.setClient(c);
        p.setRole("Existing Role");
        p.setStatus(ProjectStatus.LOST);
        p.setLostReason(dev.swirlit.indezy.model.enums.LostReason.RATE_TOO_LOW);

        when(freelances.findById(1L)).thenReturn(Optional.of(freelance));
        when(contacts.findById(20L)).thenReturn(Optional.of(ct));
        when(projects.findById(30L)).thenReturn(Optional.of(p));
        when(projects.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(interactions.save(any())).thenAnswer(inv -> {
            ContactInteraction i = inv.getArgument(0);
            i.setId(401L);
            return i;
        });

        // Update existing project & derive client from existingContactId
        CommitRequest updateExisting = new CommitRequest(
            false, null, null, null, false,
            false, 20L, null, null, null, null, null,
            true, 30L, null, 800, null, null, null, ProjectStatus.OFFER,
            true, null, null, "x".repeat(ContactInteraction.SUMMARY_MAX + 20), null, null);
        CommitResponse res = service.commit(1L, updateExisting);
        assertThat(res.clientId()).isEqualTo(10L);
        assertThat(res.projectId()).isEqualTo(30L);
        assertThat(p.getDailyRate()).isEqualTo(800);
        assertThat(p.getStatus()).isEqualTo(ProjectStatus.OFFER);
        assertThat(p.getLostReason()).isNull();

        // Log interaction with nextActionOn and NO project -> prefixes [Follow-up ...]
        CommitRequest noProjFollowUp = new CommitRequest(
            false, null, null, null, false,
            false, 20L, null, null, null, null, null,
            false, null, null, null, null, null, null, null,
            true, InteractionChannel.EMAIL, InteractionDirection.INCOMING, "Check back",
            LocalDate.of(2026, 9, 10), null);
        service.commit(1L, noProjFollowUp);
        ArgumentCaptor<ContactInteraction> intCap = ArgumentCaptor.forClass(ContactInteraction.class);
        verify(interactions, org.mockito.Mockito.atLeast(2)).save(intCap.capture());
        assertThat(intCap.getValue().getSummary()).startsWith("[Follow-up 2026-09-10]");

        // Error cases: missing workspace, missing role, missing company for contact/project
        when(freelances.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.commit(99L, noProjFollowUp)).isInstanceOf(ResourceNotFoundException.class);

        CommitRequest missingRole = new CommitRequest(
            false, null, "Nova", null, false, false, null, null, null, null, null, null,
            true, null, "  ", null, null, null, null, null,
            false, null, null, null, null, null);
        assertThatThrownBy(() -> service.commit(1L, missingRole)).isInstanceOf(FieldRejectedException.class);

        CommitRequest missingClientForContact = new CommitRequest(
            false, null, null, null, false, true, null, "Jane", null, null, null, null,
            false, null, null, null, null, null, null, null,
            false, null, null, null, null, null);
        assertThatThrownBy(() -> service.commit(1L, missingClientForContact)).isInstanceOf(FieldRejectedException.class);

        CommitRequest missingClientForProject = new CommitRequest(
            false, null, null, null, false, false, null, null, null, null, null, null,
            true, null, "Architect", null, 0, null, null, null,
            false, null, null, null, null, null);
        assertThatThrownBy(() -> service.commit(1L, missingClientForProject)).isInstanceOf(FieldRejectedException.class);

        when(clients.findById(999L)).thenReturn(Optional.empty());
        CommitRequest missingExistingClient = new CommitRequest(
            false, 999L, null, null, false, false, null, null, null, null, null, null,
            false, null, null, null, null, null, null, null,
            false, null, null, null, null, null);
        assertThatThrownBy(() -> service.commit(1L, missingExistingClient)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void avoidsFalsePositiveCitiesHandlesAiNullFieldsAndEdgeCommitPaths() {
        when(clients.findByFreelanceId(1L)).thenReturn(List.of(client(10L, "Acme", "Lyon", true)));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(contact(20L, client(10L, "Acme", "Lyon", true), "Bob", "Lee", null)));

        // "Nice call" and "comparison" must NOT match cities Nice or Paris!
        ParseResponse english = service.parse(null, 1L, new ParseRequest("Nice call about rate comparison with Bob", null, null));
        assertThat(english.contact().matchedContactId()).isEqualTo(20L);
        assertThat(english.client().city()).isEqualTo("Lyon");
        assertThat(english.project().city()).isNull();
        ParseResponse unmatched = service.parse(null, 1L, new ParseRequest("Nice call about rate comparison", null, null));
        assertThat(unmatched.client().city()).isNull();
        assertThat(unmatched.project().city()).isNull();

        // Actual city "à Nice" and "Paris" match properly
        ParseResponse niceMission = service.parse(null, 1L, new ParseRequest("Mission Java à Nice", null, null));
        assertThat(niceMission.project().city()).isEqualTo("Nice");
        ParseResponse parisMission = service.parse(null, 1L, new ParseRequest("Poste à Paris", null, null));
        assertThat(parisMission.project().city()).isEqualTo("Paris");

        // AI returning null/invalid dates, blank summary, null companyIsFinal; plus AI unavailable path
        service.setAi(ai);
        when(ai.status(5L)).thenReturn(new AiDtos.Status(false, "disabled", false, null, Map.of(), 0, 10, Map.of(), null));
        assertThat(service.parse(5L, 1L, new ParseRequest("Appel rapide", null, null)).usedAi()).isFalse();

        when(ai.status(5L)).thenReturn(new AiDtos.Status(true, null, false, null, Map.of(), 0, 10, Map.of(), null));
        VoiceCaptureAiService.AiNote sparse = new VoiceCaptureAiService.AiNote(
            "Acme Group", null, null, "Bob", "Lee", null, null, null,
            false, null, null, null, null, "not-a-date", null, null, null, "  ", "bad-date", null);
        when(ai.structured(eq(5L), eq(AiFeature.VOICE_CAPTURE), any(), any(), eq(VoiceCaptureAiService.AiNote.class),
            anyLong(), any())).thenReturn(sparse);
        ParseResponse sparseRes = service.parse(5L, 1L, new ParseRequest("Recap", null, null));
        assertThat(sparseRes.usedAi()).isTrue();
        assertThat(sparseRes.client().matchedClientId()).isEqualTo(10L);
        assertThat(sparseRes.interaction().summary()).isEqualTo("Recap");
        assertThat(sparseRes.project().startDate()).isNull();

        // Commit paths: existingClientId found, existingProjectId untouched (includeProject=false), empty commit, ONSITE (0 days)
        Client existing = client(10L, "Acme", "Lyon", true);
        Project existingProj = new Project();
        existingProj.setId(30L);
        existingProj.setFreelance(freelance);
        existingProj.setClient(existing);
        existingProj.setRole("Old Role");
        when(freelances.findById(1L)).thenReturn(Optional.of(freelance));
        when(clients.findById(10L)).thenReturn(Optional.of(existing));
        when(projects.findById(30L)).thenReturn(Optional.of(existingProj));

        CommitRequest noop = new CommitRequest(
            false, null, null, null, false, false, null, null, null, null, null, null,
            false, null, null, null, null, null, null, null,
            false, null, null, null, null, null);
        CommitResponse noopRes = service.commit(1L, noop);
        assertThat(noopRes.clientId()).isNull();
        assertThat(noopRes.projectId()).isNull();

        CommitRequest existingOnly = new CommitRequest(
            false, 10L, null, null, false, true, null, "  ", null, null, null, null,
            false, 30L, null, null, null, null, null, null,
            false, null, null, null, null, null);
        CommitResponse existingRes = service.commit(1L, existingOnly);
        assertThat(existingRes.clientId()).isEqualTo(10L);
        assertThat(existingRes.contactId()).isNull();
        assertThat(existingRes.projectId()).isEqualTo(30L);

        when(contacts.findById(999L)).thenReturn(Optional.empty());
        CommitRequest badContact = new CommitRequest(
            false, 10L, null, null, false, false, 999L, null, null, null, null, null,
            false, null, null, null, null, null, null, null,
            false, null, null, null, null, null);
        assertThatThrownBy(() -> service.commit(1L, badContact)).isInstanceOf(ResourceNotFoundException.class);

        when(projects.findById(999L)).thenReturn(Optional.empty());
        CommitRequest badProj = new CommitRequest(
            false, 10L, null, null, false, false, null, null, null, null, null, null,
            false, 999L, null, null, null, null, null, null,
            false, null, null, null, null, null);
        assertThatThrownBy(() -> service.commit(1L, badProj)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void extractsSpacedFrenchRatesRejectsInvalidFrDatesAndCoversEnglishKeywordsAndClientReuse() {
        Client globex = client(10L, "Globex Digital", "Paris", true);
        Contact jean = contact(20L, globex, "Jean", "Luc", null);
        when(clients.findByFreelanceId(1L)).thenReturn(List.of(globex));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(jean));

        // French thousands-separated rate ("1 050,00 €") must extract 1050 (not 50!), invalid FR date 31/02/2026 skipped -> tomorrow
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Europe/Paris"));
        ParseResponse spaced = service.parse(null, 1L, new ParseRequest(
            "Full remote interview at Globex, budget 1\u00a0050,00 €, invalid 31/02/2026, follow up tomorrow with Jean Luc", null, null));
        assertThat(spaced.project().dailyRate()).isEqualTo(1050);
        assertThat(spaced.project().remoteDaysPerMonth()).isEqualTo(20);
        assertThat(spaced.project().status()).isEqualTo(ProjectStatus.INTERVIEW);
        assertThat(spaced.client().matchedClientId()).isEqualTo(10L);
        assertThat(spaced.contact().matchedContactId()).isEqualTo(20L);
        assertThat(spaced.interaction().nextActionOn()).isEqualTo(today.plusDays(1));

        // English weekdays, in-days out-of-range, transcript-only company match
        assertThat(service.parse(null, 1L, new ParseRequest("Meeting on monday with Globex Digital", null, null))
            .interaction().nextActionOn().getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(service.parse(null, 1L, new ParseRequest("Call tuesday", null, null))
            .interaction().nextActionOn().getDayOfWeek()).isEqualTo(DayOfWeek.TUESDAY);
        assertThat(service.parse(null, 1L, new ParseRequest("Call wednesday", null, null))
            .interaction().nextActionOn().getDayOfWeek()).isEqualTo(DayOfWeek.WEDNESDAY);
        assertThat(service.parse(null, 1L, new ParseRequest("Call thursday", null, null))
            .interaction().nextActionOn().getDayOfWeek()).isEqualTo(DayOfWeek.THURSDAY);
        assertThat(service.parse(null, 1L, new ParseRequest("Call friday", null, null))
            .interaction().nextActionOn().getDayOfWeek()).isEqualTo(DayOfWeek.FRIDAY);
        assertThat(service.parse(null, 1L, new ParseRequest("Check next week", null, null))
            .interaction().nextActionOn()).isEqualTo(today.plusWeeks(1));
        assertThat(service.parse(null, 1L, new ParseRequest("Check in 99 days", null, null))
            .interaction().nextActionOn()).isNull();

        // Commit reuses existing case-insensitive client, creates ONSITE project (0 remote days) via direct repo,
        // and keeps existing project rate/status when omitted
        when(freelances.findById(1L)).thenReturn(Optional.of(freelance));
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(1L, "globex digital")).thenReturn(Optional.of(globex));
        when(projects.save(any())).thenAnswer(inv -> {
            Project p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(305L);
            }
            return p;
        });
        CommitRequest onsite = new CommitRequest(
            true, null, "globex digital", null, true,
            false, null, null, null, null, null, null,
            true, null, "Backend Dev", -10, 0, null, null, null,
            false, null, null, null, null, null);
        CommitResponse onsiteRes = service.commit(1L, onsite);
        assertThat(onsiteRes.clientId()).isEqualTo(10L);
        assertThat(onsiteRes.projectId()).isEqualTo(305L);

        // Regression: single-digit French dates ("5/3/2026"), "100% télétravail", ESN-only context project fallback
        Project esnOnly = new Project();
        esnOnly.setId(40L);
        esnOnly.setFreelance(freelance);
        esnOnly.setClient(null);
        esnOnly.setMiddleman(globex);
        esnOnly.setRole("Architecte Cloud");
        when(projects.findById(40L)).thenReturn(Optional.of(esnOnly));
        ParseResponse singleDigit = service.parse(null, 1L, new ParseRequest(
            "Mission 100% télétravail, rappel le 5/3/2026", 40L, null));
        assertThat(singleDigit.interaction().nextActionOn()).isEqualTo(LocalDate.of(2026, 3, 5));
        assertThat(singleDigit.project().remoteDaysPerMonth()).isEqualTo(20);
        assertThat(singleDigit.client().matchedClientId()).isEqualTo(10L);

        // Regression: English adjective "nice" must NOT be misclassified as city "Nice",
        // while proper noun "Nice" or "à nice" / "in Nice" IS detected as "Nice".
        ParseResponse niceAdjective = service.parse(null, 1L, new ParseRequest(
            "Had a very nice call with John about a role", null, null));
        assertThat(niceAdjective.client().city()).isNull();
        ParseResponse niceCity = service.parse(null, 1L, new ParseRequest(
            "Mission based in Nice for 650€", null, null));
        assertThat(niceCity.client().city()).isEqualTo("Nice");
        ParseResponse nicePrepositionLower = service.parse(null, 1L, new ParseRequest(
            "Client basé à nice", null, null));
        assertThat(nicePrepositionLower.client().city()).isEqualTo("Nice");
    }

    @Test
    void coversCrossWorkspaceIsolationAndRemainingDeterministicAndCommitBranches() {
        Freelance other = new Freelance();
        other.setId(99L);
        Client foreignClient = new Client();
        foreignClient.setId(50L);
        foreignClient.setFreelance(other);
        Contact foreignContact = new Contact();
        foreignContact.setId(60L);
        foreignContact.setFreelance(other);
        Project foreignProject = new Project();
        foreignProject.setId(70L);
        foreignProject.setFreelance(other);

        // parse() rejects null transcript, ignores foreign contextProject / missing contextContact, covers remote variants & channels
        assertThatThrownBy(() -> service.parse(null, 1L, new ParseRequest(null, null, null)))
            .isInstanceOf(FieldRejectedException.class);
        when(clients.findByFreelanceId(1L)).thenReturn(List.of(client(10L, "Tech", "Lyon", true)));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of());
        when(projects.findById(70L)).thenReturn(Optional.of(foreignProject));

        ParseResponse res1 = service.parse(null, 1L, new ParseRequest(
            "Visio avec cabinet UnmatchedCo, 100 % remote, 8 jours de remote, dans 0 jours", 70L, 999L));
        assertThat(res1.project().matchedProjectId()).isNull();
        assertThat(res1.project().remoteDaysPerMonth()).isEqualTo(20);
        assertThat(res1.interaction().channel()).isEqualTo(InteractionChannel.MEETING);
        assertThat(res1.interaction().nextActionOn()).isNull();
        assertThat(res1.client().isFinal()).isFalse();

        ParseResponse res2 = service.parse(null, 1L, new ParseRequest(
            "Café avec recruteur intermédiaire, 100 % télétravail, mail reçu", null, null));
        assertThat(res2.project().remoteDaysPerMonth()).isEqualTo(20);
        assertThat(res2.interaction().channel()).isEqualTo(InteractionChannel.EMAIL);
        assertThat(res2.client().isFinal()).isFalse();

        ParseResponse res3 = service.parse(null, 1L, new ParseRequest(
            "Télétravail complet proposé, 7 jours de remote", null, null));
        assertThat(res3.project().remoteDaysPerMonth()).isEqualTo(20);

        // commit() cross-workspace rejections + default France city + null summary follow-up + blank companyName + unchanged existing project
        when(freelances.findById(1L)).thenReturn(Optional.of(freelance));
        when(clients.findById(50L)).thenReturn(Optional.of(foreignClient));
        when(contacts.findById(60L)).thenReturn(Optional.of(foreignContact));
        when(projects.findById(70L)).thenReturn(Optional.of(foreignProject));

        CommitRequest badClientWs = new CommitRequest(
            false, 50L, null, null, false, false, null, null, null, null, null, null,
            false, null, null, null, null, null, null, null,
            false, null, null, null, null, null);
        assertThatThrownBy(() -> service.commit(1L, badClientWs)).isInstanceOf(ResourceNotFoundException.class);

        CommitRequest badContactWs = new CommitRequest(
            false, null, null, null, false, false, 60L, null, null, null, null, null,
            false, null, null, null, null, null, null, null,
            false, null, null, null, null, null);
        assertThatThrownBy(() -> service.commit(1L, badContactWs)).isInstanceOf(ResourceNotFoundException.class);

        CommitRequest badProjWs = new CommitRequest(
            false, null, null, null, false, false, null, null, null, null, null, null,
            false, 70L, null, null, null, null, null, null,
            false, null, null, null, null, null);
        assertThatThrownBy(() -> service.commit(1L, badProjWs)).isInstanceOf(ResourceNotFoundException.class);

        // Create client with default "France" city, blank summary with follow-up date (no project), and update existing project with null rate/status
        Client localClient = client(10L, "FranceCo", "France", true);
        Contact localContact = contact(20L, localClient, "Eva", "Roy", null);
        Project localProj = new Project();
        localProj.setId(30L);
        localProj.setFreelance(freelance);
        localProj.setClient(localClient);
        localProj.setRole("Lead");
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(1L, "FranceCo")).thenReturn(Optional.empty());
        when(clients.save(any())).thenReturn(localClient);
        when(contacts.findById(20L)).thenReturn(Optional.of(localContact));
        when(projects.findById(30L)).thenReturn(Optional.of(localProj));
        when(projects.saveAndFlush(any())).thenReturn(localProj);
        when(interactions.save(any())).thenAnswer(inv -> {
            ContactInteraction i = inv.getArgument(0);
            i.setId(410L);
            return i;
        });

        CommitRequest defaultCityAndNullSummary = new CommitRequest(
            true, null, "FranceCo", null, true,
            false, 20L, null, null, null, null, null,
            false, null, null, null, null, null, null, null,
            true, null, null, "   ", LocalDate.of(2026, 10, 1), null);
        assertThat(service.commit(1L, defaultCityAndNullSummary).interactionId()).isEqualTo(410L);

        CommitRequest updateExistingNoFields = new CommitRequest(
            true, null, "   ", null, false,
            false, null, null, null, null, null, null,
            true, 30L, null, null, null, null, null, null,
            true, null, null, "note", null, null);
        CommitResponse updRes = service.commit(1L, updateExistingNoFields);
        assertThat(updRes.projectId()).isEqualTo(30L);
        assertThat(updRes.interactionId()).isNull();
    }

    @Test
    void coversDeterministicRemoteDaysChannelsFollowUpDatesAndContextClientFallbacks() {
        when(clients.findByFreelanceId(1L)).thenReturn(List.of());
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of());

        // Remote per week out of bounds (>5) ignored; 2 jours/semaine -> 8; full remote variants
        assertThat(service.parse(null, 1L, new ParseRequest("Mission 9 jours de télétravail", null, null))
            .project().remoteDaysPerMonth()).isNull();
        assertThat(service.parse(null, 1L, new ParseRequest("Mission 2 jours de télétravail", null, null))
            .project().remoteDaysPerMonth()).isEqualTo(8);
        assertThat(service.parse(null, 1L, new ParseRequest("Mission 100% télétravail", null, null))
            .project().remoteDaysPerMonth()).isEqualTo(20);
        assertThat(service.parse(null, 1L, new ParseRequest("Mission 100 % remote", null, null))
            .project().remoteDaysPerMonth()).isEqualTo(20);
        assertThat(service.parse(null, 1L, new ParseRequest("Mission télétravail complet", null, null))
            .project().remoteDaysPerMonth()).isEqualTo(20);

        // Channels & statuses: linkedin, mail, visio/meeting/café, interview; ESN/cabinet/intermédiaire isFinal=false
        assertThat(service.parse(null, 1L, new ParseRequest("Message LinkedIn cabinet recrutement", null, null))
            .interaction().channel()).isEqualTo(InteractionChannel.LINKEDIN);
        assertThat(service.parse(null, 1L, new ParseRequest("Email reçu d'un intermédiaire", null, null))
            .client().isFinal()).isFalse();
        assertThat(service.parse(null, 1L, new ParseRequest("Visio pour un interview technique", null, null))
            .interaction().channel()).isEqualTo(InteractionChannel.MEETING);
        assertThat(service.parse(null, 1L, new ParseRequest("Café avec le client", null, null))
            .interaction().channel()).isEqualTo(InteractionChannel.MEETING);

        // Follow-up date edge cases: invalid ISO/FR dates fall through; >90 days ignored; tomorrow/weekdays/next week
        assertThat(service.parse(null, 1L, new ParseRequest("Date 2026-99-99 et 32/13/2026 dans 120 jours", null, null))
            .interaction().nextActionOn()).isNull();
        assertThat(service.parse(null, 1L, new ParseRequest("Rappel tomorrow", null, null))
            .interaction().nextActionOn()).isNotNull();
        assertThat(service.parse(null, 1L, new ParseRequest("Call monday", null, null))
            .interaction().nextActionOn()).isNotNull();
        assertThat(service.parse(null, 1L, new ParseRequest("Call tuesday", null, null))
            .interaction().nextActionOn()).isNotNull();
        assertThat(service.parse(null, 1L, new ParseRequest("Call wednesday", null, null))
            .interaction().nextActionOn()).isNotNull();
        assertThat(service.parse(null, 1L, new ParseRequest("Call thursday", null, null))
            .interaction().nextActionOn()).isNotNull();
        assertThat(service.parse(null, 1L, new ParseRequest("Call friday", null, null))
            .interaction().nextActionOn()).isNotNull();
        assertThat(service.parse(null, 1L, new ParseRequest("Call next week", null, null))
            .interaction().nextActionOn()).isNotNull();

        // buildProposal: contextProject with middleman only (no client), contact with null client, scoreContact first+last / first-only / email
        Client esn = client(11L, "MiddleESN", "Paris", false);
        Project midOnlyProj = new Project();
        midOnlyProj.setId(31L);
        midOnlyProj.setFreelance(freelance);
        midOnlyProj.setClient(null);
        midOnlyProj.setMiddleman(esn);
        midOnlyProj.setRole("Java Lead");
        midOnlyProj.setDailyRate(700);
        Contact noClientContact = contact(21L, null, "Paul", "Durand", "paul@x.fr");
        when(clients.findByFreelanceId(1L)).thenReturn(List.of(esn));
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(noClientContact));
        when(projects.findById(31L)).thenReturn(Optional.of(midOnlyProj));
        ParseResponse res = service.parse(null, 1L, new ParseRequest("Appel avec Paul", 31L, null));
        assertThat(res.client().matchedClientId()).isEqualTo(11L);
        assertThat(res.project().dailyRate()).isEqualTo(700);

        // Direct repo commit with remoteDays == 0 (ONSITE)
        when(freelances.findById(1L)).thenReturn(Optional.of(freelance));
        when(clients.findById(11L)).thenReturn(Optional.of(esn));
        when(projects.save(any())).thenAnswer(inv -> {
            Project p = inv.getArgument(0);
            p.setId(305L);
            return p;
        });
        CommitRequest onsiteReq = new CommitRequest(
            false, 11L, null, null, false, false, null, null, null, null, null, null,
            true, null, "Onsite Dev", 600, 0, "Paris", null, ProjectStatus.CONTACT,
            false, null, null, null, null, null);
        assertThat(service.commit(1L, onsiteReq).projectId()).isEqualTo(305L);
    }

    @Test
    void coversNullFreelanceContextGuardsKeywordTriggersContactScoringAndAiBlankIsoDates() {
        // 1. contextProject with null freelance ignored; ai wired with userId==null skips AI; contextContact without client;
        //    contextProject without client or middleman; matched contact without client; email mismatch; short name <4; first+different last
        Project noFlProj = new Project();
        noFlProj.setId(80L);
        noFlProj.setFreelance(null);
        Project noClientProj = new Project();
        noClientProj.setId(81L);
        noClientProj.setFreelance(freelance);
        Contact noClientCt = contact(82L, null, "Bob", "Martin", "bob@x.fr");
        Contact shortNameCt = contact(83L, null, "Li", "", null);
        when(clients.findByFreelanceId(1L)).thenReturn(List.of());
        when(contacts.findByFreelanceId(1L)).thenReturn(List.of(noClientCt, shortNameCt));
        when(projects.findById(80L)).thenReturn(Optional.of(noFlProj));
        when(projects.findById(81L)).thenReturn(Optional.of(noClientProj));

        service.setAi(ai);
        ParseResponse r1 = service.parse(null, 1L, new ParseRequest("Appel avec Bob Dupont other@y.fr", 80L, 82L));
        assertThat(r1.usedAi()).isFalse();
        assertThat(r1.project().matchedProjectId()).isNull();
        assertThat(r1.client().matchedClientId()).isNull();

        ParseResponse r2 = service.parse(null, 1L, new ParseRequest("Appel avec Bob", 81L, null));
        assertThat(r2.contact().matchedContactId()).isEqualTo(82L);
        assertThat(r2.client().matchedClientId()).isNull();

        // hasOpportunity keyword triggers individually: "mission", "tjm", "entretien" (without role/rate/remote)
        assertThat(service.parse(null, 1L, new ParseRequest("Nouvelle mission.", null, null)).project().enabled()).isTrue();
        assertThat(service.parse(null, 1L, new ParseRequest("Discussion sur le tjm", null, null)).project().enabled()).isTrue();
        assertThat(service.parse(null, 1L, new ParseRequest("Premier entretien", null, null)).project().enabled()).isTrue();

        // parseIso with null and blank dates from AI
        when(ai.status(5L)).thenReturn(new AiDtos.Status(true, null, false, null, Map.of(), 0, 10, Map.of(), null));
        VoiceCaptureAiService.AiNote nullBlankDates = new VoiceCaptureAiService.AiNote(
            null, null, false, null, null, null, null, null,
            false, null, null, null, null, null, null, null, null, "ok", "   ", null);
        when(ai.structured(eq(5L), eq(AiFeature.VOICE_CAPTURE), any(), any(), eq(VoiceCaptureAiService.AiNote.class),
            anyLong(), any())).thenReturn(nullBlankDates);
        ParseResponse aiNullDates = service.parse(5L, 1L, new ParseRequest("Note", null, null));
        assertThat(aiNullDates.project().startDate()).isNull();
        assertThat(aiNullDates.interaction().nextActionOn()).isNull();

        // 2. commit() null freelance guards on client/contact/project, null summary without followUp,
        //    existing project negative rate ignored, new project null dailyRate + null remoteDays, projectService missing created project
        Client nullFlClient = new Client();
        nullFlClient.setId(90L);
        Contact nullFlContact = new Contact();
        nullFlContact.setId(91L);
        Project nullFlProject = new Project();
        nullFlProject.setId(92L);
        when(freelances.findById(1L)).thenReturn(Optional.of(freelance));
        when(clients.findById(90L)).thenReturn(Optional.of(nullFlClient));
        when(contacts.findById(91L)).thenReturn(Optional.of(nullFlContact));
        when(projects.findById(92L)).thenReturn(Optional.of(nullFlProject));

        assertThatThrownBy(() -> service.commit(1L, new CommitRequest(
            false, 90L, null, null, false, false, null, null, null, null, null, null,
            false, null, null, null, null, null, null, null, false, null, null, null, null, null)))
            .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.commit(1L, new CommitRequest(
            false, null, null, null, false, false, 91L, null, null, null, null, null,
            false, null, null, null, null, null, null, null, false, null, null, null, null, null)))
            .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.commit(1L, new CommitRequest(
            false, null, null, null, false, false, null, null, null, null, null, null,
            false, 92L, null, null, null, null, null, null, false, null, null, null, null, null)))
            .isInstanceOf(ResourceNotFoundException.class);

        Client okClient = client(10L, "OkCo", "Paris", true);
        Contact okContact = contact(20L, okClient, "Ada", "Lovelace", "ada@ok.fr");
        Project okProj = new Project();
        okProj.setId(30L);
        okProj.setFreelance(freelance);
        okProj.setClient(okClient);
        okProj.setRole("Lead");
        okProj.setDailyRate(700);
        when(clients.findById(10L)).thenReturn(Optional.of(okClient));
        when(contacts.findById(20L)).thenReturn(Optional.of(okContact));
        when(projects.findById(30L)).thenReturn(Optional.of(okProj));
        when(projects.save(any())).thenAnswer(inv -> {
            Project saved = inv.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(310L);
            }
            return saved;
        });
        when(interactions.save(any())).thenAnswer(inv -> {
            ContactInteraction i = inv.getArgument(0);
            i.setId(420L);
            return i;
        });

        // Update existing project with negative rate (ignored) + log interaction with null summary & null follow-up
        service.commit(1L, new CommitRequest(
            false, 10L, null, null, false, false, 20L, null, null, null, null, null,
            true, 30L, null, -5, null, null, null, null,
            true, null, null, null, null, null));
        assertThat(okProj.getDailyRate()).isEqualTo(700);

        // New project with null dailyRate & null remoteDaysPerMonth (deriveWorkMode(null) -> null)
        CommitResponse newNullFields = service.commit(1L, new CommitRequest(
            false, 10L, null, null, false, false, null, null, null, null, null, null,
            true, null, "Advisor", null, null, null, null, null,
            false, null, null, null, null, null));
        assertThat(newNullFields.projectId()).isEqualTo(310L);

        // projectService.create returning id not found in projects.findById -> ResourceNotFoundException
        service.setProjectService(projectService);
        ProjectDto missingDto = new ProjectDto();
        missingDto.setId(999L);
        when(projectService.create(any())).thenReturn(missingDto);
        when(projects.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.commit(1L, new CommitRequest(
            false, 10L, null, null, false, false, null, null, null, null, null, null,
            true, null, "Advisor", 600, 4, null, null, null,
            false, null, null, null, null, null)))
            .isInstanceOf(ResourceNotFoundException.class);
    }
}
