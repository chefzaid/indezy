package dev.swirlit.indezy.model;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * One weekly entry in a mission's accomplishment log ("Journal de mission"), optionally printed on the
 * monthly CRA PDF and synthesized into renewal or CV impact bullets.
 */
@Entity
@Table(name = "mission_log_entries", indexes = {
    @Index(name = "idx_mission_log_project_week", columnList = "project_id, week_start"),
    @Index(name = "idx_mission_log_freelance", columnList = "freelance_id"),
    @Index(name = "idx_mission_log_entries_freelance_week", columnList = "freelance_id, week_start"),
    @Index(name = "idx_mission_log_project_cra_week", columnList = "project_id, include_in_cra, week_start")
})
@Getter
@Setter
public class MissionLogEntry extends BaseEntity {

    public static final int SUMMARY_MAX = 2_000;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Project project;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "freelance_id", nullable = false)
    private Freelance freelance;

    @NotNull
    @Column(name = "week_start", nullable = false)
    private LocalDate weekStart;

    @NotBlank
    @Size(max = SUMMARY_MAX)
    @Column(name = "summary", nullable = false, columnDefinition = "TEXT")
    private String summary;

    @ElementCollection
    @CollectionTable(name = "mission_log_entry_tags", joinColumns = @JoinColumn(name = "entry_id"),
        indexes = @Index(name = "idx_mission_log_entry_tags_entry", columnList = "entry_id"))
    @Column(name = "tag", length = 60)
    @org.hibernate.annotations.BatchSize(size = 50)
    private List<String> impactTags = new ArrayList<>();

    @Column(name = "include_in_cra", nullable = false)
    private boolean includeInCra = true;

    public List<String> getImpactTags() {
        return impactTags != null ? new ArrayList<>(impactTags) : new ArrayList<>();
    }

    public void setImpactTags(List<String> impactTags) {
        this.impactTags = impactTags != null ? new ArrayList<>(impactTags) : new ArrayList<>();
    }
}
