package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.WorkMode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

/**
 * A member's anonymous review of a client or an ESN on one of two tracks: {@link NetworkReviewTrack#MISSION}
 * (won mission) or {@link NetworkReviewTrack#INTERVIEW} (hiring process). Shown without its author once
 * {@link dev.swirlit.indezy.service.NetworkReviewFilter} or an administrator lets it through. One per member,
 * company (keyed by SIREN, else folded name) and track.
 */
@Entity
@Table(name = "network_reviews",
    indexes = {
        @Index(name = "idx_network_reviews_company", columnList = "company_key, status"),
        @Index(name = "idx_network_reviews_company_status_updated", columnList = "company_key, status, updated_at"),
        @Index(name = "idx_network_reviews_client", columnList = "client_id"),
        @Index(name = "idx_network_reviews_status_updated", columnList = "status, updated_at"),
        @Index(name = "idx_network_reviews_author_created", columnList = "author_id, created_at")
    },
    uniqueConstraints = @UniqueConstraint(name = "uk_network_reviews_author_company_track",
        columnNames = {"author_id", "company_key", "track"}))
@Getter
@Setter
public class NetworkReview extends BaseEntity {

    public static final int TEXT_MAX = 2000;
    public static final int SECTION_MAX = 1000;

    @Column(name = "author_id", nullable = false)
    private Long authorId;

    /** "siren:552100554", or "name:" and the name folded, without a SIREN. */
    @Column(name = "company_key", nullable = false, length = 140)
    private String companyKey;

    @Column(name = "company_name", nullable = false, length = 255)
    private String companyName;

    /** The author's own client the review was written from. */
    @Column(name = "client_id")
    private Long clientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 10)
    private NetworkReviewKind kind;

    @Enumerated(EnumType.STRING)
    @Column(name = "track", nullable = false, length = 12)
    private NetworkReviewTrack track = NetworkReviewTrack.MISSION;

    /** How promptly it paid, 1 to 5 (required on MISSION track, null on INTERVIEW track). */
    @Column(name = "payment_rating")
    private Integer paymentRating;

    /** Hiring process quality (MISSION) or process speed (INTERVIEW), 1 to 5. */
    @Column(name = "process_rating", nullable = false)
    private Integer processRating;

    /** Rate & scope honesty (MISSION) or rate transparency (INTERVIEW), 1 to 5. */
    @Column(name = "rate_rating", nullable = false)
    private Integer rateRating;

    /** Whether the freelancer would work with this company again (MISSION track). */
    @Column(name = "would_work_again")
    private Boolean wouldWorkAgain;

    // End-Client specific optional ratings (1–5, MISSION track)
    @Column(name = "engineering_culture_rating")
    private Integer engineeringCultureRating;

    @Column(name = "tech_stack_autonomy_rating")
    private Integer techStackAutonomyRating;

    @Column(name = "remote_reality_rating")
    private Integer remoteRealityRating;

    @Column(name = "renewal_friendliness_rating")
    private Integer renewalFriendlinessRating;

    // ESN specific optional ratings (1–5, MISSION track)
    @Column(name = "margin_transparency_rating")
    private Integer marginTransparencyRating;

    @Column(name = "admin_smoothness_rating")
    private Integer adminSmoothnessRating;

    @Column(name = "account_manager_rating")
    private Integer accountManagerRating;

    @Column(name = "contract_fairness_rating")
    private Integer contractFairnessRating;

    // Interview track dedicated ratings (1–5) and comma-separated ReviewProcessTag values
    @Column(name = "communication_rating")
    private Integer communicationRating;

    @Column(name = "technical_relevance_rating")
    private Integer technicalRelevanceRating;

    @Column(name = "process_tags", length = 240)
    private String processTags;

    @Column(name = "text", nullable = false, length = TEXT_MAX)
    private String text;

    @Column(name = "pros", length = SECTION_MAX)
    private String pros;

    @Column(name = "cons", length = SECTION_MAX)
    private String cons;

    @Column(name = "advice", length = SECTION_MAX)
    private String advice;

    @Column(name = "mission_year")
    private Integer missionYear;

    @Column(name = "mission_quarter")
    private Integer missionQuarter;

    @Enumerated(EnumType.STRING)
    @Column(name = "pricing_kind", length = 12)
    private OfferPricingKind pricingKind;

    @Enumerated(EnumType.STRING)
    @Column(name = "work_mode", length = 16)
    private WorkMode workMode;

    /** Optional anonymous TJM bracket (e.g. "550-650"), aggregated only once >= 5 freelancers report one. */
    @Column(name = "tjm_bracket", length = 24)
    private String tjmBracket;

    /** Auto-derived: true when the author had >= 1 validated CRA or paid invoice with this client/SIREN. */
    @Column(name = "verified_billing", nullable = false)
    private boolean verifiedBilling;

    /** Auto-derived: true when the author's NetworkMember SIRET is verified via INSEE. */
    @Column(name = "verified_siret", nullable = false)
    private boolean verifiedSiret;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 12)
    private NetworkReviewStatus status;

    /** Why the filter held it, comma-separated ({@code PHONE,CONTACT_NAME}); none when it went out. */
    @Column(name = "held_reasons", length = 120)
    private String heldReasons;
}
