package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.UnavailabilityKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;

/** Planned vacation, training or personal time-off window synced with Booking, CRAs, Billed Days and .ics feeds. */
@Entity
@Table(name = "unavailability_periods", indexes = {
    @Index(name = "idx_unavailability_freelance", columnList = "freelance_id"),
    @Index(name = "idx_unavailability_dates", columnList = "freelance_id, start_date, end_date"),
    @Index(name = "idx_unavailability_freelance_end_start", columnList = "freelance_id, end_date, start_date")
})
@Getter
@Setter
public class UnavailabilityPeriod extends BaseEntity {

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 20)
    private UnavailabilityKind kind = UnavailabilityKind.VACATION;

    @Column(name = "label", length = 160)
    private String label;

    @Column(name = "block_booking", nullable = false)
    private boolean blockBooking = true;

    @Column(name = "prefill_cra_absence", nullable = false)
    private boolean prefillCraAbsence = true;
}
