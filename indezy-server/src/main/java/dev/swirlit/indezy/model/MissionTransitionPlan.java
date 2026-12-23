package dev.swirlit.indezy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Intercontrat T-60 / T-30 transition checklist and scheduled availability flip for an ending WON mission. */
@Entity
@Table(name = "mission_transition_plans", indexes = {
    @Index(name = "idx_mission_transition_project", columnList = "project_id", unique = true),
    @Index(name = "idx_mission_transition_freelance", columnList = "freelance_id")
})
@Getter
@Setter
public class MissionTransitionPlan extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_id", nullable = false, unique = true)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Project project;

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @Column(name = "target_end_date")
    private LocalDate targetEndDate;

    @Column(name = "dismissed_at")
    private LocalDateTime dismissedAt;

    @Column(name = "scheduled_availability_flip_date")
    private LocalDate scheduledAvailabilityFlipDate;

    @Column(name = "step_renewal_done", nullable = false)
    private boolean stepRenewalDone;

    @Column(name = "step_mission_log_done", nullable = false)
    private boolean stepMissionLogDone;

    @Column(name = "step_outreach_done", nullable = false)
    private boolean stepOutreachDone;

    @Column(name = "step_availability_done", nullable = false)
    private boolean stepAvailabilityDone;

    @Column(name = "step_alerts_done", nullable = false)
    private boolean stepAlertsDone;
}
