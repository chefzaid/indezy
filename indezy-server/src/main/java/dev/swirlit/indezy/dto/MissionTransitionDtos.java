package dev.swirlit.indezy.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Payloads for the Intercontrat Countdown Playbook (T-60 / T-30 days). */
public final class MissionTransitionDtos {

    private MissionTransitionDtos() {
    }

    public record PlanView(
        Long projectId,
        String projectRole,
        boolean triggered,
        String triggerReason,
        LocalDate targetEndDate,
        Long daysRemaining,
        Double poConsumptionPct,
        boolean dismissed,
        LocalDateTime dismissedAt,
        LocalDate scheduledAvailabilityFlipDate,
        boolean stepRenewalDone,
        boolean stepMissionLogDone,
        boolean stepOutreachDone,
        boolean stepAvailabilityDone,
        boolean stepAlertsDone,
        Long version) {
    }

    public record PlanUpdate(
        LocalDate scheduledAvailabilityFlipDate,
        Boolean dismissed,
        Boolean stepRenewalDone,
        Boolean stepMissionLogDone,
        Boolean stepOutreachDone,
        Boolean stepAvailabilityDone,
        Boolean stepAlertsDone,
        Long version) {
    }
}
