package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.AutopilotDraft;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AutopilotDraftRepository extends JpaRepository<AutopilotDraft, Long> {

    /** The workspace's drafts written since {@code since}, newest first. */
    List<AutopilotDraft> findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(Long freelanceId, LocalDateTime since);

    List<AutopilotDraft> findByContactIdOrderByCreatedAtDesc(Long contactId);

    boolean existsByFreelanceIdAndContactIdAndCreatedAtAfter(Long freelanceId, Long contactId, LocalDateTime since);

    Optional<AutopilotDraft> findByIdAndFreelanceId(Long id, Long freelanceId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM AutopilotDraft d WHERE d.contactId IN :contactIds")
    int deleteByContactIdIn(@Param("contactIds") Collection<Long> contactIds);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM AutopilotDraft d WHERE d.projectId = :projectId")
    int deleteByProjectId(@Param("projectId") Long projectId);

    /** Claims a draft atomically before sending so concurrent double-clicks cannot send it twice: 1 when claimed. */
    @Modifying(flushAutomatically = true)
    @Transactional
    @Query("UPDATE AutopilotDraft d SET d.subject = :subject, d.body = :body, d.sentAt = :sentAt " +
        "WHERE d.id = :id AND d.freelanceId = :freelanceId AND d.sentAt IS NULL")
    int claimDraftSend(@Param("id") Long id, @Param("freelanceId") Long freelanceId,
                       @Param("subject") String subject, @Param("body") String body,
                       @Param("sentAt") java.time.Instant sentAt);

    /** Releases a draft send claim if email dispatch failed before delivery so the user can retry. */
    @Modifying(flushAutomatically = true)
    @Transactional
    @Query("UPDATE AutopilotDraft d SET d.sentAt = NULL WHERE d.id = :id AND d.freelanceId = :freelanceId")
    int releaseDraftSend(@Param("id") Long id, @Param("freelanceId") Long freelanceId);

    /** The drafts older than {@code before}, gone. */
    @Modifying(flushAutomatically = true)
    @Transactional
    @Query("DELETE FROM AutopilotDraft d WHERE d.createdAt < :before")
    int deleteOlderThan(@Param("before") LocalDateTime before);
}
