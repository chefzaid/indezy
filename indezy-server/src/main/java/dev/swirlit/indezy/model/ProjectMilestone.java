package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.MilestoneStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

/** One payment milestone of a fixed-price (FORFAIT) mission, linkable to a drafted or issued invoice. */
@Entity
@Table(name = "project_milestones", indexes = {
    @Index(name = "idx_project_milestones_project", columnList = "project_id"),
    @Index(name = "idx_project_milestones_project_sort", columnList = "project_id, sort_order"),
    @Index(name = "idx_project_milestones_freelance", columnList = "freelance_id"),
    @Index(name = "idx_project_milestones_freelance_project_sort", columnList = "freelance_id, project_id, sort_order"),
    @Index(name = "idx_project_milestones_invoice", columnList = "invoice_id")
})
@Getter
@Setter
public class ProjectMilestone extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Project project;

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @NotBlank
    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Column(name = "percentage", precision = 5, scale = 2)
    private BigDecimal percentage;

    @NotNull
    @DecimalMin("0.01")
    @Column(name = "amount_ht", nullable = false, precision = 12, scale = 2)
    private BigDecimal amountHt;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private MilestoneStatus status = MilestoneStatus.PLANNED;

    @Column(name = "invoice_id")
    private Long invoiceId;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;
}
