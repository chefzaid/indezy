package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.UnavailabilityKind;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/** Payloads for the Global Unavailability / Vacation Planner. */
public final class UnavailabilityDtos {

    private UnavailabilityDtos() {
    }

    public record PeriodView(
        Long id,
        LocalDate startDate,
        LocalDate endDate,
        UnavailabilityKind kind,
        String label,
        boolean blockBooking,
        boolean prefillCraAbsence,
        int workingDays,
        Long version) {
    }

    public record PeriodWrite(
        @NotNull LocalDate startDate,
        @NotNull LocalDate endDate,
        @NotNull UnavailabilityKind kind,
        @Size(max = 160) String label,
        Boolean blockBooking,
        Boolean prefillCraAbsence,
        Long version) {
    }
}
