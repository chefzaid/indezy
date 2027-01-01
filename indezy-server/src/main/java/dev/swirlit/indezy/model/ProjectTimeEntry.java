package dev.swirlit.indezy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Private internal time entry on a fixed-price (FORFAIT) mission to compute real effective daily rate. */
@Entity
@Table(name = "project_time_entries", indexes = {
    @Index(name = "idx_project_time_entries_project_date", columnList = "project_id, worked_on"),
    @Index(name = "idx_project_time_entries_freelance", columnList = "freelance_id"),
    @Index(name = "idx_project_time_entries_freelance_worked", columnList = "freelance_id, worked_on")
})
@Getter
@Setter
public class ProjectTimeEntry extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Project project;

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @NotNull
    @Column(name = "worked_on", nullable = false)
    private LocalDate workedOn;

    @NotNull
    @DecimalMin("0.05")
    @DecimalMax("5.00")
    @Column(name = "days", nullable = false, precision = 5, scale = 2)
    private BigDecimal days;

    @Column(name = "note", length = 300)
    private String note;
}
