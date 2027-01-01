package dev.swirlit.indezy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * One message in a support request's conversation thread, sent either by the member or an administrator.
 */
@Entity
@Table(name = "support_messages", indexes = {
    @Index(name = "idx_support_messages_request", columnList = "request_id"),
    @Index(name = "idx_support_messages_request_sent", columnList = "request_id, sent_at")
})
@Getter
@Setter
public class SupportMessage extends BaseEntity {

    public enum Role { MEMBER, ADMIN }

    @Column(name = "request_id", nullable = false)
    private Long requestId;

    @Enumerated(EnumType.STRING)
    @Column(name = "author_role", nullable = false, length = 10)
    private Role authorRole;

    @Column(name = "body", nullable = false, columnDefinition = "TEXT")
    private String body;

    @Column(name = "sent_at", nullable = false)
    private Instant sentAt;
}
