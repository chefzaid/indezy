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
    @Index(name = "idx_cv_versions_freelance", columnList = "freelance_id")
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
}
