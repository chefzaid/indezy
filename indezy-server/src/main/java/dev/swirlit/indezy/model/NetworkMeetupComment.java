package dev.swirlit.indezy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** A discussion comment on a member network event/meetup. */
@Entity
@Table(name = "network_meetup_comments", indexes = {
    @Index(name = "idx_network_meetup_comments_meetup", columnList = "meetup_id"),
    @Index(name = "idx_network_meetup_comments_author", columnList = "author_id"),
    @Index(name = "idx_network_meetup_comments_meetup_created", columnList = "meetup_id, created_at"),
    @Index(name = "idx_network_meetup_comments_author_created", columnList = "author_id, created_at")
})
@Getter
@Setter
public class NetworkMeetupComment extends BaseEntity {

    public static final int TEXT_MAX = 1500;

    @Column(name = "meetup_id", nullable = false)
    private Long meetupId;

    @Column(name = "author_id", nullable = false)
    private Long authorId;

    @Column(name = "text", nullable = false, length = TEXT_MAX)
    private String text;
}
