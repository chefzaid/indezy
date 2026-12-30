package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;

import java.util.List;
import java.util.Optional;

public interface InvoiceRepository extends JpaRepository<Invoice, Long> {

    List<Invoice> findByFreelanceIdOrderByCreatedAtDesc(Long freelanceId);

    /** The workspace's latest invoice, read alone (a preview draws it, not the whole list). */
    Optional<Invoice> findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(Long freelanceId);

    List<Invoice> findByFreelanceIdAndStatus(Long freelanceId, InvoiceStatus status);

    Optional<Invoice> findByIdAndFreelanceId(Long id, Long freelanceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Invoice i WHERE i.id = :id AND i.freelanceId = :freelanceId")
    Optional<Invoice> lockByIdAndFreelanceId(@Param("id") Long id, @Param("freelanceId") Long freelanceId);

    Optional<Invoice> findFirstByActivityReportId(Long activityReportId);

    Optional<Invoice> findFirstByActivityReportIdAndStatusNot(Long activityReportId, InvoiceStatus status);

    List<Invoice> findByActivityReportIdInAndStatusNot(java.util.Collection<Long> activityReportIds, InvoiceStatus status);

    boolean existsByActivityReportIdAndStatusNot(Long activityReportId, InvoiceStatus status);

    boolean existsByClientId(Long clientId);

    @Query("SELECT DISTINCT i.clientId FROM Invoice i WHERE i.clientId IN :clientIds")
    List<Long> findClientIdsWithInvoices(@Param("clientIds") java.util.Collection<Long> clientIds);

    boolean existsByProjectId(Long projectId);

    boolean existsBySellerLogoId(Long logoId);

    boolean existsBySellerLetterheadId(Long letterheadId);

    boolean existsBySellerFontFileId(Long fontFileId);

    List<Invoice> findByProjectId(Long projectId);

    List<Invoice> findByCreditedInvoiceIdAndNumberIsNotNull(Long creditedInvoiceId);

    List<Invoice> findByCreditedInvoiceIdInAndNumberIsNotNull(java.util.Collection<Long> creditedInvoiceIds);

    /** The invoices billing a quote: its deposit and its final invoice. */
    List<Invoice> findByQuoteId(Long quoteId);

    List<Invoice> findByFreelanceIdAndQuoteIdIsNotNull(Long freelanceId);

    List<Invoice> findByFreelanceIdAndStatusAndDueDateBeforeOrderByDueDateAsc(Long freelanceId, InvoiceStatus status, LocalDate before);

    /** The date of the workspace's latest issued invoice. */
    @Query("SELECT MAX(i.issueDate) FROM Invoice i WHERE i.freelanceId = :freelanceId AND i.issueDate IS NOT NULL")
    Optional<LocalDate> findLatestIssueDate(@Param("freelanceId") Long freelanceId);

    /** Whether the workspace has at least one paid invoice linked to {@code clientId} (direct or via a mission). */
    @Query("SELECT CASE WHEN COUNT(i) > 0 THEN true ELSE false END FROM Invoice i " +
        "WHERE i.freelanceId = :freelanceId AND i.status = dev.swirlit.indezy.model.enums.InvoiceStatus.PAID " +
        "AND (i.clientId = :clientId OR i.projectId IN " +
        "(SELECT p.id FROM Project p WHERE p.freelance.id = :freelanceId AND (p.client.id = :clientId OR p.middleman.id = :clientId)))")
    boolean existsPaidWithClient(@Param("freelanceId") Long freelanceId, @Param("clientId") Long clientId);

    /** Direct client IDs and project IDs from all PAID invoices of a workspace, for batching review nudges. */
    @Query("SELECT i.clientId, i.projectId FROM Invoice i " +
        "WHERE i.freelanceId = :freelanceId AND i.status = dev.swirlit.indezy.model.enums.InvoiceStatus.PAID")
    List<Object[]> findPaidClientAndProjectIds(@Param("freelanceId") Long freelanceId);
}
