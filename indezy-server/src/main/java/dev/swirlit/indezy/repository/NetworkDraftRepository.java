package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.NetworkDraft;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface NetworkDraftRepository extends JpaRepository<NetworkDraft, Long> {

    List<NetworkDraft> findByAuthorIdOrderByCreatedAtDescIdDesc(Long authorId);

    Optional<NetworkDraft> findByIdAndAuthorId(Long id, Long authorId);

    long countByAuthorId(Long authorId);

    /** The scheduled drafts ready to publish now (not waiting for retry backoff), earliest first. */
    @Query("SELECT d FROM NetworkDraft d WHERE d.scheduledAt IS NOT NULL AND d.scheduledAt <= :now " +
        "AND (d.nextAttemptAt IS NULL OR d.nextAttemptAt <= :now) " +
        "ORDER BY COALESCE(d.nextAttemptAt, d.scheduledAt) ASC, d.id ASC")
    List<NetworkDraft> findDue(@Param("now") Instant now, Pageable page);
}
