package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.UserPreferenceDefaults;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * Archives the pipeline opportunities left idle for their account's inactivity period, for the accounts that asked for
 * it: the ones the dashboard and the Kanban board flag as stale, the same day count included.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProjectArchivingService {

    private final FreelanceRepository freelances;
    private final ProjectRepository projects;

    /** Archives every opted-in workspace's idle opportunities as of {@code now}; how many it archived. */
    @Transactional
    public int archiveIdle(LocalDateTime now) {
        return archiveIdle(now, now);
    }

    /**
     * Archives every opted-in workspace's idle opportunities whose {@code updatedAt} is before
     * {@code idleNow.minusDays(inactivityDays)}, recording {@code archivedAt} in Paris time to match manual archiving.
     */
    @Transactional
    public int archiveIdle(LocalDateTime idleNow, LocalDateTime archivedAt) {
        java.util.Map<Integer, java.util.List<Long>> byInactivityDays = new java.util.LinkedHashMap<>();
        for (Object[] workspace : freelances.findAutoArchivingWorkspaces()) {
            Long freelanceId = (Long) workspace[0];
            int inactivityDays = workspace[1] != null ? (Integer) workspace[1] : UserPreferenceDefaults.INACTIVITY_DAYS;
            byInactivityDays.computeIfAbsent(inactivityDays, k -> new java.util.ArrayList<>()).add(freelanceId);
        }
        int archived = 0;
        for (java.util.Map.Entry<Integer, java.util.List<Long>> entry : byInactivityDays.entrySet()) {
            archived += projects.archiveIdleForWorkspaces(
                entry.getValue(), idleNow.minusDays(entry.getKey()), archivedAt);
        }
        if (archived > 0) {
            log.info("Archived {} idle opportunities", archived);
        }
        return archived;
    }
}
