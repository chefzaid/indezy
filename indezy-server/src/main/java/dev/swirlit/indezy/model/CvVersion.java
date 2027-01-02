package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * A CV version (see docs/features.md#cv-profiles): the wording of a dossier tailored to one opportunity, kept and dated
 * with it, so its journal shows exactly what was sent. It holds only the wording (headline, summary, skills order, the
 * missions' and positions' texts, as JSON); the facts are the profile's, read when it is drawn.
 */
@Entity
@Table(name = "cv_versions", indexes = {
    @Index(name = "idx_cv_versions_project", columnList = "project_id"),
    @Index(name = "idx_cv_versions_project_created", columnList = "project_id, created_at"),
    @Index(name = "idx_cv_versions_freelance", columnList = "freelance_id"),
    @Index(name = "idx_cv_versions_freelance_created", columnList = "freelance_id, created_at")
})
@Getter
@Setter
public class CvVersion extends BaseEntity {

    public static final int LABEL_MAX = 80;

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "label", length = LABEL_MAX)
    private String label;

    @Enumerated(EnumType.STRING)
    @Column(name = "language", nullable = false, length = 2)
    private DocumentLanguage language = DocumentLanguage.FR;

    /** The wording kept, as the review's JSON. */
    @Column(name = "wording", nullable = false, columnDefinition = "TEXT")
    private String wording;

    /**
     * Which won mission and past position each numbered text of the wording was written for, by id, as JSON: the
     * missions are listed newest first, so a mission won since would otherwise take the texts of the ones after it.
     * None for a version kept before 2026-12-03, its texts read by their number.
     */
    @Column(name = "anchors", columnDefinition = "TEXT")
    private String anchors;

    /** The profile's facts the wording relied on when kept or last reviewed, as JSON, to flag the version to review. */
    @Column(name = "facts", columnDefinition = "TEXT")
    private String facts;
}
