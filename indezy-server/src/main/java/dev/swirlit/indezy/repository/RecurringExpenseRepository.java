package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.RecurringExpense;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RecurringExpenseRepository extends JpaRepository<RecurringExpense, Long> {

    List<RecurringExpense> findByFreelanceIdOrderByActiveDescLabelAsc(Long freelanceId);

    List<RecurringExpense> findByFreelanceIdAndActiveTrue(Long freelanceId);
}
