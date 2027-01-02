package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.SubcontractorEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface SubcontractorEntryRepository extends JpaRepository<SubcontractorEntry, Long> {

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = "subcontractor")
    List<SubcontractorEntry> findBySubcontractorIdInOrderByEntryMonthDescIdDesc(Collection<Long> subcontractorIds);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = "subcontractor")
    List<SubcontractorEntry> findByFreelanceIdOrderByEntryMonthDescIdDesc(Long freelanceId);

    void deleteBySubcontractorProjectId(Long projectId);

    @Modifying(flushAutomatically = true)
    @Query("update SubcontractorEntry e set e.expenseId = null where e.expenseId = :expenseId")
    void clearExpenseId(@Param("expenseId") Long expenseId);
}
