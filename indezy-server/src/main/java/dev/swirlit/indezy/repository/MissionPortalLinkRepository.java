package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.MissionPortalLink;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface MissionPortalLinkRepository extends JpaRepository<MissionPortalLink, Long> {

    List<MissionPortalLink> findByProjectIdAndFreelanceIdOrderByCreatedAtDescIdDesc(Long projectId, Long freelanceId);

    List<MissionPortalLink> findByFreelanceIdOrderByCreatedAtDescIdDesc(Long freelanceId);

    Optional<MissionPortalLink> findByIdAndProjectIdAndFreelanceId(Long id, Long projectId, Long freelanceId);

    Optional<MissionPortalLink> findByTokenHash(String tokenHash);

    @Modifying
    @Query("update MissionPortalLink l set l.openCount = l.openCount + 1, l.lastOpenedAt = :now where l.id = :id")
    int recordOpen(@Param("id") Long id, @Param("now") Instant now);

    void deleteByProjectId(Long projectId);
}
