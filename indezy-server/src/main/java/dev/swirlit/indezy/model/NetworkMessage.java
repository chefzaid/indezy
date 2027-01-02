package dev.swirlit.indezy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * A message in a conversation: its text, the message it replies to, an opportunity shared as a card, and whether its sender
 * edited or deleted it.
 */
@Entity
@Table(name = "network_messages", indexes = {
    @Index(name = "idx_network_messages_conversation", columnList = "conversation_id"),
    @Index(name = "idx_network_messages_sender", columnList = "sender_id"),
    @Index(name = "idx_network_messages_conv_created", columnList = "conversation_id, created_at"),
    @Index(name = "idx_network_messages_conv_sender", columnList = "conversation_id, sender_id"),
    @Index(name = "idx_network_messages_sender_created", columnList = "sender_id, created_at"),
    @Index(name = "idx_network_messages_taken_project", columnList = "card_taken_project_id"),
    @Index(name = "idx_network_messages_reply_to", columnList = "reply_to_id"),
    @Index(name = "idx_network_messages_conv_id", columnList = "conversation_id, id"),
    @Index(name = "idx_network_messages_conv_deleted_created", columnList = "conversation_id, deleted_at, created_at")})
@Getter
@Setter
public class NetworkMessage extends BaseEntity {

    public static final int TEXT_MAX = 3000;

    @Column(name = "conversation_id", nullable = false)
    private Long conversationId;

    @Column(name = "sender_id", nullable = false)
    private Long senderId;

    /** Emptied once deleted. */
    @Column(name = "text", nullable = false, length = TEXT_MAX)
    private String text;

    @Column(name = "reply_to_id")
    private Long replyToId;

    @Column(name = "edited_at")
    private Instant editedAt;

    /** Deleted for both sides, within the edit window: "Message deleted" stands in its place. */
    @Column(name = "deleted_at")
    private Instant deletedAt;

    /** An opportunity the sender shared, as a card; none for a plain message. */
    @Embedded
    private NetworkOpportunityCard card;

    /** The card of its first link, read once it was sent; none without a link or a page to read. */
    @Embedded
    private NetworkLinkPreview preview;

    public boolean isDeleted() {
        return deletedAt != null;
    }
}
