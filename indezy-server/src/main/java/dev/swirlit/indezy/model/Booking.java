package dev.swirlit.indezy.model;

import jakarta.persistence.Index;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** A call a recruiter booked through the workspace's booking link, until the freelancer cancels it. */
@Entity
@Table(name = "bookings", indexes = {
    @Index(name = "idx_bookings_freelance", columnList = "freelance_id"),
    // The notices job reads the recent bookings not told yet, every minute.
    @Index(name = "idx_bookings_created", columnList = "created_at"),
    @Index(name = "idx_bookings_contact", columnList = "contact_id"),
    @Index(name = "idx_bookings_project", columnList = "project_id"),
    @Index(name = "idx_bookings_freelance_ends", columnList = "freelance_id, ends_at"),
    @Index(name = "idx_bookings_freelance_ends_starts", columnList = "freelance_id, ends_at, starts_at"),
    @Index(name = "idx_bookings_freelance_starts", columnList = "freelance_id, starts_at"),
    @Index(name = "idx_bookings_freelance_email", columnList = "freelance_id, email"),
    @Index(name = "idx_bookings_freelance_email_starts", columnList = "freelance_id, email, starts_at"),
    @Index(name = "idx_bookings_freelance_name", columnList = "freelance_id, name"),
    @Index(name = "idx_bookings_freelance_created", columnList = "freelance_id, created_at"),
    @Index(name = "idx_bookings_contact_starts", columnList = "contact_id, starts_at"),
    @Index(name = "idx_bookings_notice_scan", columnList = "notice_sent_at, cancelled_at, created_at")
})
@Getter
@Setter
public class Booking extends BaseEntity {

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "email", nullable = false, length = 200)
    private String email;

    @Column(name = "company", length = 100)
    private String company;

    @Column(name = "phone", length = 40)
    private String phone;

    @Column(name = "message", length = 500)
    private String message;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    /** When the freelancer's email about the call was claimed for sending (or skipped); null until then. */
    @Column(name = "notice_sent_at")
    private Instant noticeSentAt;

    /** Private token sent to the recruiter to download the .ics invite or cancel the booked call. */
    @Column(name = "cancel_token", unique = true, length = 64)
    private String cancelToken;

    /** Contact created or linked when converting this booking to the CRM. */
    @Column(name = "contact_id")
    private Long contactId;

    /** Opportunity created when converting this booking to the CRM. */
    @Column(name = "project_id")
    private Long projectId;

    @Override
    public String toString() {
        return "Booking[" + getId() + "]";
    }
}
