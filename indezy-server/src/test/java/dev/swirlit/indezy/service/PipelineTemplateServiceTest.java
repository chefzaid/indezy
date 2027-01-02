package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.InterviewStepDto;
import dev.swirlit.indezy.dto.PipelineTemplateDto;
import dev.swirlit.indezy.dto.PipelineTemplateRequest;
import dev.swirlit.indezy.dto.PipelineTemplateStepsRequest;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.InterviewStepMapper;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.PipelineTemplate;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.StepChecklistItem;
import dev.swirlit.indezy.model.TemplateStep;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.PipelineTemplateRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PipelineTemplateServiceTest {

    @Mock private PipelineTemplateRepository templates;
    @Mock private ProjectRepository projects;
    @Mock private ClientRepository clients;
    @Mock private InterviewStepRepository steps;
    @Mock private InterviewStepMapper stepMapper;
    @Mock private FreelanceRepository freelances;

    private PipelineTemplateService service;
    private Freelance freelance;
    private Project project;

    @BeforeEach
    void setUp() {
        service = new PipelineTemplateService(templates, projects, clients, steps, stepMapper, freelances);
        freelance = new Freelance();
        freelance.setId(7L);
        project = new Project();
        project.setId(20L);
        project.setFreelance(freelance);
    }

    @Test
    void coversUpdateNameCollisionApplyReplaceEmptyAndNonEmptyAndCrudGuards() {
        PipelineTemplate tpl = new PipelineTemplate();
        tpl.setId(1L);
        tpl.setName("Bank Standard");
        tpl.setFreelance(freelance);
        tpl.getSteps().add(new TemplateStep("Tech Call", List.of("Prepare Java")));

        PipelineTemplate other = new PipelineTemplate();
        other.setId(2L);
        other.setName("Taken Name");
        other.setFreelance(freelance);

        when(templates.findById(1L)).thenReturn(Optional.of(tpl));
        when(templates.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        // Update keeping own name (filter !other.getId().equals(id) -> false) succeeds
        when(templates.findFirstByFreelanceIdAndNameIgnoreCase(7L, "Bank Standard")).thenReturn(Optional.of(tpl));
        PipelineTemplateDto updated = service.update(1L, new PipelineTemplateStepsRequest(
            "  Bank Standard  ", null, List.of(new PipelineTemplateStepsRequest.Step("Screening", null))));
        assertThat(updated.name()).isEqualTo("Bank Standard");

        // Update colliding with another template id throws InvalidStateException
        when(templates.findFirstByFreelanceIdAndNameIgnoreCase(7L, "Taken Name")).thenReturn(Optional.of(other));
        assertThatThrownBy(() -> service.update(1L, new PipelineTemplateStepsRequest(
            "Taken Name", null, List.of(new PipelineTemplateStepsRequest.Step("Screening", List.of("Check  rate"))))))
            .isInstanceOf(InvalidStateException.class);

        // apply(replace=true) with existing steps deletes & flushes; with empty existing skips deleteAll
        InterviewStep existing = new InterviewStep();
        existing.setId(100L);
        existing.setPosition(2);
        when(projects.findById(20L)).thenReturn(Optional.of(project));
        when(steps.saveAllAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(stepMapper.toDto(any())).thenReturn(new InterviewStepDto());

        when(steps.findByProjectId(20L)).thenReturn(List.of(existing));
        assertThat(service.apply(1L, 20L, true)).hasSize(1);
        verify(steps).deleteAll(List.of(existing));
        verify(steps).flush();

        when(steps.findByProjectId(20L)).thenReturn(List.of());
        assertThat(service.apply(1L, 20L, true)).hasSize(1);
        // apply(replace=false) appends after existing
        when(steps.findByProjectId(20L)).thenReturn(List.of(existing));
        assertThat(service.apply(1L, 20L)).hasSize(1);

        // createFromProject, createFromSteps, list, delete & error branches
        Client client = new Client();
        client.setId(5L);
        client.setCompanyName("Acme");
        existing.setTitle("Intro");
        existing.getChecklist().add(new StepChecklistItem("Item", true));
        when(clients.findById(5L)).thenReturn(Optional.of(client));
        when(templates.save(any())).thenAnswer(inv -> inv.getArgument(0));
        assertThat(service.createFromProject(new PipelineTemplateRequest("From Proj", 20L, 5L)).clientName()).isEqualTo("Acme");

        when(steps.findByProjectId(20L)).thenReturn(List.of());
        assertThatThrownBy(() -> service.createFromProject(new PipelineTemplateRequest("Empty", 20L, null)))
            .isInstanceOf(IllegalArgumentException.class);

        when(freelances.findById(7L)).thenReturn(Optional.of(freelance));
        assertThat(service.createFromSteps(7L, new PipelineTemplateStepsRequest("Custom", null,
            List.of(new PipelineTemplateStepsRequest.Step("Call", List.of("Prep"))))).name()).isEqualTo("Custom");
        when(templates.findByFreelanceIdOrderByNameAsc(7L)).thenReturn(List.of(tpl));
        assertThat(service.list(7L)).hasSize(1);
        service.delete(1L);
        verify(templates).delete(tpl);

        when(templates.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.delete(99L)).isInstanceOf(ResourceNotFoundException.class);
        when(templates.countByFreelanceId(7L)).thenReturn((long) PipelineTemplateService.MAX_TEMPLATES);
        assertThatThrownBy(() -> service.createFromSteps(7L, new PipelineTemplateStepsRequest("TooMany", null,
            List.of(new PipelineTemplateStepsRequest.Step("S", null))))).isInstanceOf(InvalidStateException.class);
        verify(steps, never()).deleteAll(List.of());
    }
}
