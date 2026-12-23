package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.UnavailabilityPeriod;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface UnavailabilityPeriodRepository extends JpaRepository<UnavailabilityPeriod, Long> {

    List<UnavailabilityPeriod> findByFreelanceIdOrderByStartDateAscIdAsc(Long freelanceId);

    Optional<UnavailabilityPeriod> findByIdAndFreelanceId(Long id, Long freelanceId);

    List<UnavailabilityPeriod> findByFreelanceIdAndEndDateGreaterThanEqualAndStartDateLessThanEqualOrderByStartDateAsc(
        Long freelanceId, LocalDate rangeStart, LocalDate rangeEnd);
}
