package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.RecurringExpense;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface RecurringExpenseRepository extends JpaRepository<RecurringExpense, Long> {

    List<RecurringExpense> findByFreelanceIdOrderByActiveDescLabelAsc(Long freelanceId);

    List<RecurringExpense> findByFreelanceIdAndActiveTrue(Long freelanceId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RecurringExpense r SET r.projectId = NULL WHERE r.projectId = :projectId")
    int clearProject(@Param("projectId") Long projectId);
}
