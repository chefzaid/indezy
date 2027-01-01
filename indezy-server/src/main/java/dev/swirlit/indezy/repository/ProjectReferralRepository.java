package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ProjectReferral;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ProjectReferralRepository extends JpaRepository<ProjectReferral, Long> {

    Optional<ProjectReferral> findByProjectId(Long projectId);

    List<ProjectReferral> findByProjectIdIn(Collection<Long> projectIds);

    @Query("SELECT r FROM ProjectReferral r, Project p WHERE r.projectId = p.id AND p.freelance.id = :freelanceId " +
        "AND LOWER(r.referrer) IN :referrers ORDER BY r.id ASC")
    List<ProjectReferral> findByFreelanceIdAndReferrerLowerIn(@Param("freelanceId") Long freelanceId,
                                                              @Param("referrers") Collection<String> referrers);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ProjectReferral r SET r.referrer = :placeholder, r.note = NULL " +
        "WHERE r.projectId IN (SELECT p.id FROM Project p WHERE p.freelance.id = :freelanceId) " +
        "AND LOWER(r.referrer) IN :referrers")
    int anonymizeReferrers(@Param("freelanceId") Long freelanceId, @Param("referrers") Collection<String> referrers,
                           @Param("placeholder") String placeholder);
}
