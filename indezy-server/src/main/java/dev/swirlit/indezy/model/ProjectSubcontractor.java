package dev.swirlit.indezy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.math.BigDecimal;

/** A subcontracting or co-contracting partner brought onto a mission ("Sous-traitance & Groupement"). */
@Entity
@Table(name = "project_subcontractors", indexes = {
    @Index(name = "idx_project_subcontractors_project", columnList = "project_id"),
    @Index(name = "idx_project_subcontractors_freelance", columnList = "freelance_id"),
    @Index(name = "idx_project_subcontractors_freelance_partner", columnList = "freelance_id, partner_name"),
    @Index(name = "idx_project_subcontractors_freelance_project", columnList = "freelance_id, project_id"),
    @Index(name = "idx_project_subcontractors_contact", columnList = "contact_id"),
    @Index(name = "idx_project_subcontractors_member", columnList = "network_member_id")
})
@Getter
@Setter
public class ProjectSubcontractor extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Project project;

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @Column(name = "contact_id")
    private Long contactId;

    @Column(name = "network_member_id")
    private Long networkMemberId;

    @NotBlank
    @Column(name = "partner_name", nullable = false, length = 160)
    private String partnerName;

    @Column(name = "daily_cost_ht", precision = 10, scale = 2)
    private BigDecimal dailyCostHt;

    @Column(name = "fixed_cost_ht", precision = 12, scale = 2)
    private BigDecimal fixedCostHt;

    @Column(name = "role", length = 160)
    private String role;

    @Column(name = "notes", length = 1000)
    private String notes;
}
