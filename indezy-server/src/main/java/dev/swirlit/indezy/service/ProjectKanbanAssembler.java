package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.UserPreferenceDefaults;
import dev.swirlit.indezy.dto.KanbanBoardDto;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.util.TextFolding;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Builds and reorders a freelance workspace's opportunity Kanban board, including potential-duplicate detection
 * across clients and intermediaries.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class ProjectKanbanAssembler {

    private static final List<ProjectStatus> KANBAN_COLUMN_ORDER = Arrays.asList(
        ProjectStatus.CONTACT,
        ProjectStatus.INTERVIEW,
        ProjectStatus.OFFER,
        ProjectStatus.LOST,
        ProjectStatus.WITHDRAWN,
        ProjectStatus.WON
    );

    private final ProjectRepository projectRepository;
    private final FreelanceRepository freelanceRepository;

    KanbanBoardDto getKanbanBoard(Long freelanceId, Long seasonId) {
        log.debug("Getting kanban board for freelance: {} (season: {})", freelanceId, seasonId);

        List<Project> projects = (seasonId != null ?
            projectRepository.findByFreelanceIdAndSeasonId(freelanceId, seasonId) :
            projectRepository.findByFreelanceId(freelanceId)).stream()
            .filter(project -> project.getArchivedAt() == null)
            .toList();

        Map<String, List<KanbanBoardDto.ProjectCardDto>> columns = new LinkedHashMap<>();
        for (ProjectStatus status : KANBAN_COLUMN_ORDER) {
            columns.put(status.name(), new ArrayList<>());
        }

        Set<Long> duplicateIds = findPotentialDuplicateIds(projects);

        for (Project project : projects) {
            ProjectStatus status = project.getStatus() != null ? project.getStatus() : ProjectStatus.CONTACT;
            KanbanBoardDto.ProjectCardDto card = createProjectCard(project);
            card.setIsPotentialDuplicate(duplicateIds.contains(project.getId()));
            columns.get(status.name()).add(card);
        }

        // Pin favorites to the top, then honour the manual board position (cards without one last).
        Comparator<KanbanBoardDto.ProjectCardDto> byFavorite =
            Comparator.comparingInt(card -> Boolean.TRUE.equals(card.getIsFavorite()) ? 0 : 1);
        Comparator<KanbanBoardDto.ProjectCardDto> byPosition =
            Comparator.comparing(KanbanBoardDto.ProjectCardDto::getBoardPosition,
                Comparator.nullsLast(Comparator.naturalOrder()));
        columns.values().forEach(cards -> cards.sort(byFavorite.thenComparing(byPosition)));

        KanbanBoardDto kanbanBoard = new KanbanBoardDto();
        kanbanBoard.setInactivityDays(freelanceRepository.findInactivityDays(freelanceId)
            .orElse(UserPreferenceDefaults.INACTIVITY_DAYS));
        kanbanBoard.setColumns(columns);
        kanbanBoard.setColumnOrder(KANBAN_COLUMN_ORDER.stream().map(Enum::name).toList());
        return kanbanBoard;
    }

    void reorderKanbanColumn(Long freelanceId, List<Long> orderedProjectIds) {
        if (orderedProjectIds == null || orderedProjectIds.size() > ProjectService.KANBAN_REORDER_MAX) {
            throw new IllegalArgumentException("A column's order holds " + ProjectService.KANBAN_REORDER_MAX + " cards at most");
        }
        log.debug("Reordering {} kanban cards for freelance: {}", orderedProjectIds.size(), freelanceId);
        Map<Long, Project> projectsById = new HashMap<>();
        for (Project project : projectRepository.findAllById(orderedProjectIds.stream().filter(Objects::nonNull).distinct().toList())) {
            projectsById.put(project.getId(), project);
        }

        List<Project> toSave = new ArrayList<>();
        for (int position = 0; position < orderedProjectIds.size(); position++) {
            Project project = projectsById.get(orderedProjectIds.get(position));
            if (project != null && project.getFreelance() != null &&
                project.getFreelance().getId().equals(freelanceId)) {
                project.setBoardPosition(position);
                toSave.add(project);
            }
        }
        projectRepository.saveAllAndFlush(toSave);
        log.info("Reordered {} kanban cards for freelance: {}", toSave.size(), freelanceId);
    }

    private KanbanBoardDto.ProjectCardDto createProjectCard(Project project) {
        KanbanBoardDto.ProjectCardDto card = new KanbanBoardDto.ProjectCardDto();
        card.setProjectId(project.getId());
        card.setRole(project.getRole());
        card.setStatus(project.getStatus() != null ? project.getStatus().name() : ProjectStatus.CONTACT.name());
        card.setClientName(project.getClient() != null ? project.getClient().getCompanyName() : null);
        card.setMiddlemanName(project.getMiddleman() != null ? project.getMiddleman().getCompanyName() : null);
        card.setPlace(project.getPlace());
        card.setDailyRate(project.getDailyRate());
        card.setPricingKind(project.getPricingKind() != null ? project.getPricingKind().name() : null);
        card.setFixedBudget(project.getFixedBudget());
        card.setWorkMode(project.getWorkMode() != null ? project.getWorkMode().toString() : null);
        card.setTechStack(project.getTechStack());
        card.setSourceName(project.getSource() != null ? project.getSource().getName() : null);
        card.setStartDate(project.getStartDate() != null ? project.getStartDate().toString() : null);
        card.setDurationInMonths(project.getDurationInMonths());
        card.setNotes(project.getNotes());
        card.setPersonalRating(project.getPersonalRating());
        card.setIsFavorite(project.getIsFavorite());
        card.setBoardPosition(project.getBoardPosition());
        card.setUpdatedAt(project.getUpdatedAt() != null ? project.getUpdatedAt().toString() : null);
        card.setRefusedBy(project.getRefusedBy() != null ? project.getRefusedBy().name() : null);
        card.setLostReason(project.getLostReason() != null ? project.getLostReason().name() : null);

        // The opportunity's own steps, read 50 opportunities at a time (default_batch_fetch_size) rather than one query each.
        List<InterviewStep> steps = project.getSteps();
        card.setTotalSteps(steps.size());
        card.setCompletedSteps((int) steps.stream().filter(InterviewStep::isCompleted).count());
        card.setFailedSteps((int) steps.stream().filter(InterviewStep::isFailed).count());
        card.setVersion(project.getVersion());

        return card;
    }

    /**
     * Flags opportunities that look like duplicates: the same client or intermediary (ESN) and the same normalized
     * role (case-, accent-, and punctuation-folded), e.g. a mission added manually under a final client via an ESN
     * and also imported from the feed under that ESN.
     */
    private Set<Long> findPotentialDuplicateIds(List<Project> projects) {
        Map<String, Set<Long>> byCompanyAndRole = new HashMap<>();
        for (Project project : projects) {
            if (project.getId() == null || project.getRole() == null) {
                continue;
            }
            String normalizedRole = TextFolding.words(project.getRole());
            if (normalizedRole.isEmpty()) {
                continue;
            }
            if (project.getClient() != null && project.getClient().getId() != null) {
                String key = project.getClient().getId() + "|" + normalizedRole;
                byCompanyAndRole.computeIfAbsent(key, k -> new HashSet<>()).add(project.getId());
            }
            if (project.getMiddleman() != null && project.getMiddleman().getId() != null) {
                String key = project.getMiddleman().getId() + "|" + normalizedRole;
                byCompanyAndRole.computeIfAbsent(key, k -> new HashSet<>()).add(project.getId());
            }
        }

        Set<Long> duplicateIds = new HashSet<>();
        for (Set<Long> ids : byCompanyAndRole.values()) {
            if (ids.size() > 1) {
                duplicateIds.addAll(ids);
            }
        }
        return duplicateIds;
    }
}
