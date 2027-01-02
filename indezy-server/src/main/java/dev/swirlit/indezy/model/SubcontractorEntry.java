package dev.swirlit.indezy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.math.BigDecimal;
import java.time.LocalDate;

/** One monthly cost/delivery entry for a mission subcontractor, optionally linked to an Expense (FEES). */
@Entity
@Table(name = "subcontractor_entries", indexes = {
    @Index(name = "idx_subcontractor_entries_sub", columnList = "subcontractor_id"),
    @Index(name = "idx_subcontractor_entries_sub_month", columnList = "subcontractor_id, entry_month"),
    @Index(name = "idx_subcontractor_entries_freelance", columnList = "freelance_id"),
    @Index(name = "idx_subcontractor_entries_freelance_month", columnList = "freelance_id, entry_month"),
    @Index(name = "idx_subcontractor_entries_expense", columnList = "expense_id")
})
@Getter
@Setter
public class SubcontractorEntry extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "subcontractor_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private ProjectSubcontractor subcontractor;

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @NotBlank
    @Column(name = "entry_month", nullable = false, length = 7)
    private String entryMonth;

    @Column(name = "days", precision = 6, scale = 2)
    private BigDecimal days;

    @NotNull
    @DecimalMin("0.01")
    @Column(name = "cost_ht", nullable = false, precision = 12, scale = 2)
    private BigDecimal costHt;

    @Column(name = "supplier_invoice_ref", length = 100)
    private String supplierInvoiceRef;

    @Column(name = "paid_on")
    private LocalDate paidOn;

    @Column(name = "expense_id")
    private Long expenseId;
}
