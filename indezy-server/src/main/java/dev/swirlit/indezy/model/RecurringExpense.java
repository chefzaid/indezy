package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.ExpenseFrequency;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/** A workspace's recurring business subscription/expense template awaiting monthly user confirmation. */
@Entity
@Table(name = "recurring_expenses", indexes = {
    @Index(name = "idx_recurring_expenses_freelance", columnList = "freelance_id"),
    @Index(name = "idx_recurring_expenses_freelance_active", columnList = "freelance_id, active"),
    @Index(name = "idx_recurring_expenses_freelance_active_label", columnList = "freelance_id, active, label"),
    @Index(name = "idx_recurring_expenses_project", columnList = "project_id")
})
@Getter
@Setter
public class RecurringExpense extends BaseEntity {

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @NotBlank
    @Column(name = "label", nullable = false, length = 200)
    private String label;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 20)
    private ExpenseCategory category;

    @NotNull
    @DecimalMin("0.01")
    @Column(name = "amount_ttc", nullable = false, precision = 12, scale = 2)
    private BigDecimal amountTtc;

    @Column(name = "vat_rate", precision = 4, scale = 1)
    private BigDecimal vatRate;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "frequency", nullable = false, length = 20)
    private ExpenseFrequency frequency = ExpenseFrequency.MONTHLY;

    @Min(1)
    @Max(28)
    @Column(name = "day_of_month", nullable = false)
    private int dayOfMonth = 1;

    @Column(name = "project_id")
    private Long projectId;

    @Column(name = "rebillable", nullable = false)
    private boolean rebillable;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    /** Last {@code YYYY-MM} month for which an actual {@link Expense} was confirmed from this template. */
    @Column(name = "last_generated_month", length = 7)
    private String lastGeneratedMonth;
}
