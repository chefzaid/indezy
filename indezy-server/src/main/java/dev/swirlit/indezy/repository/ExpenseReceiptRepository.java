package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ExpenseReceipt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ExpenseReceiptRepository extends JpaRepository<ExpenseReceipt, Long> {

    /** A receipt without its content. */
    interface Summary {
        Long getId();

        Long getExpenseId();

        String getFileName();

        String getContentType();

        long getSizeBytes();
    }

    @Query("SELECT r.id AS id, r.expenseId AS expenseId, r.fileName AS fileName, r.contentType AS contentType, " +
        "r.sizeBytes AS sizeBytes FROM ExpenseReceipt r WHERE r.expenseId IN :expenseIds")
    List<Summary> findSummariesByExpenseIdIn(@Param("expenseIds") Collection<Long> expenseIds);

    @Query("SELECT r.id AS id, r.expenseId AS expenseId, r.fileName AS fileName, r.contentType AS contentType, " +
        "r.sizeBytes AS sizeBytes FROM ExpenseReceipt r WHERE r.id = :id AND r.freelanceId = :freelanceId")
    Optional<Summary> findSummary(@Param("id") Long id, @Param("freelanceId") Long freelanceId);

    Optional<ExpenseReceipt> findByIdAndFreelanceId(Long id, Long freelanceId);

    /** The receipts of these expenses, with their content. */
    List<ExpenseReceipt> findByExpenseIdIn(Collection<Long> expenseIds);

    long countByFreelanceIdAndExpenseIdIsNull(Long freelanceId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ExpenseReceipt r WHERE r.expenseId = :expenseId AND r.id <> :kept")
    int deleteOthersOf(@Param("expenseId") Long expenseId, @Param("kept") Long kept);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ExpenseReceipt r WHERE r.expenseId = :expenseId")
    int deleteOfExpense(@Param("expenseId") Long expenseId);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE ExpenseReceipt r SET r.expenseId = :expenseId WHERE r.id = :id " +
        "AND (r.expenseId IS NULL OR r.expenseId = :expenseId)")
    int attach(@Param("id") Long id, @Param("expenseId") Long expenseId);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE ExpenseReceipt r SET r.expenseId = :expenseId WHERE r.id = :id " +
        "AND r.freelanceId = :freelanceId AND r.expenseId IS NULL")
    int attachIfOwnedAndFree(@Param("id") Long id, @Param("freelanceId") Long freelanceId,
                             @Param("expenseId") Long expenseId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ExpenseReceipt r WHERE r.expenseId IS NULL AND r.createdAt < :before " +
        "AND NOT EXISTS (SELECT 1 FROM ForwardedExpenseDraft d WHERE d.receiptId = r.id " +
        "AND d.status = dev.swirlit.indezy.model.ForwardedExpenseDraft$Status.PENDING_REVIEW)")
    int deleteUnattachedBefore(@Param("before") LocalDateTime before);

    @Query("SELECT COALESCE(SUM(r.sizeBytes), 0) FROM ExpenseReceipt r WHERE r.freelanceId = :freelanceId")
    long sumSizeBytesByFreelanceId(@Param("freelanceId") Long freelanceId);
}
