package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ProjectSubcontractor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface ProjectSubcontractorRepository extends JpaRepository<ProjectSubcontractor, Long> {

    List<ProjectSubcontractor> findByProjectIdOrderByIdAsc(Long projectId);

    List<ProjectSubcontractor> findByFreelanceIdOrderByProjectIdAscIdAsc(Long freelanceId);

    List<ProjectSubcontractor> findByContactIdOrderByIdAsc(Long contactId);

    void deleteByProjectId(Long projectId);

    @Modifying
    @Query("UPDATE ProjectSubcontractor s SET s.contactId = NULL WHERE s.contactId IN :contactIds")
    int clearContact(@Param("contactIds") Collection<Long> contactIds);

    @Modifying
    @Query("UPDATE ProjectSubcontractor s SET s.partnerName = :placeholder, s.notes = NULL, s.contactId = NULL WHERE s.contactId IN :contactIds")
    int anonymizeContacts(@Param("contactIds") Collection<Long> contactIds, @Param("placeholder") String placeholder);
}
