package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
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
 * A request to support (see docs/features.md#support-requests): a member's, with the technical context they chose to
 * send, or a visitor's from the Contact page, with the address and language to answer them in; its kind, subject and
 * description, then the administrators' answer. A member's goes with their account.
 */
@Entity
@Table(name = "support_requests", indexes = {
    @Index(name = "idx_support_requests_user", columnList = "user_id"),
    @Index(name = "idx_support_requests_user_created", columnList = "user_id, created_at"),
    @Index(name = "idx_support_requests_status_created", columnList = "status, created_at"),
    @Index(name = "idx_support_requests_visitor_email", columnList = "visitor_email"),
    @Index(name = "idx_support_requests_user_visitor_created", columnList = "user_id, visitor_email, created_at")
})
@Getter
@Setter
public class SupportRequest extends BaseEntity {

    public static final int SUBJECT_MAX = 150;
    public static final int DESCRIPTION_MAX = 5_000;
    public static final int CONTEXT_MAX = 2_000;
    public static final int ANSWER_MAX = 5_000;
    public static final int EMAIL_MAX = 254;

    /** What the request is about. */
    public enum Kind { PROBLEM, FEATURE, QUESTION, ACCOUNT }

    /** Where the request stands. */
    public enum Status { OPEN, ANSWERED, CLOSED }

    /** The member who sent it; null for a visitor's. */
    @Column(name = "user_id")
    private Long userId;

    /** A visitor's address, the answer emailed there; null for a member's. */
    @Column(name = "visitor_email", length = EMAIL_MAX)
    private String visitorEmail;

    /** The language a visitor wrote in, the answer's email written in it; null for a member's. */
    @Enumerated(EnumType.STRING)
    @Column(name = "visitor_language", length = 2)
    private DocumentLanguage visitorLanguage;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 10)
    private Kind kind;

    @Column(name = "subject", nullable = false, length = SUBJECT_MAX)
    private String subject;

    @Column(name = "description", nullable = false, columnDefinition = "TEXT")
    private String description;

    /** The page, app version, browser, screen, language and error shown, as the member sent them; null when they did not. */
    @Column(name = "context", length = CONTEXT_MAX)
    private String context;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status = Status.OPEN;

    @Column(name = "answer", columnDefinition = "TEXT")
    private String answer;

    @Column(name = "answered_at")
    private Instant answeredAt;

    // The request's text is the member's: kept out of logs.
    @Override
    public String toString() {
        return "SupportRequest[id=" + getId() + ", kind=" + kind + ", status=" + status + "]";
    }
}
