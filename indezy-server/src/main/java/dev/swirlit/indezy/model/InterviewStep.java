package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.StepStatus;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.BatchSize;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "interview_steps", indexes = {
    @Index(name = "idx_interview_steps_project", columnList = "project_id"),
    // The push reminders read every workspace's planned steps starting soon, every 5 minutes.
    @Index(name = "idx_interview_steps_status_date", columnList = "status, date"),
    @Index(name = "idx_interview_steps_status_reminded_date", columnList = "status, reminder_pushed_at, date"),
    @Index(name = "idx_interview_steps_date", columnList = "date"),
    @Index(name = "idx_interview_steps_project_date_pos", columnList = "project_id, date, position")
})
@Getter
@Setter
public class InterviewStep extends BaseEntity {

    @NotBlank
    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "date")
    private LocalDateTime date;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private StepStatus status;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    /** Explicit ordering among steps of the same opportunity (especially undated ones). */
    @Column(name = "position")
    private Integer position;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_id", nullable = false)
    private Project project;

    /** What to prepare before the step, in the order the freelancer listed it. */
    @ElementCollection
    @CollectionTable(name = "interview_step_checklist", joinColumns = @JoinColumn(name = "step_id"),
        indexes = @jakarta.persistence.Index(name = "idx_interview_step_checklist_step", columnList = "step_id"))
    @OrderColumn(name = "position")
    @BatchSize(size = 50)
    private List<StepChecklistItem> checklist = new ArrayList<>();

    // Helper methods
    public boolean isCompleted() {
        return StepStatus.VALIDATED.equals(status);
    }

    public boolean isFailed() {
        return StepStatus.FAILED.equals(status);
    }

    /** When the browsers were told it starts within the hour; null until then. */
    @Column(name = "reminder_pushed_at")
    private Instant reminderPushedAt;
}
