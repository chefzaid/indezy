package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Tracks one contact's live progression and auto-stop status inside a prospection sequence. */
@Entity
@Table(name = "campaign_recipients", indexes = {
    @Index(name = "idx_campaign_recipients_campaign", columnList = "campaign_id"),
    @Index(name = "idx_campaign_recipients_campaign_id", columnList = "campaign_id, id"),
    @Index(name = "idx_campaign_recipients_contact", columnList = "contact_id"),
    @Index(name = "idx_campaign_recipients_freelance", columnList = "freelance_id"),
    @Index(name = "idx_campaign_recipients_freelance_campaign", columnList = "freelance_id, campaign_id"),
    @Index(name = "idx_campaign_recipients_contact_status", columnList = "contact_id, status"),
    @Index(name = "idx_campaign_recipients_due", columnList = "status, next_send_at")
})
@Getter
@Setter
public class CampaignRecipient extends BaseEntity {

    @Column(name = "campaign_id", nullable = false)
    private Long campaignId;

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @Column(name = "contact_id", nullable = false)
    private Long contactId;

    @Column(name = "current_step", nullable = false)
    private int currentStep = 1;

    @Column(name = "next_send_at")
    private Instant nextSendAt;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private CampaignRecipientStatus status = CampaignRecipientStatus.ACTIVE;
}
