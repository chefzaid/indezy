package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.MissionLogEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface MissionLogEntryRepository extends JpaRepository<MissionLogEntry, Long> {

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"project", "impactTags"})
    List<MissionLogEntry> findByProjectIdOrderByWeekStartDescIdDesc(Long projectId);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"project", "impactTags"})
    List<MissionLogEntry> findByFreelanceIdOrderByWeekStartDescIdDesc(Long freelanceId);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"project", "impactTags"})
    @Query("SELECT e FROM MissionLogEntry e WHERE e.project.id = :projectId AND e.includeInCra = true " +
        "AND e.weekStart BETWEEN :from AND :to ORDER BY e.weekStart ASC, e.id ASC")
    List<MissionLogEntry> findForCraMonth(@Param("projectId") Long projectId,
                                          @Param("from") LocalDate from,
                                          @Param("to") LocalDate to);

    void deleteByProjectId(Long projectId);
}
