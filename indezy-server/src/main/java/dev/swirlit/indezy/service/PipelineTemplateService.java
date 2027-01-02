package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.InterviewStepDto;
import dev.swirlit.indezy.dto.PipelineTemplateDto;
import dev.swirlit.indezy.dto.PipelineTemplateRequest;
import dev.swirlit.indezy.dto.PipelineTemplateStepsRequest;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.InterviewStepMapper;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.PipelineTemplate;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.StepChecklistItem;
import dev.swirlit.indezy.model.TemplateStep;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.PipelineTemplateRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

/**
 * Recruitment processes saved from an opportunity's steps and applied to another one: the steps come back in order, to
 * plan, each with its preparation checklist unticked.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class PipelineTemplateService {

    static final int MAX_TEMPLATES = 50;

    private final PipelineTemplateRepository templates;
    private final ProjectRepository projects;
    private final ClientRepository clients;
    private final InterviewStepRepository steps;
    private final InterviewStepMapper stepMapper;
    private final FreelanceRepository freelances;

    @Transactional(readOnly = true)
    public List<PipelineTemplateDto> list(Long freelanceId) {
        return templates.findByFreelanceIdOrderByNameAsc(freelanceId).stream().map(PipelineTemplateService::toDto).toList();
    }

    /** Saves the opportunity's steps, in the order of its timeline, as a template of its workspace. */
    public PipelineTemplateDto createFromProject(PipelineTemplateRequest request) {
        Project project = projects.findById(request.projectId()).orElseThrow(() ->
            new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, request.projectId())));
        String name = request.name().strip();
        checkRoomFor(project.getFreelance().getId(), name);
        List<TemplateStep> templateSteps = steps.findByProjectId(project.getId()).stream()
            .sorted(Comparator.comparing(InterviewStep::getDate, Comparator.nullsLast(Comparator.<LocalDateTime>naturalOrder()))
                .thenComparing(InterviewStep::getPosition, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(InterviewStep::getId))
            .map(step -> new TemplateStep(step.getTitle(), step.getChecklist().stream().map(StepChecklistItem::getLabel).toList()))
            .toList();
        if (templateSteps.isEmpty()) {
            throw new IllegalArgumentException(ErrorMessages.PIPELINE_TEMPLATE_WITHOUT_STEPS);
        }
        PipelineTemplate template = new PipelineTemplate();
        template.setName(name);
        template.setFreelance(project.getFreelance());
        template.setClient(request.clientId() == null ? null : clients.findById(request.clientId()).orElseThrow(() ->
            new ResourceNotFoundException(String.format(ErrorMessages.CLIENT_NOT_FOUND, request.clientId()))));
        template.getSteps().addAll(templateSteps);
        return toDto(templates.save(template));
    }

    /** Saves steps written out one by one, for anyone, as a template of the workspace. */
    public PipelineTemplateDto createFromSteps(Long freelanceId, PipelineTemplateStepsRequest request) {
        Freelance freelance = freelances.findById(freelanceId).orElseThrow(() ->
            new ResourceNotFoundException(String.format(ErrorMessages.FREELANCE_NOT_FOUND, freelanceId)));
        String name = request.name().strip();
        checkRoomFor(freelanceId, name);
        PipelineTemplate template = new PipelineTemplate();
        template.setName(name);
        template.setFreelance(freelance);
        request.steps().forEach(step -> template.getSteps().add(new TemplateStep(step.title().strip(), checklist(step))));
        return toDto(templates.save(template));
    }

    /** Updates a template's name and steps. */
    public PipelineTemplateDto update(Long id, PipelineTemplateStepsRequest request) {
        PipelineTemplate template = find(id);
        OptimisticLocks.check(template, request.version());
        String name = request.name().strip();
        Long freelanceId = template.getFreelance().getId();
        templates.findFirstByFreelanceIdAndNameIgnoreCase(freelanceId, name)
            .filter(other -> !other.getId().equals(id))
            .ifPresent(other -> {
                throw new InvalidStateException(String.format(ErrorMessages.PIPELINE_TEMPLATE_NAME_TAKEN, name));
            });
        template.setName(name);
        template.getSteps().clear();
        request.steps().forEach(step -> template.getSteps().add(new TemplateStep(step.title().strip(), checklist(step))));
        return toDto(templates.saveAndFlush(template));
    }

    /** Adds the template's steps to the opportunity, to plan, after the ones it has. */
    public List<InterviewStepDto> apply(Long templateId, Long projectId) {
        return apply(templateId, projectId, false);
    }

    /** Adds (or replaces, when {@code replace} is true) the template's steps on the opportunity. */
    public List<InterviewStepDto> apply(Long templateId, Long projectId, boolean replace) {
        PipelineTemplate template = find(templateId);
        Project project = projects.findById(projectId).orElseThrow(() ->
            new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, projectId)));
        List<InterviewStep> existing = steps.findByProjectId(projectId);
        int basePosition = 0;
        if (replace) {
            if (!existing.isEmpty()) {
                steps.deleteAll(existing);
                steps.flush();
            }
        } else {
            basePosition = existing.stream()
                .map(InterviewStep::getPosition)
                .filter(java.util.Objects::nonNull)
                .mapToInt(Integer::intValue)
                .max()
                .orElse(existing.size() - 1) + 1;
        }
        List<TemplateStep> sourceSteps = template.getSteps();
        List<InterviewStep> created = new java.util.ArrayList<>(sourceSteps.size());
        for (int i = 0; i < sourceSteps.size(); i++) {
            TemplateStep templateStep = sourceSteps.get(i);
            InterviewStep step = new InterviewStep();
            step.setTitle(templateStep.getTitle());
            step.setStatus(StepStatus.TO_PLAN);
            step.setPosition(basePosition + i);
            step.setProject(project);
            templateStep.checklistItems().forEach(label -> step.getChecklist().add(new StepChecklistItem(label, false)));
            created.add(step);
        }
        return steps.saveAllAndFlush(created).stream().map(stepMapper::toDto).toList();
    }

    public void delete(Long id) {
        delete(id, null);
    }

    public void delete(Long id, Long version) {
        PipelineTemplate template = find(id);
        OptimisticLocks.check(template, version);
        templates.delete(template);
    }

    /** The step's items on one line each, as the template stores them one per line. */
    private static List<String> checklist(PipelineTemplateStepsRequest.Step step) {
        return step.checklist() == null ? List.of() : step.checklist().stream().map(label -> label.replaceAll("\\s+", " ").strip()).toList();
    }

    private void checkRoomFor(Long freelanceId, String name) {
        if (templates.countByFreelanceId(freelanceId) >= MAX_TEMPLATES) {
            throw new InvalidStateException(String.format(ErrorMessages.PIPELINE_TEMPLATES_LIMIT, MAX_TEMPLATES));
        }
        if (templates.existsByFreelanceIdAndNameIgnoreCase(freelanceId, name)) {
            throw new InvalidStateException(String.format(ErrorMessages.PIPELINE_TEMPLATE_NAME_TAKEN, name));
        }
    }

    private PipelineTemplate find(Long id) {
        return templates.findById(id).orElseThrow(() ->
            new ResourceNotFoundException(String.format(ErrorMessages.PIPELINE_TEMPLATE_NOT_FOUND, id)));
    }

    private static PipelineTemplateDto toDto(PipelineTemplate template) {
        return new PipelineTemplateDto(template.getId(), template.getName(),
            template.getClient() == null ? null : template.getClient().getId(),
            template.getClient() == null ? null : template.getClient().getCompanyName(),
            template.getSteps().stream().map(step -> new PipelineTemplateDto.Step(step.getTitle(), step.checklistItems())).toList(),
            template.getVersion());
    }
}
