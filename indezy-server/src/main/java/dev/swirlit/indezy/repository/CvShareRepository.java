package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.CvShare;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CvShareRepository extends JpaRepository<CvShare, Long> {

    List<CvShare> findByFreelanceIdOrderByCreatedAtDescIdDesc(Long freelanceId);

    Optional<CvShare> findByIdAndFreelanceId(Long id, Long freelanceId);

    Optional<CvShare> findByTokenHash(String tokenHash);

    @Query("SELECT s FROM CvShare s WHERE s.freelanceId = :freelanceId AND LOWER(s.recipient) IN :recipients ORDER BY s.createdAt DESC, s.id DESC")
    List<CvShare> findByFreelanceIdAndRecipientLowerIn(@Param("freelanceId") Long freelanceId,
                                                       @Param("recipients") Collection<String> recipients);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE CvShare s SET s.recipient = :placeholder WHERE s.freelanceId = :freelanceId AND LOWER(s.recipient) IN :recipients")
    int anonymizeRecipients(@Param("freelanceId") Long freelanceId,
                            @Param("recipients") Collection<String> recipients,
                            @Param("placeholder") String placeholder);

    void deleteByProfileId(Long profileId);

    void deleteByVersionId(Long versionId);

    /** The links of an opportunity's CV versions, when it is deleted with them. */
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM CvShare s WHERE s.versionId IN (SELECT v.id FROM CvVersion v WHERE v.projectId = :projectId)")
    int deleteByVersionsOfProject(@Param("projectId") Long projectId);

    /** Counts an opening in the database itself, so that two at once both count and neither fails on the row's version. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE CvShare s SET s.openCount = s.openCount + 1, s.lastOpenedAt = :now WHERE s.id = :id")
    int opened(@Param("id") Long id, @Param("now") Instant now);

    /** Counts a download the same way. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE CvShare s SET s.downloadCount = s.downloadCount + 1 WHERE s.id = :id")
    int downloaded(@Param("id") Long id);
}
