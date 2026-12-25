package dev.swirlit.indezy.ai;

import com.anthropic.models.messages.OutputConfig;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProjectNote;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ProjectNoteRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SemanticSearchAiServiceTest {

    private final AiService ai = mock(AiService.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final ProjectNoteRepository notes = mock(ProjectNoteRepository.class);
    private final SemanticSearchAiService service = new SemanticSearchAiService(ai, dev.swirlit.indezy.service.Transactions.inline(), projects, notes);

    private static Project project(long id, String role, String description) {
        Project project = new Project();
        project.setId(id);
        project.setRole(role);
        project.setDescription(description);
        project.setStatus(ProjectStatus.LOST);
        project.setCreatedAt(LocalDateTime.of(2026, 1, (int) id, 9, 0));
        Client client = new Client();
        client.setCompanyName("Banque Exemple");
        project.setClient(client);
        return project;
    }

    @Test
    void givesTheAiTheRecordsAndKeepsOnlyTheIdsItWasGivenOnceEach() {
        Project payments = project(2, "Lead Java", "Refonte du SI de paiement, Kafka et Spring");
        Project data = project(3, "Data engineer", "Pipelines Spark");
        ProjectNote note = new ProjectNote();
        note.setId(7L);
        note.setProject(payments);
        note.setContent("Le client a trouvé notre TJM trop élevé, " + "très ".repeat(80) + "fin");
        when(projects.findByFreelanceId(5L)).thenReturn(List.of(data, payments));
        when(notes.findByFreelanceId(5L)).thenReturn(List.of(note));
        when(ai.structured(anyLong(), eq(AiFeature.SEARCH), any(), any(), eq(SemanticSearchAiService.Reading.class), anyLong(),
            eq(OutputConfig.Effort.LOW))).thenReturn(new SemanticSearchAiService.Reading(List.of(
                new SemanticSearchAiService.Found("n7", " Le TJM y a été jugé trop haut. "), new SemanticSearchAiService.Found("O99", "invented"),
                new SemanticSearchAiService.Found("N7", "again"), new SemanticSearchAiService.Found("O2", "Paiements"))));

        List<SemanticSearchAiService.Hit> hits = service.search(1L, 5L, "missions perdues à cause du tarif");

        assertThat(hits).extracting(SemanticSearchAiService.Hit::kind, SemanticSearchAiService.Hit::projectId, SemanticSearchAiService.Hit::why)
            .containsExactly(org.assertj.core.groups.Tuple.tuple("NOTE", 2L, "Le TJM y a été jugé trop haut."),
                org.assertj.core.groups.Tuple.tuple("OPPORTUNITY", 2L, "Paiements"));
        assertThat(hits.getFirst().title()).isEqualTo("Lead Java · Banque Exemple");
        assertThat(hits.getFirst().excerpt()).hasSize(240).endsWith("…");
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(ai).structured(eq(1L), eq(AiFeature.SEARCH), any(), text.capture(), eq(SemanticSearchAiService.Reading.class), anyLong(), any());
        // The newest opportunity first, then the notes.
        assertThat(text.getValue()).contains("<question>\nmissions perdues à cause du tarif\n</question>");
        assertThat(text.getValue().indexOf("O3 | Data engineer")).isLessThan(text.getValue().indexOf("O2 | Lead Java")).isPositive();
        assertThat(text.getValue()).contains("N7 | on Lead Java · Banque Exemple | Le client a trouvé");
    }

    @Test
    void asksNothingOfAWorkspaceWithoutRecords() {
        assertThat(service.search(1L, 5L, "tarif")).isEmpty();
        verify(ai, never()).structured(anyLong(), any(), any(), any(), any(), anyLong(), any());
    }

    @Test
    void searchesClientsContactsInteractionsAndStepNotes() {
        var clientRepo = mock(dev.swirlit.indezy.repository.ClientRepository.class);
        var contactRepo = mock(dev.swirlit.indezy.repository.ContactRepository.class);
        var interactionRepo = mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        service.setCrmRepositories(clientRepo, contactRepo, interactionRepo);

        Client esn = new Client();
        esn.setId(4L);
        esn.setCompanyName("ESN Beta");
        esn.setCity("Paris");
        esn.setDomain("Finance");
        esn.setNotes("Good margin");

        Project p = project(2L, "Architecte", "Desc");
        p.setMiddleman(esn);
        p.setWorkAddress("La Défense");
        p.setLostReason(dev.swirlit.indezy.model.enums.LostReason.RATE_TOO_LOW);
        var step = new dev.swirlit.indezy.model.InterviewStep();
        step.setNotes("Asked about Kafka");
        p.setSteps(List.of(step));

        dev.swirlit.indezy.model.Contact active = new dev.swirlit.indezy.model.Contact();
        active.setId(9L);
        active.setFirstName("Claire");
        active.setLastName("Dupont");
        active.setJobTitle("Manager");
        active.setEmail("c@esn.fr");
        active.setClient(esn);
        dev.swirlit.indezy.model.Contact anon = new dev.swirlit.indezy.model.Contact();
        anon.setId(10L);
        anon.setAnonymizedAt(LocalDateTime.now());

        dev.swirlit.indezy.model.ContactInteraction interaction = new dev.swirlit.indezy.model.ContactInteraction();
        interaction.setId(15L);
        interaction.setContact(active);
        interaction.setProject(p);
        interaction.setOccurredOn(java.time.LocalDate.of(2026, 6, 1));
        interaction.setSummary("Discussed 750 EUR rate");

        when(projects.findByFreelanceId(5L)).thenReturn(List.of(p));
        when(notes.findByFreelanceId(5L)).thenReturn(List.of());
        when(clientRepo.findByFreelanceId(5L)).thenReturn(List.of(esn));
        when(contactRepo.findByFreelanceId(5L)).thenReturn(List.of(active, anon));
        when(interactionRepo.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(5L))
            .thenReturn(List.of(interaction));
        when(ai.structured(anyLong(), eq(AiFeature.SEARCH), any(), any(), eq(SemanticSearchAiService.Reading.class), anyLong(),
            eq(OutputConfig.Effort.LOW))).thenReturn(new SemanticSearchAiService.Reading(List.of(
                new SemanticSearchAiService.Found("C4", "Client match"),
                new SemanticSearchAiService.Found("P9", "Contact match"),
                new SemanticSearchAiService.Found("I15", "Exchange match"))));

        List<SemanticSearchAiService.Hit> hits = service.search(1L, 5L, "ESN finance");
        assertThat(hits).extracting(SemanticSearchAiService.Hit::kind)
            .containsExactly("CLIENT", "CONTACT", "INTERACTION");
    }

    @Test
    void handlesNullableFieldsRecordConstructorsBlankSummariesAndMaxTenHits() {
        assertThat(new SemanticSearchAiService.Reading(null).found()).isEmpty();
        var withNull = new java.util.ArrayList<SemanticSearchAiService.Found>();
        withNull.add(null);
        withNull.add(new SemanticSearchAiService.Found("O1", null));
        assertThat(new SemanticSearchAiService.Reading(withNull).found()).hasSize(1);
        assertThat(new SemanticSearchAiService.Hit("OPPORTUNITY", 1L, null, "Role", "Ex", "Why").clientId()).isNull();

        var clientRepo = mock(dev.swirlit.indezy.repository.ClientRepository.class);
        var contactRepo = mock(dev.swirlit.indezy.repository.ContactRepository.class);
        var interactionRepo = mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        service.setCrmRepositories(clientRepo, contactRepo, interactionRepo);

        // Project without client, blank step notes, null createdAt
        Project bare = new Project();
        bare.setId(1L);
        bare.setRole("Backend");
        bare.setStatus(ProjectStatus.WON);
        bare.setTechStack("   ");
        bare.setNotes("");
        bare.setEndReason("Budget");
        var nullStep = new dev.swirlit.indezy.model.InterviewStep();
        var blankStep = new dev.swirlit.indezy.model.InterviewStep();
        blankStep.setNotes("   ");
        bare.setSteps(List.of(nullStep, blankStep));

        ProjectNote nullContentNote = new ProjectNote();
        nullContentNote.setId(2L);
        nullContentNote.setProject(bare);
        nullContentNote.setContent(null);

        Client blacklisted = new Client();
        blacklisted.setId(3L);
        blacklisted.setCompanyName("BadCorp");
        blacklisted.setCity("   ");
        blacklisted.setBlacklistReason("Late payer");

        dev.swirlit.indezy.model.Contact solo = new dev.swirlit.indezy.model.Contact();
        solo.setId(4L);
        solo.setFirstName("Sam");
        solo.setLastName("Solo");
        solo.setJobTitle("   ");

        dev.swirlit.indezy.model.ContactInteraction noSummary = new dev.swirlit.indezy.model.ContactInteraction();
        noSummary.setId(5L);
        dev.swirlit.indezy.model.ContactInteraction blankSummary = new dev.swirlit.indezy.model.ContactInteraction();
        blankSummary.setId(6L);
        blankSummary.setSummary("   ");
        dev.swirlit.indezy.model.ContactInteraction orphan = new dev.swirlit.indezy.model.ContactInteraction();
        orphan.setId(7L);
        orphan.setSummary("Orphan exchange");
        orphan.setOccurredOn(java.time.LocalDate.of(2026, 6, 2));
        dev.swirlit.indezy.model.ContactInteraction noClientContact = new dev.swirlit.indezy.model.ContactInteraction();
        noClientContact.setId(8L);
        noClientContact.setContact(solo);
        noClientContact.setSummary("Direct call");
        noClientContact.setOccurredOn(java.time.LocalDate.of(2026, 6, 3));

        when(projects.findByFreelanceId(5L)).thenReturn(List.of(bare));
        when(notes.findByFreelanceId(5L)).thenReturn(List.of(nullContentNote));
        when(clientRepo.findByFreelanceId(5L)).thenReturn(List.of(blacklisted));
        when(contactRepo.findByFreelanceId(5L)).thenReturn(List.of(solo));
        when(interactionRepo.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(5L))
            .thenReturn(List.of(noSummary, blankSummary, orphan, noClientContact));
        when(ai.structured(anyLong(), eq(AiFeature.SEARCH), any(), any(), eq(SemanticSearchAiService.Reading.class), anyLong(),
            eq(OutputConfig.Effort.LOW))).thenReturn(new SemanticSearchAiService.Reading(List.of(
                new SemanticSearchAiService.Found(null, "missing id"),
                new SemanticSearchAiService.Found("O1", null),
                new SemanticSearchAiService.Found("N2", "Null note"),
                new SemanticSearchAiService.Found("C3", "Blacklisted"),
                new SemanticSearchAiService.Found("P4", "Solo"),
                new SemanticSearchAiService.Found("I7", "Orphan"),
                new SemanticSearchAiService.Found("I8", "Direct"))));

        List<SemanticSearchAiService.Hit> hits = service.search(1L, 5L, "budget");
        assertThat(hits).hasSize(6);
        assertThat(hits.getFirst().why()).isNull();
        assertThat(hits.getFirst().title()).isEqualTo("Backend");

        // Cap at HITS_MAX (10)
        var records = new java.util.LinkedHashMap<String, SemanticSearchAiService.Hit>();
        var found = new java.util.ArrayList<SemanticSearchAiService.Found>();
        for (int i = 1; i <= 12; i++) {
            String key = "O" + i;
            records.put(key, new SemanticSearchAiService.Hit("OPPORTUNITY", (long) i, null, "R" + i, "E", null));
            found.add(new SemanticSearchAiService.Found(key, "w" + i));
        }
        assertThat(SemanticSearchAiService.hits(new SemanticSearchAiService.Reading(found), records))
            .hasSize(SemanticSearchAiService.HITS_MAX);
    }
}
