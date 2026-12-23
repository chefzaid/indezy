package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.InterviewBriefDtos.ChecklistItemBrief;
import dev.swirlit.indezy.dto.InterviewBriefDtos.CompanyBrief;
import dev.swirlit.indezy.dto.InterviewBriefDtos.ContactBrief;
import dev.swirlit.indezy.dto.InterviewBriefDtos.InteractionBrief;
import dev.swirlit.indezy.dto.InterviewBriefDtos.InterviewBrief;
import dev.swirlit.indezy.dto.InterviewBriefDtos.NotesPatch;
import dev.swirlit.indezy.dto.InterviewBriefDtos.StepBrief;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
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
            toStep(step)
        );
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
