package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.CvShare;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

import java.util.List;
import java.util.Optional;

public interface CvShareRepository extends JpaRepository<CvShare, Long> {

    List<CvShare> findByFreelanceIdOrderByCreatedAtDescIdDesc(Long freelanceId);

    Optional<CvShare> findByIdAndFreelanceId(Long id, Long freelanceId);

    Optional<CvShare> findByTokenHash(String tokenHash);

    void deleteByProfileId(Long profileId);

    /** Counts an opening in the database itself, so that two at once both count and neither fails on the row's version. */
    @Modifying
    @Query("UPDATE CvShare s SET s.openCount = s.openCount + 1, s.lastOpenedAt = :now WHERE s.id = :id")
    int opened(@Param("id") Long id, @Param("now") Instant now);

    /** Counts a download the same way. */
    @Modifying
    @Query("UPDATE CvShare s SET s.downloadCount = s.downloadCount + 1 WHERE s.id = :id")
    int downloaded(@Param("id") Long id);
}
