package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.SeasonDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.SeasonMapper;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Season;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SeasonRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Job-hunting seasons: bounded prospection periods, each with its own pipeline and dashboard.
 * Creating a season adopts the workspace's unassigned opportunities created within its dates, and
 * new opportunities join the season running on the day they are created.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class SeasonService {

    /** The zone dates are told in: the workspace's days are French days, whatever the container's zone. */
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private final SeasonRepository seasonRepository;
    private final FreelanceRepository freelanceRepository;
    private final ProjectRepository projectRepository;
    private final SeasonMapper seasonMapper;
    private Clock clock = Clock.systemUTC();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setClock(Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    @Transactional(readOnly = true)
    public List<SeasonDto> findByFreelanceId(Long freelanceId) {
        LocalDate today = today();
        List<Season> seasons = seasonRepository.findByFreelanceIdOrderByStartDateDesc(freelanceId);
        if (seasons.isEmpty()) {
            return List.of();
        }
        // Their opportunities counted at once, not one query a season.
        Map<Long, Long> counts = new HashMap<>();
        projectRepository.countBySeasonIds(seasons.stream().map(Season::getId).toList())
            .forEach(row -> counts.put((Long) row[0], (Long) row[1]));
        return seasons.stream()
            .map(season -> toDto(season, today, counts.getOrDefault(season.getId(), 0L)))
            .toList();
    }

    public SeasonDto create(SeasonDto dto) {
        validateDates(dto);
        Freelance freelance = freelanceRepository.findById(dto.getFreelanceId())
            .orElseThrow(() -> new ResourceNotFoundException(
                String.format(ErrorMessages.FREELANCE_NOT_FOUND, dto.getFreelanceId())));

        Season season = seasonMapper.toEntity(dto);
        season.setFreelance(freelance);
        if (season.getTargetDailyRate() == null) {
            season.setTargetDailyRate(freelanceRepository.findTargetDailyRate(freelance.getId()).orElse(null));
        }
        Season saved = seasonRepository.save(season);
        int adopted = adoptUnassignedProjects(saved);
        log.info("Created season {} for freelance {} and attached {} existing opportunities",
            saved.getId(), freelance.getId(), adopted);
        return toDto(saved, today());
    }

    public SeasonDto update(Long id, SeasonDto dto) {
        validateDates(dto);
        Season season = getSeason(id);
        if (dto.getVersion() != null && !dto.getVersion().equals(season.getVersion())) {
            throw new ObjectOptimisticLockingFailureException(Season.class, id);
        }
        seasonMapper.updateEntity(dto, season);
        // Flushed, so that the answer carries the new version.
        Season saved = seasonRepository.saveAndFlush(season);
        if (!saved.isClosed()) {
            adoptUnassignedProjects(saved);
        }
        return toDto(saved, today());
    }

    /** Deletes a season; its opportunities are kept and simply no longer belong to a season. */
    public void delete(Long id) {
        delete(id, null);
    }

    /** Deletes a season with optional optimistic-lock version check. */
    public void delete(Long id, Long version) {
        Season season = getSeason(id);
        OptimisticLocks.check(season, version);
        projectRepository.clearSeason(season.getId());
        seasonRepository.delete(season);
        log.info("Deleted season {}", id);
    }

    /**
     * The season a new opportunity joins: the running season that started most recently, if any.
     */
    @Transactional(readOnly = true)
    public Optional<Season> findCurrentSeason(Long freelanceId) {
        LocalDate today = today();
        return seasonRepository.findByFreelanceIdOrderByStartDateDesc(freelanceId).stream()
            .filter(season -> season.isActiveOn(today))
            .findFirst();
    }

    /** Loads a season and checks it belongs to the given workspace. */
    @Transactional(readOnly = true)
    public Season getSeasonOfFreelance(Long seasonId, Long freelanceId) {
        Season season = getSeason(seasonId);
        if (freelanceId != null && !season.getFreelance().getId().equals(freelanceId)) {
            throw new ResourceNotFoundException(String.format(ErrorMessages.SEASON_NOT_FOUND, seasonId));
        }
        return season;
    }

    private int adoptUnassignedProjects(Season season) {
        LocalDateTime from = season.getStartDate().atStartOfDay();
        LocalDateTime to = (season.getEndDate() != null ? season.getEndDate() : today()).plusDays(1).atStartOfDay();
        List<Project> projects = projectRepository.findUnassignedCreatedBetween(
            season.getFreelance().getId(), from, to);
        projects.forEach(project -> project.setSeason(season));
        if (!projects.isEmpty()) {
            projectRepository.saveAllAndFlush(projects);
        }
        return projects.size();
    }

    private Season getSeason(Long id) {
        return seasonRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.SEASON_NOT_FOUND, id)));
    }

    private SeasonDto toDto(Season season, LocalDate today) {
        return toDto(season, today, projectRepository.countBySeasonId(season.getId()));
    }

    private SeasonDto toDto(Season season, LocalDate today, long projectCount) {
        SeasonDto dto = seasonMapper.toDto(season);
        dto.setActive(season.isActiveOn(today));
        dto.setProjectCount((int) projectCount);
        return dto;
    }

    private static void validateDates(SeasonDto dto) {
        if (dto.getStartDate() != null && dto.getEndDate() != null && dto.getEndDate().isBefore(dto.getStartDate())) {
            throw new IllegalArgumentException(ErrorMessages.INVALID_DATE_RANGE);
        }
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(PARIS));
    }
}
