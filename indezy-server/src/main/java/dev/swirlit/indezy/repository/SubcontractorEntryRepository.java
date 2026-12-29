package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.SubcontractorEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface SubcontractorEntryRepository extends JpaRepository<SubcontractorEntry, Long> {

    List<SubcontractorEntry> findBySubcontractorIdInOrderByEntryMonthDescIdDesc(Collection<Long> subcontractorIds);

    List<SubcontractorEntry> findByFreelanceIdOrderByEntryMonthDescIdDesc(Long freelanceId);

    void deleteBySubcontractorProjectId(Long projectId);
}
