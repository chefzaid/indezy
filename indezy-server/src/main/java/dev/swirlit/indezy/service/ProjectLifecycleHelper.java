package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.ProjectMapper;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.RefusedBy;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.scraping.FrenchDates;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Lifecycle state transitions extracted from {@link ProjectService}: status updates, mission ending/resuming,
 * archiving/restoring, favorite toggling, and GDPR import lifecycle restoration.
 */
@Slf4j
final class ProjectLifecycleHelper {

    private ProjectLifecycleHelper() {
    }

    record StatusChange(ProjectStatus status, RefusedBy refusedBy, LostReason lostReason, Long version) {
    }

    static ProjectDto updateStatus(ProjectRepository projectRepository, ProjectMapper projectMapper,
                                   ProjectService owner, Long id, StatusChange change) {
        log.debug("Updating project status with id: {} to status: {}", id, change.status());
        Project project = findOrThrow(projectRepository, id);
        OptimisticLocks.check(Project.class, id, change.version(), project.getVersion());
        ProjectStatus previousStatus = project.getStatus();
        project.setStatus(change.status());
        project.setRefusedBy(change.refusedBy());
        project.setLostReason(change.lostReason());
        // Who refused and why only apply to refused opportunities, the end of a mission to won ones.
        project.clearOtherOutcomes();
        Project updatedProject = projectRepository.saveAndFlush(project);
        owner.publishStatusChange(updatedProject, previousStatus);
        log.info("Updated project status with id: {} to status: {}", id, change.status());
        return projectMapper.toDto(updatedProject);
    }

    static ProjectDto endMission(ProjectRepository projectRepository, ProjectMapper projectMapper,
                                 Long id, LocalDate endedOn, String reason, Long version) {
        Project project = findOrThrow(projectRepository, id);
        OptimisticLocks.check(project, version);
        if (!ProjectStatus.WON.equals(project.getStatus())) {
            throw new InvalidStateException("Only an accepted mission can be ended");
        }
        if (project.getStartDate() != null && endedOn.isBefore(project.getStartDate())) {
            throw new IllegalArgumentException("A mission cannot end before it starts");
        }
        project.setEndedOn(endedOn);
        project.setEndReason(reason == null ? null : reason.strip());
        Project saved = projectRepository.saveAndFlush(project);
        log.info("Ended mission with id: {} on {}", id, endedOn);
        return projectMapper.toDto(saved);
    }

    static ProjectDto resumeMission(ProjectRepository projectRepository, ProjectMapper projectMapper,
                                    Long id, Long version) {
        Project project = findOrThrow(projectRepository, id);
        OptimisticLocks.check(project, version);
        if (project.getEndedOn() != null) {
            project.setEndedOn(null);
            project.setEndReason(null);
            project = projectRepository.saveAndFlush(project);
            log.info("Resumed mission with id: {}", id);
        }
        return projectMapper.toDto(project);
    }

    static ProjectDto setArchived(ProjectRepository projectRepository, ProjectMapper projectMapper,
                                  Clock clock, Long id, boolean archived, Long version) {
        Project project = findOrThrow(projectRepository, id);
        OptimisticLocks.check(project, version);
        if (archived != (project.getArchivedAt() != null)) {
            project.setArchivedAt(archived ? LocalDateTime.now(clock.withZone(FrenchDates.PARIS)) : null);
            project = projectRepository.saveAndFlush(project);
            log.info("{} project with id: {}", archived ? "Archived" : "Restored", id);
        }
        return projectMapper.toDto(project);
    }

    static ProjectDto toggleFavorite(ProjectRepository projectRepository, ProjectMapper projectMapper,
                                     Long id, Long version) {
        log.debug("Toggling favorite flag for project with id: {}", id);
        Project project = findOrThrow(projectRepository, id);
        OptimisticLocks.check(project, version);
        project.setIsFavorite(!Boolean.TRUE.equals(project.getIsFavorite()));
        Project updatedProject = projectRepository.saveAndFlush(project);
        log.info("Toggled favorite flag for project with id: {} to: {}", id, updatedProject.getIsFavorite());
        return projectMapper.toDto(updatedProject);
    }

    static void restoreImportLifecycle(ProjectRepository projectRepository, Long projectId,
                                       LocalDateTime archivedAt, LocalDate endedOn, String endReason) {
        projectRepository.findById(projectId).ifPresent(project -> {
            if (archivedAt != null) {
                project.setArchivedAt(archivedAt);
            }
            if (endedOn != null) {
                project.setEndedOn(endedOn);
            }
            if (endReason != null && !endReason.isBlank()) {
                project.setEndReason(endReason.strip());
            }
            projectRepository.saveAndFlush(project);
        });
    }

    private static Project findOrThrow(ProjectRepository projectRepository, Long id) {
        return projectRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, id)));
    }
}
