package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ProjectSubcontractor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface ProjectSubcontractorRepository extends JpaRepository<ProjectSubcontractor, Long> {

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = "project")
    List<ProjectSubcontractor> findByProjectIdOrderByIdAsc(Long projectId);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = "project")
    List<ProjectSubcontractor> findByFreelanceIdOrderByProjectIdAscIdAsc(Long freelanceId);

    List<ProjectSubcontractor> findByContactIdOrderByIdAsc(Long contactId);

    List<ProjectSubcontractor> findByFreelanceIdAndPartnerNameIgnoreCaseOrderByIdAsc(Long freelanceId, String partnerName);

    void deleteByProjectId(Long projectId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ProjectSubcontractor s SET s.contactId = NULL WHERE s.contactId IN :contactIds")
    int clearContact(@Param("contactIds") Collection<Long> contactIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ProjectSubcontractor s SET s.partnerName = :placeholder, s.notes = NULL, s.contactId = NULL WHERE s.contactId IN :contactIds")
    int anonymizeContacts(@Param("contactIds") Collection<Long> contactIds, @Param("placeholder") String placeholder);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ProjectSubcontractor s SET s.partnerName = :placeholder, s.notes = NULL, s.contactId = NULL " +
        "WHERE s.freelanceId = :freelanceId AND LOWER(s.partnerName) IN :names")
    int anonymizeByPartnerNames(@Param("freelanceId") Long freelanceId, @Param("names") Collection<String> names,
                                @Param("placeholder") String placeholder);
}
