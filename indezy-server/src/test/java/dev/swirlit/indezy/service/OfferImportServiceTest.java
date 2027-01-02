package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.OfferDraftDto;
import dev.swirlit.indezy.dto.PostingImportRequest;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.JobOfferState;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.SourceType;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferStateRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SourceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfferImportServiceTest {

    private final OfferStateService offerStates = mock(OfferStateService.class);
    private final JobOfferStateRepository states = mock(JobOfferStateRepository.class);
    private final ClientRepository clients = mock(ClientRepository.class);
    private final SourceRepository sources = mock(SourceRepository.class);
    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final ProjectService projectService = mock(ProjectService.class);
    private final ProjectNoteService projectNotes = mock(ProjectNoteService.class);
    private final OfferImportService service = new OfferImportService(offerStates, states, clients, sources, freelances, projects,
        projectService, projectNotes);

    private JobOffer offer;
    private JobOfferState state;

    @BeforeEach
    void setUp() {
        Freelance freelance = new Freelance();
        freelance.setId(3L);
        offer = new JobOffer();
        offer.setId(7L);
        offer.setSite(OfferSite.FREE_WORK);
        offer.setUrl("https://www.free-work.com/fr/tech-it/job-mission/java/dev-java");
        offer.setTitle("Développeur Java");
        offer.setCompany("Exemple Conseil");
        offer.setDescription("Refonte d'un SI");
        offer.setRateMin(550);
        offer.setRateMax(650);
        offer.setWorkMode(WorkMode.HYBRID);
        offer.setRemoteDaysPerWeek(2);
        offer.setStartDate(LocalDate.of(2026, 11, 2));
        offer.setDurationMonths(6);
        offer.setSkills(List.of("Java", "Spring"));
        offer.setCity("Paris");
        state = new JobOfferState();
        state.setFreelance(freelance);
        state.setOffer(offer);
        when(offerStates.groupStates(3L, 7L)).thenReturn(List.of(state));
        when(clients.save(any(Client.class))).thenAnswer(invocation -> withId(invocation.getArgument(0), 20L));
        when(sources.save(any(Source.class))).thenAnswer(invocation -> withId(invocation.getArgument(0), 30L));
        ProjectDto created = new ProjectDto();
        created.setId(40L);
        when(projectService.create(any(ProjectDto.class))).thenReturn(created);
        Project reference = new Project();
        reference.setId(40L);
        when(projects.getReferenceById(40L)).thenReturn(reference);
    }

    @Test
    void createsAContactOpportunityFromTheOfferWithTheSiteAsSource() {
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(3L, "Exemple Conseil")).thenReturn(Optional.empty());
        when(sources.findFirstByFreelanceIdAndNameIgnoreCase(3L, "Free-Work")).thenReturn(Optional.empty());

        ProjectDto created = service.importOffer(3L, 7L);

        assertThat(created.getId()).isEqualTo(40L);
        verify(projectNotes, never()).addNote(any(), any());
        ArgumentCaptor<ProjectDto> project = ArgumentCaptor.forClass(ProjectDto.class);
        verify(projectService).create(project.capture());
        ProjectDto sent = project.getValue();
        assertThat(sent.getRole()).isEqualTo("Développeur Java");
        assertThat(sent.getStatus()).isEqualTo(ProjectStatus.CONTACT);
        assertThat(sent.getDailyRate()).isEqualTo(650);
        assertThat(sent.getTechStack()).isEqualTo("Java, Spring");
        assertThat(sent.getWorkMode()).isEqualTo(WorkMode.HYBRID);
        assertThat(sent.getRemoteDaysPerMonth()).isEqualTo(9);
        assertThat(sent.getStartDate()).isEqualTo(LocalDate.of(2026, 11, 2));
        assertThat(sent.getDurationInMonths()).isEqualTo(6);
        assertThat(sent.getWorkAddress()).isEqualTo("Paris");
        assertThat(sent.getLink()).isEqualTo(offer.getUrl());
        assertThat(sent.getFreelanceId()).isEqualTo(3L);
        assertThat(sent.getClientId()).isEqualTo(20L);
        assertThat(sent.getSourceId()).isEqualTo(30L);
        ArgumentCaptor<Client> client = ArgumentCaptor.forClass(Client.class);
        verify(clients).save(client.capture());
        assertThat(client.getValue().getCompanyName()).isEqualTo("Exemple Conseil");
        assertThat(client.getValue().getCity()).isEqualTo("Paris");
        assertThat(client.getValue().getIsFinal()).isFalse();
        ArgumentCaptor<Source> source = ArgumentCaptor.forClass(Source.class);
        verify(sources).save(source.capture());
        assertThat(source.getValue().getName()).isEqualTo("Free-Work");
        assertThat(source.getValue().getType()).isEqualTo(SourceType.JOB_BOARD);
        assertThat(source.getValue().getLink()).isEqualTo("https://www.free-work.com");
        assertThat(state.getImportedProject().getId()).isEqualTo(40L);
        assertThat(state.getSeenAt()).isNotNull();
        verify(states).saveAndFlush(state);
    }

    @Test
    void carriesTheWorkspacesNoteIntoTheOpportunity() {
        JobOfferState copy = new JobOfferState();
        copy.setNote("Rappeler Léa chez Exemple Conseil");
        when(offerStates.groupStates(3L, 7L)).thenReturn(List.of(state, copy));
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(any(), any())).thenReturn(Optional.empty());
        when(sources.findFirstByFreelanceIdAndNameIgnoreCase(any(), any())).thenReturn(Optional.empty());

        service.importOffer(3L, 7L);

        verify(projectNotes).addNote(40L, "Rappeler Léa chez Exemple Conseil");
    }

    @Test
    void reusesTheWorkspacesClientAndSourceAndFallsBackOnTheTargetRate() {
        offer.setCompany(null);
        offer.setRateMin(null);
        offer.setRateMax(null);
        offer.setSkills(List.of());
        offer.setWorkMode(WorkMode.ONSITE);
        Client site = withId(new Client(), 21L);
        Source existing = withId(new Source(), 31L);
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(3L, "Free-Work")).thenReturn(Optional.of(site));
        when(sources.findFirstByFreelanceIdAndNameIgnoreCase(3L, "Free-Work")).thenReturn(Optional.of(existing));
        when(freelances.findTargetDailyRate(3L)).thenReturn(Optional.of(700));

        service.importOffer(3L, 7L);

        ArgumentCaptor<ProjectDto> project = ArgumentCaptor.forClass(ProjectDto.class);
        verify(projectService).create(project.capture());
        assertThat(project.getValue().getClientId()).isEqualTo(21L);
        assertThat(project.getValue().getSourceId()).isEqualTo(31L);
        assertThat(project.getValue().getDailyRate()).isEqualTo(700);
        assertThat(project.getValue().getTechStack()).isNull();
        assertThat(project.getValue().getRemoteDaysPerMonth()).isNull();
        verify(clients, never()).save(any());
        verify(sources, never()).save(any());
    }

    @Test
    void usesTheMinimumRateThenZeroAndPlacesTheClientInTheRegion() {
        offer.setRateMax(null);
        offer.setCity(null);
        offer.setRegionCode("84");
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(any(), any())).thenReturn(Optional.empty());
        when(sources.findFirstByFreelanceIdAndNameIgnoreCase(any(), any())).thenReturn(Optional.empty());

        service.importOffer(3L, 7L);

        ArgumentCaptor<Client> client = ArgumentCaptor.forClass(Client.class);
        verify(clients).save(client.capture());
        assertThat(client.getValue().getCity()).isEqualTo("Auvergne-Rhône-Alpes");
        ArgumentCaptor<ProjectDto> project = ArgumentCaptor.forClass(ProjectDto.class);
        verify(projectService).create(project.capture());
        assertThat(project.getValue().getDailyRate()).isEqualTo(550);
        assertThat(project.getValue().getWorkAddress()).isNull();

        offer.setRateMin(null);
        offer.setRegionCode(null);
        state.setImportedProject(null);
        when(freelances.findTargetDailyRate(3L)).thenReturn(Optional.empty());
        service.importOffer(3L, 7L);
        verify(projectService, org.mockito.Mockito.times(2)).create(project.capture());
        assertThat(project.getValue().getDailyRate()).isZero();
    }

    @Test
    void draftsTheOpportunityWithoutCreatingAnything() {
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(3L, "Exemple Conseil")).thenReturn(Optional.empty());
        when(sources.findFirstByFreelanceIdAndNameIgnoreCase(3L, "Free-Work")).thenReturn(Optional.of(withId(new Source(), 31L)));

        OfferDraftDto draft = service.draft(3L, 7L);

        assertThat(draft.getClientName()).isEqualTo("Exemple Conseil");
        assertThat(draft.getSourceName()).isEqualTo("Free-Work");
        assertThat(draft.getProject().getClientId()).isNull();
        assertThat(draft.getProject().getSourceId()).isEqualTo(31L);
        assertThat(draft.getProject().getRole()).isEqualTo("Développeur Java");
        assertThat(draft.getProject().getDailyRate()).isEqualTo(650);
        assertThat(draft.getProject().getStatus()).isEqualTo(ProjectStatus.CONTACT);
        verify(clients, never()).save(any());
        verify(sources, never()).save(any());
        verify(projectService, never()).create(any());

        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(3L, "Exemple Conseil")).thenReturn(Optional.of(withId(new Client(), 21L)));
        assertThat(service.draft(3L, 7L).getProject().getClientId()).isEqualTo(21L);
    }

    @Test
    void addsTheOpportunityAsCorrectedInTheForm() {
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(3L, "Exemple Conseil")).thenReturn(Optional.empty());
        when(sources.findFirstByFreelanceIdAndNameIgnoreCase(3L, "Free-Work")).thenReturn(Optional.empty());
        ProjectDto edits = new ProjectDto();
        edits.setId(99L);
        edits.setRole("Tech lead Java");
        edits.setDailyRate(700);
        edits.setStatus(ProjectStatus.INTERVIEW);
        edits.setMiddlemanId(22L);
        edits.setFreelanceId(5L);

        service.importOffer(3L, 7L, edits);

        ArgumentCaptor<ProjectDto> project = ArgumentCaptor.forClass(ProjectDto.class);
        verify(projectService).create(project.capture());
        ProjectDto sent = project.getValue();
        assertThat(sent.getId()).isNull();
        assertThat(sent.getFreelanceId()).isEqualTo(3L);
        assertThat(sent.getRole()).isEqualTo("Tech lead Java");
        assertThat(sent.getDailyRate()).isEqualTo(700);
        assertThat(sent.getStatus()).isEqualTo(ProjectStatus.INTERVIEW);
        assertThat(sent.getMiddlemanId()).isEqualTo(22L);
        // Unset in the form: the publisher, the site and the offer's link.
        assertThat(sent.getClientId()).isEqualTo(20L);
        assertThat(sent.getSourceId()).isEqualTo(30L);
        assertThat(sent.getLink()).isEqualTo(offer.getUrl());
        assertThat(state.getImportedProject().getId()).isEqualTo(40L);

        ProjectDto chosen = new ProjectDto();
        chosen.setRole("Développeur Java");
        chosen.setDailyRate(600);
        chosen.setClientId(23L);
        chosen.setSourceId(32L);
        chosen.setLink("https://example.com/mission");
        state.setImportedProject(null);
        service.importOffer(3L, 7L, chosen);
        verify(projectService, org.mockito.Mockito.times(2)).create(project.capture());
        assertThat(project.getValue()).extracting(ProjectDto::getClientId, ProjectDto::getSourceId, ProjectDto::getStatus, ProjectDto::getLink)
            .containsExactly(23L, 32L, ProjectStatus.CONTACT, "https://example.com/mission");
    }

    @Test
    void refusesAnOfferAlreadyInThePipeline() {
        Project project = new Project();
        project.setId(40L);
        state.setImportedProject(project);

        assertThatThrownBy(() -> service.importOffer(3L, 7L)).isInstanceOf(InvalidStateException.class).hasMessageContaining("40");
        verify(projectService, never()).create(any());
    }

    @Test
    void refusesAnOfferWhoseCopyIsAlreadyInThePipeline() {
        Project project = new Project();
        project.setId(41L);
        JobOfferState copy = new JobOfferState();
        copy.setImportedProject(project);
        when(offerStates.groupStates(3L, 7L)).thenReturn(List.of(state, copy));

        assertThatThrownBy(() -> service.importOffer(3L, 7L)).isInstanceOf(InvalidStateException.class).hasMessageContaining("41");
        verify(projectService, never()).create(any());
    }

    @Test
    void draftsTheOpportunityOfAPostingFromAnotherSite() {
        offer.setSite(null);
        offer.setUrl("https://www.acme-careers.fr/postes/42");
        PostingSite site = new PostingSite("acme-careers.fr", "https://www.acme-careers.fr");
        Source known = withId(new Source(), 33L);
        when(sources.findFirstByFreelanceIdAndNameIgnoreCase(3L, "acme-careers.fr")).thenReturn(Optional.of(known));

        OfferDraftDto draft = service.draftPosting(3L, offer, site);

        assertThat(draft.getClientName()).isEqualTo("Exemple Conseil");
        assertThat(draft.getSourceName()).isEqualTo("acme-careers.fr");
        assertThat(draft.getSourceLink()).isEqualTo("https://www.acme-careers.fr");
        assertThat(draft.getProject().getSourceId()).isEqualTo(33L);
        assertThat(draft.getProject().getClientId()).isNull();
        assertThat(draft.getProject().getLink()).isEqualTo("https://www.acme-careers.fr/postes/42");
        assertThat(draft.getProject().getDailyRate()).isEqualTo(650);
        offer.setCompany(null);
        assertThat(service.draftPosting(3L, offer, site).getClientName()).isEqualTo("acme-careers.fr");
        verify(clients, never()).save(any());
    }

    @Test
    void importsAPostingWithTheClientAndSourceItNamesOnce() {
        Freelance freelance = new Freelance();
        freelance.setId(3L);
        when(freelances.getReferenceById(3L)).thenReturn(freelance);
        when(projects.findIdsByFreelanceIdAndLink(3L, "https://www.acme-careers.fr/postes/42")).thenReturn(List.of());
        PostingImportRequest request = new PostingImportRequest();
        ProjectDto project = new ProjectDto();
        project.setRole("Développeur Java");
        project.setLink("https://www.acme-careers.fr/postes/42");
        request.setProject(project);
        request.setClientName("Acme");
        request.setSourceName("acme-careers.fr");
        request.setSourceLink("https://www.acme-careers.fr");

        assertThat(service.importPosting(3L, request).getId()).isEqualTo(40L);

        ArgumentCaptor<Client> client = ArgumentCaptor.forClass(Client.class);
        verify(clients).save(client.capture());
        assertThat(client.getValue()).extracting(Client::getCompanyName, Client::getCity, Client::getIsFinal).containsExactly("Acme", "France", false);
        ArgumentCaptor<Source> source = ArgumentCaptor.forClass(Source.class);
        verify(sources).save(source.capture());
        assertThat(source.getValue()).extracting(Source::getName, Source::getLink, Source::getType)
            .containsExactly("acme-careers.fr", "https://www.acme-careers.fr", SourceType.JOB_BOARD);
        assertThat(project).extracting(ProjectDto::getClientId, ProjectDto::getSourceId, ProjectDto::getStatus, ProjectDto::getFreelanceId)
            .containsExactly(20L, 30L, ProjectStatus.CONTACT, 3L);

        when(projects.findIdsByFreelanceIdAndLink(3L, "https://www.acme-careers.fr/postes/42")).thenReturn(List.of(40L));
        assertThat(service.postingProject(3L, "https://www.acme-careers.fr/postes/42")).contains(40L);
        assertThatThrownBy(() -> service.importPosting(3L, request)).isInstanceOf(InvalidStateException.class).hasMessageContaining("40");
    }

    private static <T extends dev.swirlit.indezy.model.BaseEntity> T withId(T entity, Long id) {
        entity.setId(id);
        return entity;
    }

    @Test
    void writesThePlaceOfWorkWithItsPostalCode() {
        offer.setPostalCode("92400");
        offer.setCity("Courbevoie");
        assertThat(OfferImportService.workAddress(offer)).isEqualTo("92400 Courbevoie");
        offer.setCity(" ");
        assertThat(OfferImportService.workAddress(offer)).isNull();
    }

    @Test
    void importsAFixedPriceOfferAsAFixedBudgetOpportunityWithFinalClient() {
        offer.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        offer.setRateMin(null);
        offer.setRateMax(null);
        offer.setBudgetMin(2000);
        offer.setBudgetMax(5000);
        offer.setBudgetCurrency("EUR");
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(any(), any())).thenReturn(Optional.empty());
        when(sources.findFirstByFreelanceIdAndNameIgnoreCase(any(), any())).thenReturn(Optional.empty());

        service.importOffer(3L, 7L);

        ArgumentCaptor<Client> client = ArgumentCaptor.forClass(Client.class);
        verify(clients).save(client.capture());
        assertThat(client.getValue().getIsFinal()).isTrue();
        ArgumentCaptor<ProjectDto> project = ArgumentCaptor.forClass(ProjectDto.class);
        verify(projectService).create(project.capture());
        assertThat(project.getValue().getPricingKind()).isEqualTo(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        assertThat(project.getValue().getFixedBudget()).isEqualTo(5000);
        assertThat(project.getValue().getDailyRate()).isZero();
    }

    @Test
    void importsAPostingWithFinalClientAndMiddlemanAndUsesWorkAddressCity() {
        Freelance freelance = new Freelance();
        freelance.setId(3L);
        when(freelances.getReferenceById(3L)).thenReturn(freelance);
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(3L, "Banque Y")).thenReturn(Optional.empty());
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(3L, "Conseil X")).thenReturn(Optional.empty());
        when(clients.save(any(Client.class))).thenAnswer(invocation -> {
            Client c = invocation.getArgument(0);
            return withId(c, "Banque Y".equals(c.getCompanyName()) ? 21L : 22L);
        });
        PostingImportRequest request = new PostingImportRequest();
        ProjectDto project = new ProjectDto();
        project.setRole("Tech Lead Java");
        project.setWorkAddress("92400 Courbevoie");
        request.setProject(project);
        request.setClientName("Banque Y");
        request.setClientIsFinal(true);
        request.setMiddlemanName("Conseil X");
        request.setSourceName("Annonce");

        service.importPosting(3L, request);

        ArgumentCaptor<Client> savedClients = ArgumentCaptor.forClass(Client.class);
        verify(clients, org.mockito.Mockito.times(2)).save(savedClients.capture());
        assertThat(savedClients.getAllValues().get(0))
            .extracting(Client::getCompanyName, Client::getCity, Client::getIsFinal)
            .containsExactly("Banque Y", "92400 Courbevoie", true);
        assertThat(savedClients.getAllValues().get(1))
            .extracting(Client::getCompanyName, Client::getCity, Client::getIsFinal)
            .containsExactly("Conseil X", "92400 Courbevoie", false);
        assertThat(project.getClientId()).isEqualTo(21L);
        assertThat(project.getMiddlemanId()).isEqualTo(22L);
        assertThat(project.getPricingKind()).isEqualTo(dev.swirlit.indezy.model.enums.OfferPricingKind.REGIE);
    }

    @Test
    void ignoresBlankLinkDuplicateCheckAndFallsBackWhenCompanyOrCityAreBlank() {
        Freelance freelance = new Freelance();
        freelance.setId(3L);
        when(freelances.getReferenceById(3L)).thenReturn(freelance);
        // Even if another project has a blank link, importing a posting with a blank link must not be rejected as duplicate.
        when(projects.findIdsByFreelanceIdAndLink(3L, "")).thenReturn(List.of(99L));
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(any(), any())).thenReturn(Optional.empty());
        when(sources.findFirstByFreelanceIdAndNameIgnoreCase(any(), any())).thenReturn(Optional.empty());

        PostingImportRequest request = new PostingImportRequest();
        ProjectDto project = new ProjectDto();
        project.setRole("Architecte Cloud");
        project.setLink("   ");
        request.setProject(project);
        request.setClientName("Acme");
        request.setSourceName("LinkedIn");
        assertThat(service.importPosting(3L, request).getId()).isEqualTo(40L);
        verify(projects, never()).findIdsByFreelanceIdAndLink(any(), any());

        // Blank company and blank city on an offer fall back to the site name and region/France.
        offer.setCompany("   ");
        offer.setCity("   ");
        offer.setRegionCode("84");
        ProjectDto blankLinkEdit = new ProjectDto();
        blankLinkEdit.setRole("Architecte Cloud");
        blankLinkEdit.setLink("  ");
        service.importOffer(3L, 7L, blankLinkEdit);

        ArgumentCaptor<Client> clientCaptor = ArgumentCaptor.forClass(Client.class);
        verify(clients, org.mockito.Mockito.atLeastOnce()).save(clientCaptor.capture());
        Client createdFromOffer = clientCaptor.getAllValues().getLast();
        assertThat(createdFromOffer.getCompanyName()).isEqualTo("Free-Work");
        assertThat(createdFromOffer.getCity()).isEqualTo("Auvergne-Rhône-Alpes");
        assertThat(blankLinkEdit.getLink()).isEqualTo(offer.getUrl());

        // Blank company on draftPosting falls back to site name.
        PostingSite site = new PostingSite("welcometothejungle.com", "https://www.welcometothejungle.com");
        assertThat(service.draftPosting(3L, offer, site).getClientName()).isEqualTo("welcometothejungle.com");
    }

    @Test
    void mergesPartialEditsAssignsActiveSeasonTrimsLinksAndHandlesBlankPostingNames() {
        java.time.Instant fixedNow = java.time.Instant.parse("2026-06-15T12:00:00Z");
        service.setClock(java.time.Clock.fixed(fixedNow, java.time.ZoneOffset.UTC));
        service.setClock(null);

        SeasonService seasonSvc = mock(SeasonService.class);
        dev.swirlit.indezy.model.Season season = new dev.swirlit.indezy.model.Season();
        season.setId(77L);
        when(seasonSvc.findCurrentSeason(3L)).thenReturn(Optional.of(season));
        service.setSeasonService(seasonSvc);

        // Partial edits patch (blank role) merges all non-null fields onto prefill & preserves long title truncation
        offer.setTitle("A".repeat(280));
        offer.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        offer.setBudgetMin(3000);
        offer.setBudgetMax(null);
        offer.setRemoteDaysPerWeek(null);
        state.setSeenAt(java.time.Instant.parse("2026-06-01T08:00:00Z"));
        ProjectDto patch = new ProjectDto();
        patch.setRole("  ");
        patch.setAskedDailyRate(720);
        patch.setDailyRate(680);
        patch.setFixedBudget(4500);
        patch.setClientId(51L);
        patch.setMiddlemanId(52L);
        patch.setSourceId(53L);
        patch.setSeasonId(88L);
        patch.setStatus(ProjectStatus.INTERVIEW);
        patch.setNotes("AI pack note");

        service.importOffer(3L, 7L, patch);
        ArgumentCaptor<ProjectDto> captor = ArgumentCaptor.forClass(ProjectDto.class);
        verify(projectService).create(captor.capture());
        ProjectDto sent = captor.getValue();
        assertThat(sent.getRole()).hasSize(255);
        assertThat(sent.getAskedDailyRate()).isEqualTo(720);
        assertThat(sent.getDailyRate()).isEqualTo(680);
        assertThat(sent.getFixedBudget()).isEqualTo(4500);
        assertThat(sent.getClientId()).isEqualTo(51L);
        assertThat(sent.getMiddlemanId()).isEqualTo(52L);
        assertThat(sent.getSourceId()).isEqualTo(53L);
        assertThat(sent.getSeasonId()).isEqualTo(88L);
        assertThat(sent.getStatus()).isEqualTo(ProjectStatus.INTERVIEW);
        assertThat(sent.getNotes()).isEqualTo("AI pack note");
        assertThat(state.getSeenAt()).isEqualTo(java.time.Instant.parse("2026-06-01T08:00:00Z"));

        // postingProject guards null/blank links and strips whitespace
        assertThat(service.postingProject(3L, null)).isEmpty();
        assertThat(service.postingProject(3L, "   ")).isEmpty();
        when(projects.findIdsByFreelanceIdAndLink(3L, "https://example.test/job")).thenReturn(List.of(91L));
        assertThat(service.postingProject(3L, "  https://example.test/job  ")).contains(91L);

        // importPosting ignores blank clientName/sourceName, skips middleman equal to clientId, assigns active season
        Freelance freelance = new Freelance();
        freelance.setId(3L);
        when(freelances.getReferenceById(3L)).thenReturn(freelance);
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(3L, "SameCorp"))
            .thenReturn(Optional.of(withId(new Client(), 20L)));
        PostingImportRequest req = new PostingImportRequest();
        ProjectDto p = new ProjectDto();
        p.setRole("Lead Dev");
        p.setStatus(ProjectStatus.OFFER);
        p.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        p.setClientId(20L);
        req.setProject(p);
        req.setClientName("   ");
        req.setMiddlemanName("SameCorp");
        req.setSourceName("   ");

        service.importPosting(3L, req);
        assertThat(p.getMiddlemanId()).isNull();
        assertThat(p.getSourceId()).isNull();
        assertThat(p.getSeasonId()).isEqualTo(77L);
        assertThat(p.getStatus()).isEqualTo(ProjectStatus.OFFER);
        assertThat(p.getPricingKind()).isEqualTo(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        verify(sources, never()).save(any());
    }

    @Test
    void coversEmptyPartialPatchNullTitleAndNullPostingOptionalNames() {
        // Empty partial patch (role == null, all override fields null) covers all 9 false branches in importOffer + cut(null)
        offer.setTitle(null);
        ProjectDto emptyPatch = new ProjectDto();
        service.importOffer(3L, 7L, emptyPatch);
        ArgumentCaptor<ProjectDto> cap = ArgumentCaptor.forClass(ProjectDto.class);
        verify(projectService).create(cap.capture());
        assertThat(cap.getValue().getRole()).isNull();

        // importPosting with null clientName/middlemanName/sourceName and already-set middlemanId/sourceId
        Freelance freelance = new Freelance();
        freelance.setId(3L);
        when(freelances.getReferenceById(3L)).thenReturn(freelance);
        PostingImportRequest req = new PostingImportRequest();
        ProjectDto p = new ProjectDto();
        p.setRole("Architect");
        p.setClientId(null);
        p.setMiddlemanId(22L);
        p.setSourceId(33L);
        req.setProject(p);
        req.setClientName(null);
        req.setMiddlemanName(null);
        req.setSourceName(null);
        service.importPosting(3L, req);
        assertThat(p.getClientId()).isNull();
        assertThat(p.getMiddlemanId()).isEqualTo(22L);
        assertThat(p.getSourceId()).isEqualTo(33L);

        // Blank workAddress, already-set clientId/sourceId with non-blank names, and blank middlemanName with null middlemanId
        PostingImportRequest req2 = new PostingImportRequest();
        ProjectDto p2 = new ProjectDto();
        p2.setRole("Staff Dev");
        p2.setWorkAddress("   ");
        p2.setClientId(20L);
        p2.setMiddlemanId(null);
        p2.setSourceId(30L);
        req2.setProject(p2);
        req2.setClientName("Ignored Client");
        req2.setMiddlemanName("   ");
        req2.setSourceName("Ignored Source");
        service.importPosting(3L, req2);
        assertThat(p2.getClientId()).isEqualTo(20L);
        assertThat(p2.getMiddlemanId()).isNull();
        assertThat(p2.getSourceId()).isEqualTo(30L);

        // Non-blank workAddress passed as city when creating new client
        PostingImportRequest req3 = new PostingImportRequest();
        ProjectDto p3 = new ProjectDto();
        p3.setRole("Lead");
        p3.setWorkAddress("Lyon");
        req3.setProject(p3);
        req3.setClientName("LyonCo");
        when(clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(3L, "LyonCo")).thenReturn(Optional.empty());
        service.importPosting(3L, req3);
        assertThat(p3.getClientId()).isEqualTo(20L);
    }
}
