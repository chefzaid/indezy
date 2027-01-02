package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.UnavailabilityDtos.PeriodView;
import dev.swirlit.indezy.dto.UnavailabilityDtos.PeriodWrite;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.UnavailabilityPeriod;
import dev.swirlit.indezy.repository.UnavailabilityPeriodRepository;
import dev.swirlit.indezy.util.FrenchPublicHolidays;
import lombok.RequiredArgsConstructor;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Manages planned time-off / unavailability windows and computes French working days covered. */
@Service
@RequiredArgsConstructor
public class UnavailabilityService {

    private final UnavailabilityPeriodRepository periods;

    @Transactional(readOnly = true)
    public List<PeriodView> list(Long freelanceId) {
        return periods.findByFreelanceIdOrderByStartDateAscIdAsc(freelanceId).stream()
            .map(UnavailabilityService::toView)
            .toList();
    }

    @Transactional
    public PeriodView create(Long freelanceId, PeriodWrite req) {
        validateRange(req.startDate(), req.endDate());
        UnavailabilityPeriod entity = new UnavailabilityPeriod();
        entity.setFreelanceId(freelanceId);
        apply(entity, req);
        return toView(periods.save(entity));
    }

    @Transactional
    public PeriodView update(Long freelanceId, Long id, PeriodWrite req) {
        validateRange(req.startDate(), req.endDate());
        UnavailabilityPeriod entity = periods.findByIdAndFreelanceId(id, freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Unavailability period not found"));
        if (req.version() != null && entity.getVersion() != null && !req.version().equals(entity.getVersion())) {
            throw new ObjectOptimisticLockingFailureException(UnavailabilityPeriod.class, id);
        }
        apply(entity, req);
        return toView(periods.saveAndFlush(entity));
    }

    @Transactional
    public void delete(Long freelanceId, Long id) {
        delete(freelanceId, id, null);
    }

    @Transactional
    public void delete(Long freelanceId, Long id, Long version) {
        UnavailabilityPeriod entity = periods.findByIdAndFreelanceId(id, freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Unavailability period not found"));
        OptimisticLocks.check(entity, version);
        periods.delete(entity);
    }

    /** Counts distinct French working days marked unavailable within {@code [from, to]} inclusive. */
    @Transactional(readOnly = true)
    public int unavailableWorkingDays(Long freelanceId, LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) {
            return 0;
        }
        List<UnavailabilityPeriod> overlapping = periods
            .findByFreelanceIdAndEndDateGreaterThanEqualAndStartDateLessThanEqualOrderByStartDateAsc(freelanceId, from, to);
        Set<LocalDate> days = new HashSet<>();
        for (UnavailabilityPeriod p : overlapping) {
            LocalDate cur = p.getStartDate().isBefore(from) ? from : p.getStartDate();
            LocalDate end = p.getEndDate().isAfter(to) ? to : p.getEndDate();
            while (!cur.isAfter(end)) {
                if (!FrenchPublicHolidays.isWeekend(cur) && !FrenchPublicHolidays.of(cur.getYear()).containsKey(cur)) {
                    days.add(cur);
                }
                cur = cur.plusDays(1);
            }
        }
        return days.size();
    }

    static final long MAX_RANGE_DAYS = 730;

    private static void validateRange(LocalDate start, LocalDate end) {
        if (end.isBefore(start)) {
            throw new FieldRejectedException("endDate", "End date must be on or after start date");
        }
        if (java.time.temporal.ChronoUnit.DAYS.between(start, end) > MAX_RANGE_DAYS) {
            throw new FieldRejectedException("endDate", "An unavailability period cannot exceed 2 years");
        }
    }

    private static void apply(UnavailabilityPeriod entity, PeriodWrite req) {
        entity.setStartDate(req.startDate());
        entity.setEndDate(req.endDate());
        entity.setKind(req.kind());
        entity.setLabel(req.label() == null || req.label().isBlank() ? null : req.label().strip());
        entity.setBlockBooking(req.blockBooking() == null || req.blockBooking());
        entity.setPrefillCraAbsence(req.prefillCraAbsence() == null || req.prefillCraAbsence());
    }

    private static PeriodView toView(UnavailabilityPeriod p) {
        int workingDays = 0;
        LocalDate cur = p.getStartDate();
        while (!cur.isAfter(p.getEndDate())) {
            if (!FrenchPublicHolidays.isWeekend(cur) && !FrenchPublicHolidays.of(cur.getYear()).containsKey(cur)) {
                workingDays++;
            }
            cur = cur.plusDays(1);
        }
        return new PeriodView(p.getId(), p.getStartDate(), p.getEndDate(), p.getKind(), p.getLabel(),
            p.isBlockBooking(), p.isPrefillCraAbsence(), workingDays, p.getVersion());
    }
}
