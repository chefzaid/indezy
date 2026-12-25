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
}
