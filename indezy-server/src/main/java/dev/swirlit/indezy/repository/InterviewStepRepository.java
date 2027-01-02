package dev.swirlit.indezy.repository;

import java.util.Optional;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.enums.StepStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

public interface InterviewStepRepository extends JpaRepository<InterviewStep, Long> {

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"project", "checklist"})
    List<InterviewStep> findByProjectId(Long projectId);

    /**
     * The planned steps starting between {@code from} and {@code to} whose reminder was not pushed yet, with what the
     * reminder names (the opportunity, its client, the freelancer): the schedule reads them outside any transaction.
     */
    @Query("SELECT s FROM InterviewStep s JOIN FETCH s.project p JOIN FETCH p.freelance LEFT JOIN FETCH p.client WHERE s.status = :status AND s.date >= :from " +
        "AND s.date < :to AND s.reminderPushedAt IS NULL")
    List<InterviewStep> findRemindersDue(@Param("status") StepStatus status, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** Claims a step's reminder, for one replica only: 1 when this one claimed it. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE InterviewStep s SET s.reminderPushedAt = :now WHERE s.id = :id AND s.reminderPushedAt IS NULL")
    int claimReminder(@Param("id") Long id, @Param("now") Instant now);

    @Query("SELECT DISTINCT s FROM InterviewStep s JOIN FETCH s.project LEFT JOIN FETCH s.checklist WHERE s.project.id = :projectId " +
        "ORDER BY CASE WHEN s.date IS NULL THEN 1 ELSE 0 END ASC, s.date ASC, " +
        "CASE WHEN s.position IS NULL THEN 1 ELSE 0 END ASC, s.position ASC, s.id ASC")
    List<InterviewStep> findByProjectIdOrderByDate(@Param("projectId") Long projectId);

    @Query("SELECT DISTINCT s FROM InterviewStep s JOIN FETCH s.project p LEFT JOIN FETCH s.checklist " +
        "WHERE p.freelance.id = :freelanceId AND s.date BETWEEN :startDate AND :endDate")
    List<InterviewStep> findByFreelanceIdAndDateBetween(@Param("freelanceId") Long freelanceId, @Param("startDate") LocalDateTime startDate, @Param("endDate") LocalDateTime endDate);

    @Query("SELECT DISTINCT s FROM InterviewStep s JOIN FETCH s.project p LEFT JOIN FETCH s.checklist " +
        "WHERE p.freelance.id = :freelanceId AND (:status IS NULL OR s.status = :status)")
    List<InterviewStep> findByFreelanceIdAndStatus(@Param("freelanceId") Long freelanceId, @Param("status") StepStatus status);

    @Query("SELECT s FROM InterviewStep s JOIN FETCH s.project p LEFT JOIN FETCH p.client WHERE p.freelance.id = :freelanceId AND s.date IS NOT NULL ORDER BY s.date ASC")
    List<InterviewStep> findDatedByFreelanceId(@Param("freelanceId") Long freelanceId);

    /** Owner workspace of the interviewstep, used by access checks without loading the entity graph. */
    @Query("SELECT s.project.freelance.id FROM InterviewStep s WHERE s.id = :id")
    Optional<Long> findOwnerFreelanceIdById(@Param("id") Long id);
}
