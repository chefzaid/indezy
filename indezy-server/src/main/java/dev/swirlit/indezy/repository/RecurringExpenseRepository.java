package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.RecurringExpense;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface RecurringExpenseRepository extends JpaRepository<RecurringExpense, Long> {

    List<RecurringExpense> findByFreelanceIdOrderByActiveDescLabelAsc(Long freelanceId);

    List<RecurringExpense> findByFreelanceIdAndActiveTrue(Long freelanceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RecurringExpense r WHERE r.id = :id AND r.freelanceId = :freelanceId")
    Optional<RecurringExpense> lockByIdAndFreelanceId(@Param("id") Long id, @Param("freelanceId") Long freelanceId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RecurringExpense r SET r.projectId = NULL WHERE r.projectId = :projectId")
    int clearProject(@Param("projectId") Long projectId);
}
