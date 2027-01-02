package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.CvProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface CvProfileRepository extends JpaRepository<CvProfile, Long> {

    List<CvProfile> findByFreelanceIdOrderByCreatedAtAscIdAsc(Long freelanceId);

    @Query("SELECT p FROM CvProfile p WHERE p.freelanceId = :freelanceId " +
        "ORDER BY COALESCE(p.displayOrder, 2147483647) ASC, p.createdAt ASC, p.id ASC")
    List<CvProfile> findByFreelanceIdOrdered(@Param("freelanceId") Long freelanceId);

    Optional<CvProfile> findByIdAndFreelanceId(Long id, Long freelanceId);

    @Query("SELECT p.id FROM CvProfile p WHERE p.freelanceId = :freelanceId AND p.id IN :ids")
    List<Long> findIdsByFreelanceIdAndIdIn(@Param("freelanceId") Long freelanceId, @Param("ids") java.util.Collection<Long> ids);

    Optional<CvProfile> findFirstByFreelanceIdAndDefaultProfileTrue(Long freelanceId);

    long countByFreelanceId(Long freelanceId);

    long countByFreelanceIdAndArchivedFalse(Long freelanceId);
}
