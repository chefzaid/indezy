package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.Expense;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface ExpenseRepository extends JpaRepository<Expense, Long> {

    List<Expense> findByFreelanceIdOrderBySpentOnDescIdDesc(Long freelanceId);

    List<Expense> findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(Long freelanceId, LocalDate from, LocalDate to);

    Optional<Expense> findByIdAndFreelanceId(Long id, Long freelanceId);

    boolean existsByFreelanceIdAndLabelAndNotes(Long freelanceId, String label, String notes);

    /** A mission's expenses of a period to rebill to its client and not rebilled yet, the earliest first. */
    @Query("SELECT e FROM Expense e WHERE e.projectId = :projectId AND e.rebillable = true AND e.invoiceId IS NULL " +
        "AND e.spentOn BETWEEN :from AND :to ORDER BY e.spentOn, e.id")
    List<Expense> findToRebill(@Param("projectId") Long projectId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** Frees the expenses a deleted draft rebilled, for the next invoice of their month. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Expense e SET e.invoiceId = NULL WHERE e.invoiceId = :invoiceId")
    int release(@Param("invoiceId") Long invoiceId);

    /** Detaches expenses from a project being deleted so tax/accounting expense records are preserved. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Expense e SET e.projectId = NULL WHERE e.projectId = :projectId")
    int clearProject(@Param("projectId") Long projectId);

    /** A workspace's mileage allowances priced from their distance, between two days, in the order they were driven. */
    @Query("SELECT e FROM Expense e WHERE e.freelanceId = :freelanceId AND e.category = dev.swirlit.indezy.model.enums.ExpenseCategory.MILEAGE " +
        "AND e.distanceKm IS NOT NULL AND e.spentOn BETWEEN :from AND :to ORDER BY e.spentOn, e.id")
    List<Expense> findDrivenBetween(@Param("freelanceId") Long freelanceId, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
