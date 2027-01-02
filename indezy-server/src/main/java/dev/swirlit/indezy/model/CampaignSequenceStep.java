package dev.swirlit.indezy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

/** One ordered step (1..3) of a multi-step prospection drip sequence. */
@Entity
@Table(name = "campaign_sequence_steps", indexes = {
    @Index(name = "idx_campaign_seq_steps_campaign", columnList = "campaign_id, step_order"),
    @Index(name = "idx_campaign_seq_steps_freelance", columnList = "freelance_id"),
    @Index(name = "idx_campaign_seq_steps_freelance_camp_order", columnList = "freelance_id, campaign_id, step_order")
})
@Getter
@Setter
public class CampaignSequenceStep extends BaseEntity {

    @Column(name = "campaign_id", nullable = false)
    private Long campaignId;

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @Min(1)
    @Max(3)
    @Column(name = "step_order", nullable = false)
    private int stepOrder;

    @Min(0)
    @Max(30)
    @Column(name = "delay_business_days", nullable = false)
    private int delayBusinessDays;

    @NotBlank
    @Column(name = "subject_template", nullable = false, length = 200)
    private String subjectTemplate;

    @NotBlank
    @Column(name = "body_template", nullable = false, columnDefinition = "TEXT")
    private String bodyTemplate;

    @Column(name = "include_booking_link", nullable = false)
    private boolean includeBookingLink;
}
