package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Something a member did that concerns another: a follow, a like, a comment, a reply, a mention or a repost. */
@Entity
@Table(name = "network_notifications", indexes = {
    @Index(name = "idx_network_notifications_recipient", columnList = "recipient_id"),
    @Index(name = "idx_network_notifications_recipient_created", columnList = "recipient_id, created_at"),
    @Index(name = "idx_network_notifications_recipient_read_created", columnList = "recipient_id, is_read, created_at"),
    @Index(name = "idx_network_notifications_recipient_read_emailed_created", columnList = "recipient_id, is_read, emailed, created_at"),
    @Index(name = "idx_network_notifications_dedup", columnList = "recipient_id, actor_id, type, post_id"),
    @Index(name = "idx_network_notifications_recipient_type_post", columnList = "recipient_id, type, post_id"),
    @Index(name = "idx_network_notifications_email_scan", columnList = "is_read, emailed, created_at"),
    @Index(name = "idx_network_notifications_actor", columnList = "actor_id"),
    @Index(name = "idx_network_notifications_post", columnList = "post_id"),
    @Index(name = "idx_network_notifications_community", columnList = "community_id"),
    @Index(name = "idx_network_notifications_idea", columnList = "idea_id"),
    @Index(name = "idx_network_notifications_meetup", columnList = "meetup_id")
})
@Getter
@Setter
public class NetworkNotification extends BaseEntity {

    @Column(name = "recipient_id", nullable = false)
    private Long recipientId;

    @Column(name = "actor_id", nullable = false)
    private Long actorId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 20)
    private NetworkNotificationType type;

    /** The post it is about, if any. */
    @Column(name = "post_id")
    private Long postId;

    /** The community it is about, for a community's activity; none otherwise. */
    @Column(name = "community_id")
    private Long communityId;

    /** The idea of the ideas board it is about, if any. */
    @Column(name = "idea_id")
    private Long ideaId;

    /** The event of the network it is about, if any. */
    @Column(name = "meetup_id")
    private Long meetupId;

    @Column(name = "is_read", nullable = false)
    private boolean read;

    /** Emailed to its recipient; none (null) reads as not emailed. */
    @Column(name = "emailed")
    private Boolean emailed;
}
