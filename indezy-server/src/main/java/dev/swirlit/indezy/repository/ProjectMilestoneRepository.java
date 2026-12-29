package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ProjectMilestone;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ProjectMilestoneRepository extends JpaRepository<ProjectMilestone, Long> {

    List<ProjectMilestone> findByProjectIdOrderBySortOrderAscIdAsc(Long projectId);

    List<ProjectMilestone> findByFreelanceIdOrderByProjectIdAscSortOrderAscIdAsc(Long freelanceId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ProjectMilestone m SET m.invoiceId = NULL, m.status = dev.swirlit.indezy.model.enums.MilestoneStatus.READY " +
        "WHERE m.invoiceId = :invoiceId")
    int releaseInvoice(@Param("invoiceId") Long invoiceId);

    void deleteByProjectId(Long projectId);
}
