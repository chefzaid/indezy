package dev.swirlit.indezy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

/** One member's "helpful" vote on a published company/ESN review. */
@Entity
@Table(name = "network_review_votes",
    indexes = {
        @Index(name = "idx_network_review_votes_review", columnList = "review_id"),
        @Index(name = "idx_network_review_votes_user", columnList = "user_id")
    },
    uniqueConstraints = @UniqueConstraint(name = "uk_network_review_votes_review_user", columnNames = {"review_id", "user_id"}))
@Getter
@Setter
public class NetworkReviewVote extends BaseEntity {

    @Column(name = "review_id", nullable = false)
    private Long reviewId;

    @Column(name = "user_id", nullable = false)
    private Long userId;
}
