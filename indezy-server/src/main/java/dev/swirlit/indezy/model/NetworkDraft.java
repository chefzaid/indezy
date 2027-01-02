package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.NetworkPostKind;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** A post its author keeps to publish later: by hand, or at the time they set. */
@Entity
@Table(name = "network_drafts", indexes = {
    @Index(name = "idx_network_drafts_author", columnList = "author_id"),
    @Index(name = "idx_network_drafts_author_created", columnList = "author_id, created_at"),
    // The scheduled ones due, read every minute.
    @Index(name = "idx_network_drafts_scheduled", columnList = "scheduled_at"),
    @Index(name = "idx_network_drafts_scheduled_next", columnList = "scheduled_at, next_attempt_at")
})
@Getter
@Setter
public class NetworkDraft extends BaseEntity {

    @Column(name = "author_id", nullable = false)
    private Long authorId;

    @Column(name = "text", nullable = false, length = NetworkPost.TEXT_MAX)
    private String text;

    /** What the drafted post is; null reads as a plain POST. */
    @Enumerated(EnumType.STRING)
    @Column(name = "kind", length = 20)
    private NetworkPostKind kind;

    /** Structured details for a drafted MISSION or AVAILABLE post. */
    @Embedded
    private NetworkPostDetails details;

    /** Poll choices, one per line, for a drafted POLL post. */
    @Column(name = "poll_choices", length = 400)
    private String pollChoices;

    /** Duration in days for a drafted POLL post. */
    @Column(name = "poll_days")
    private Integer pollDays;

    /** When it is published on its own; none for a draft kept until its author publishes it. */
    @Column(name = "scheduled_at")
    private Instant scheduledAt;

    /** How many scheduled publishing attempts failed transiently; cleared when rescheduled or abandoned. */
    @Column(name = "publish_attempts")
    private Integer publishAttempts = 0;

    /** Earliest time for the next retry after a transient failure, so stuck drafts never block later ones. */
    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    public NetworkPostKind getKind() {
        return kind == null ? NetworkPostKind.POST : kind;
    }
}
