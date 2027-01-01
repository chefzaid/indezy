package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.DossierLayout;
import jakarta.persistence.Index;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * A CV profile, or a CV version kept with an opportunity, shared through a link of its own for a few days (see
 * docs/features.md#cv-profiles): viewed and
 * downloaded without an account, as a PDF or a Word document, named or anonymized as chosen. Only the SHA-256 of the
 * link's token is kept; the freelancer can revoke the link, and each opening and download is counted.
 */
@Entity
@Table(name = "cv_shares", indexes = {
    @Index(name = "idx_cv_shares_freelance", columnList = "freelance_id"),
    @Index(name = "idx_cv_shares_freelance_created", columnList = "freelance_id, created_at"),
    @Index(name = "idx_cv_shares_freelance_recipient", columnList = "freelance_id, recipient"),
    @Index(name = "idx_cv_shares_user", columnList = "user_id"),
    @Index(name = "idx_cv_shares_profile", columnList = "profile_id"),
    @Index(name = "idx_cv_shares_version", columnList = "version_id")
})
@Getter
@Setter
public class CvShare extends BaseEntity {

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    /** Who shared it: whose profile the dossier is drawn from. */
    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** The CV profile shared, or none when the link shares a CV version. */
    @Column(name = "profile_id")
    private Long profileId;

    /** The CV version shared (see {@link CvVersion}), or none when the link shares a CV profile. */
    @Column(name = "version_id")
    private Long versionId;

    /** Who the link is for, as the freelancer names them (an ESN, a recruiter). */
    @Column(name = "recipient", nullable = false, length = 120)
    private String recipient;

    @Enumerated(EnumType.STRING)
    @Column(name = "layout", nullable = false, length = 12)
    private DossierLayout layout = DossierLayout.NAMED;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    // Counted by CvShareRepository alone: a save of the link never writes back an older count.
    @Column(name = "open_count", nullable = false, updatable = false)
    private int openCount;

    @Column(name = "download_count", nullable = false, updatable = false)
    private int downloadCount;

    @Column(name = "last_opened_at", updatable = false)
    private Instant lastOpenedAt;
}
