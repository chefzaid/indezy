package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ProjectMilestone;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ProjectMilestoneRepository extends JpaRepository<ProjectMilestone, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM ProjectMilestone m WHERE m.id = :id AND m.project.id = :projectId AND m.freelanceId = :freelanceId")
    Optional<ProjectMilestone> lockByIdAndProjectIdAndFreelanceId(@Param("id") Long id, @Param("projectId") Long projectId,
                                                                  @Param("freelanceId") Long freelanceId);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = "project")
    List<ProjectMilestone> findByProjectIdOrderBySortOrderAscIdAsc(Long projectId);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = "project")
    List<ProjectMilestone> findByFreelanceIdOrderByProjectIdAscSortOrderAscIdAsc(Long freelanceId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ProjectMilestone m SET m.invoiceId = NULL, m.status = dev.swirlit.indezy.model.enums.MilestoneStatus.READY " +
        "WHERE m.invoiceId = :invoiceId")
    int releaseInvoice(@Param("invoiceId") Long invoiceId);

    void deleteByProjectId(Long projectId);
}
