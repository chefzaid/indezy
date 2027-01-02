package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ActivityReport;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ActivityReportRepository extends JpaRepository<ActivityReport, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ActivityReport r where r.id = :id")
    Optional<ActivityReport> findByIdForUpdate(@Param("id") Long id);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"project", "project.client", "days"})
    Optional<ActivityReport> findByProjectIdAndReportYearAndReportMonth(Long projectId, int reportYear, int reportMonth);

    /** A project's reports, latest month first. */
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"project", "project.client", "days"})
    List<ActivityReport> findByProjectIdOrderByReportYearDescReportMonthDesc(Long projectId);

    /** Every report of a workspace, for the account data export. */
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"project", "project.client", "days"})
    List<ActivityReport> findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(Long freelanceId);

    /** Activity reports in a workspace validated by a person matching a contact's full name (for GDPR access export). */
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"project"})
    List<ActivityReport> findByProjectFreelanceIdAndValidatorNameIgnoreCaseOrderByReportYearDescReportMonthDesc(
        Long freelanceId, String validatorName);

    /** Scrubs plaintext validator name and decision comments on activity reports when a validator contact is erased/anonymized. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ActivityReport r SET r.validatorName = :placeholder, r.decisionComment = NULL " +
        "WHERE r.project.id IN (SELECT p.id FROM Project p WHERE p.freelance.id = :freelanceId) " +
        "AND LOWER(r.validatorName) IN :names")
    int anonymizeValidatorNames(@Param("freelanceId") Long freelanceId, @Param("names") Collection<String> names,
                                @Param("placeholder") String placeholder);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"project", "project.client", "project.freelance"})
    Optional<ActivityReport> findByValidationTokenHash(String validationTokenHash);

    /** Removes a project's reports, with their days, before the project itself is deleted. */
    void deleteByProjectId(Long projectId);

    /** Whether the workspace has at least one validated CRA on a mission linked to {@code clientId} (client or ESN). */
    @Query("SELECT CASE WHEN COUNT(r) > 0 THEN true ELSE false END FROM ActivityReport r " +
        "WHERE r.project.freelance.id = :freelanceId " +
        "AND r.status = dev.swirlit.indezy.model.enums.ActivityReportStatus.VALIDATED " +
        "AND (r.project.client.id = :clientId OR r.project.middleman.id = :clientId)")
    boolean existsValidatedWithClient(@Param("freelanceId") Long freelanceId, @Param("clientId") Long clientId);
}
