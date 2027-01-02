package dev.swirlit.indezy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * Passwordless per-mission magic link granting a client or ESN scoped access to CRAs, issued invoices,
 * purchase order balances, live non-expired compliance documents, and testimonial submission.
 * Only the SHA-256 hash of the token is stored at rest.
 */
@Entity
@Table(name = "mission_portal_links",
    uniqueConstraints = @UniqueConstraint(name = "uk_mission_portal_links_token_hash", columnNames = "token_hash"),
    indexes = {
        @Index(name = "idx_mission_portal_links_project", columnList = "project_id"),
        @Index(name = "idx_mission_portal_links_project_freelance_created", columnList = "project_id, freelance_id, created_at"),
        @Index(name = "idx_mission_portal_links_freelance", columnList = "freelance_id"),
        @Index(name = "idx_mission_portal_links_freelance_created", columnList = "freelance_id, created_at"),
        @Index(name = "idx_mission_portal_links_freelance_email", columnList = "freelance_id, recipient_email")
    })
@Getter
@Setter
public class MissionPortalLink extends BaseEntity {

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(name = "label", nullable = false, length = 120)
    private String label;

    @Column(name = "recipient_email", length = 190)
    private String recipientEmail;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "show_cras", nullable = false)
    private boolean showCras = true;

    @Column(name = "show_invoices", nullable = false)
    private boolean showInvoices = true;

    @Column(name = "show_compliance_pack", nullable = false)
    private boolean showCompliancePack = true;

    @Column(name = "show_purchase_orders", nullable = false)
    private boolean showPurchaseOrders = true;

    @Column(name = "allow_testimonial", nullable = false)
    private boolean allowTestimonial = true;

    @Column(name = "last_opened_at")
    private Instant lastOpenedAt;

    @Column(name = "open_count", nullable = false)
    private int openCount;
}
