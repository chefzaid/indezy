package dev.swirlit.indezy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * A freelancer's private, user-initiated external benchmark snapshot (e.g. captured from Glassdoor via the Indezy
 * browser extension or entered manually) attached to one of their workspace's clients. Strictly separated from
 * community Indezy freelancer reviews and included in GDPR export and account purge.
 */
@Entity
@Table(name = "external_company_snapshots",
    indexes = {
        @Index(name = "idx_ext_snapshots_freelance", columnList = "freelance_id"),
        @Index(name = "idx_ext_snapshots_client", columnList = "client_id"),
        @Index(name = "idx_ext_snapshots_freelance_client_captured", columnList = "freelance_id, client_id, captured_at"),
        @Index(name = "idx_ext_snapshots_freelance_captured", columnList = "freelance_id, captured_at")
    },
    uniqueConstraints = @UniqueConstraint(name = "uk_ext_snapshots_freelance_client_source",
        columnNames = {"freelance_id", "client_id", "source"}))
@Getter
@Setter
public class ExternalCompanySnapshot extends BaseEntity {

    public static final int URL_MAX = 500;
    public static final int NOTES_MAX = 500;

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @Column(name = "client_id", nullable = false)
    private Long clientId;

    /** Source identifier (e.g. GLASSDOOR). */
    @Column(name = "source", nullable = false, length = 32)
    private String source = "GLASSDOOR";

    @Column(name = "overall_rating", precision = 3, scale = 1, nullable = false)
    private BigDecimal overallRating;

    @Column(name = "culture_rating", precision = 3, scale = 1)
    private BigDecimal cultureRating;

    @Column(name = "work_life_rating", precision = 3, scale = 1)
    private BigDecimal workLifeRating;

    @Column(name = "management_rating", precision = 3, scale = 1)
    private BigDecimal managementRating;

    @Column(name = "compensation_rating", precision = 3, scale = 1)
    private BigDecimal compensationRating;

    @Column(name = "recommend_percent")
    private Integer recommendPercent;

    @Column(name = "ceo_approval_percent")
    private Integer ceoApprovalPercent;

    @Column(name = "review_count")
    private Integer reviewCount;

    @Column(name = "source_url", length = URL_MAX)
    private String sourceUrl;

    @Column(name = "captured_at", nullable = false)
    private LocalDateTime capturedAt;

    @Column(name = "notes", length = NOTES_MAX)
    private String notes;
}
