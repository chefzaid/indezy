package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.UnavailabilityDtos.PeriodView;
import dev.swirlit.indezy.dto.UnavailabilityDtos.PeriodWrite;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.UnavailabilityPeriod;
import dev.swirlit.indezy.model.enums.UnavailabilityKind;
import dev.swirlit.indezy.repository.UnavailabilityPeriodRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UnavailabilityServiceTest {

    @Mock
    private UnavailabilityPeriodRepository periods;

    private UnavailabilityService service;

    @BeforeEach
    void setUp() {
        service = new UnavailabilityService(periods);
        lenient().when(periods.save(any())).thenAnswer(inv -> {
            UnavailabilityPeriod p = inv.getArgument(0);
            p.setId(1L);
            return p;
        });
        lenient().when(periods.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void crudValidationOptimisticLockAndWorkingDaysCalculation() {
        // End before start and ranges exceeding 2 years rejected
        PeriodWrite invalid = new PeriodWrite(LocalDate.of(2026, 7, 15), LocalDate.of(2026, 7, 10),
            UnavailabilityKind.VACATION, "Bad", true, true, null);
        assertThatThrownBy(() -> service.create(1L, invalid)).isInstanceOf(FieldRejectedException.class);
        PeriodWrite tooLong = new PeriodWrite(LocalDate.of(2026, 1, 1), LocalDate.of(2030, 1, 1),
            UnavailabilityKind.VACATION, "Too long", true, true, null);
        assertThatThrownBy(() -> service.create(1L, tooLong)).isInstanceOf(FieldRejectedException.class);

        // Create over July 13-17, 2026 (includes Bastille Day July 14 public holiday -> 4 working days)
        PeriodWrite write = new PeriodWrite(LocalDate.of(2026, 7, 13), LocalDate.of(2026, 7, 17),
            UnavailabilityKind.VACATION, "  Été  ", null, null, null);
        PeriodView created = service.create(1L, write);
        assertThat(created.label()).isEqualTo("Été");
        assertThat(created.blockBooking()).isTrue();
        assertThat(created.prefillCraAbsence()).isTrue();
        assertThat(created.workingDays()).isEqualTo(4);

        UnavailabilityPeriod stored = new UnavailabilityPeriod();
        stored.setId(1L);
        stored.setFreelanceId(1L);
        stored.setStartDate(LocalDate.of(2026, 7, 13));
        stored.setEndDate(LocalDate.of(2026, 7, 17));
        stored.setKind(UnavailabilityKind.VACATION);
        stored.setVersion(2L);

        when(periods.findByIdAndFreelanceId(1L, 1L)).thenReturn(Optional.of(stored));
        assertThatThrownBy(() -> service.update(1L, 1L, new PeriodWrite(
            LocalDate.of(2026, 7, 13), LocalDate.of(2026, 7, 17), UnavailabilityKind.TRAINING, "  ", false, false, 1L)))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        PeriodView updated = service.update(1L, 1L, new PeriodWrite(
            LocalDate.of(2026, 7, 13), LocalDate.of(2026, 7, 17), UnavailabilityKind.TRAINING, "  ", false, false, 2L));
        assertThat(updated.label()).isNull();
        assertThat(updated.blockBooking()).isFalse();

        when(periods.findByFreelanceIdOrderByStartDateAscIdAsc(1L)).thenReturn(List.of(stored));
        assertThat(service.list(1L)).hasSize(1);

        // unavailableWorkingDays edge cases + clamping + deduplication across overlapping periods
        assertThat(service.unavailableWorkingDays(1L, null, LocalDate.of(2026, 7, 31))).isZero();
        assertThat(service.unavailableWorkingDays(1L, LocalDate.of(2026, 7, 20), LocalDate.of(2026, 7, 10))).isZero();
        when(periods.findByFreelanceIdAndEndDateGreaterThanEqualAndStartDateLessThanEqualOrderByStartDateAsc(
            1L, LocalDate.of(2026, 7, 14), LocalDate.of(2026, 7, 16))).thenReturn(List.of(stored));
        assertThat(service.unavailableWorkingDays(1L, LocalDate.of(2026, 7, 14), LocalDate.of(2026, 7, 16))).isEqualTo(2);

        service.delete(1L, 1L);
        verify(periods).delete(stored);

        when(periods.findByIdAndFreelanceId(99L, 1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.delete(1L, 99L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversNullVersionNullLabelNullToAndUnclampedWeekendWorkingDays() {
        // Create with null label
        PeriodView noLabel = service.create(1L, new PeriodWrite(
            LocalDate.of(2026, 7, 10), LocalDate.of(2026, 7, 13), UnavailabilityKind.VACATION, null, true, true, null));
        assertThat(noLabel.label()).isNull();
        // Fri Jul 10 + Mon Jul 13 (skips Sat 11 & Sun 12) = 2 working days
        assertThat(noLabel.workingDays()).isEqualTo(2);

        // Update with req.version() == null and entity.getVersion() == null
        UnavailabilityPeriod stored = new UnavailabilityPeriod();
        stored.setId(5L);
        stored.setFreelanceId(1L);
        stored.setStartDate(LocalDate.of(2026, 7, 10));
        stored.setEndDate(LocalDate.of(2026, 7, 13));
        stored.setKind(UnavailabilityKind.VACATION);
        stored.setVersion(null);
        when(periods.findByIdAndFreelanceId(5L, 1L)).thenReturn(Optional.of(stored));
        service.update(1L, 5L, new PeriodWrite(
            LocalDate.of(2026, 7, 10), LocalDate.of(2026, 7, 13), UnavailabilityKind.VACATION, "Ok", true, true, null));
        service.update(1L, 5L, new PeriodWrite(
            LocalDate.of(2026, 7, 10), LocalDate.of(2026, 7, 13), UnavailabilityKind.VACATION, "Ok", true, true, 1L));

        // unavailableWorkingDays with to == null, and period strictly inside [from, to] spanning a weekend
        assertThat(service.unavailableWorkingDays(1L, LocalDate.of(2026, 7, 1), null)).isZero();
        when(periods.findByFreelanceIdAndEndDateGreaterThanEqualAndStartDateLessThanEqualOrderByStartDateAsc(
            1L, LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31))).thenReturn(List.of(stored));
        assertThat(service.unavailableWorkingDays(1L, LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31))).isEqualTo(2);
    }
}
