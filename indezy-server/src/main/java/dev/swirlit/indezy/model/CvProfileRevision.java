package dev.swirlit.indezy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * A CV profile as it was before a change (see docs/features.md#cv-profiles): an edit, a translation written over its
 * twin, or a restore; its settings kept as JSON, to look back at, compare with the profile now, and restore.
 */
@Entity
@Table(name = "cv_profile_revisions", indexes = {
    @Index(name = "idx_cv_profile_revisions_profile", columnList = "profile_id"),
    @Index(name = "idx_cv_profile_revisions_profile_created", columnList = "profile_id, created_at"),
    @Index(name = "idx_cv_profile_revisions_freelance", columnList = "freelance_id"),
    @Index(name = "idx_cv_profile_revisions_freelance_created", columnList = "freelance_id, created_at")
})
@Getter
@Setter
public class CvProfileRevision extends BaseEntity {

    /** What replaced the profile as it was, or, for {@code EXPORT}, the download that sent it as it was. */
    public enum Kind { EDIT, TRANSLATION, RESTORE, EXPORT }

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @Column(name = "profile_id", nullable = false)
    private Long profileId;

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 12)
    private Kind kind;

    /** The profile's settings as they were, as its details' JSON. */
    @Column(name = "details", nullable = false, columnDefinition = "TEXT")
    private String details;
}
