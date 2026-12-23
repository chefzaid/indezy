package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

/**
 * This year's billed days (see docs/features.md#dashboard-and-analytics): the days of the activity reports the clients
 * validated, against the yearly target set on the profile, and the year at the pace of its completed months.
 */
@Service
@RequiredArgsConstructor
public class BilledDaysService {

    private static final int MONTHS = 12;

    private final ActivityReportRepository reports;
    private final FreelanceRepository freelances;
    private UnavailabilityService unavailability;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setUnavailability(UnavailabilityService service) {
        this.unavailability = service;
    }

    @Transactional(readOnly = true)
    public DashboardStatsDto.BilledDays ofYear(Long freelanceId, LocalDate today) {
        List<ActivityReport> yearReports = reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(freelanceId).stream()
            .filter(report -> report.getReportYear() == today.getYear())
            .toList();
        List<ActivityReport> validated = yearReports.stream()
            .filter(report -> report.getStatus() == ActivityReportStatus.VALIDATED)
            .toList();
        double billed = validated.stream().mapToDouble(report -> ActivityDay.workedDays(report.getDays())).sum();
        double submitted = yearReports.stream()
            .filter(report -> report.getStatus() == ActivityReportStatus.SUBMITTED)
            .mapToDouble(report -> ActivityDay.workedDays(report.getDays()))
            .sum();
        int completedMonths = today.getMonthValue() - 1;
        boolean decemberValidated = today.getMonthValue() == MONTHS &&
            validated.stream().anyMatch(report -> report.getReportMonth() == MONTHS);
        Integer projected;
        if (completedMonths == 0) {
            projected = null;
        } else if (decemberValidated) {
            projected = (int) Math.round(billed);
        } else {
            double completed = validated.stream().filter(report -> report.getReportMonth() <= completedMonths)
                .mapToDouble(report -> ActivityDay.workedDays(report.getDays())).sum();
            // Avoid a misleading 0-day projection in early February before January's CRA is validated.
            projected = completedMonths == 1 && completed == 0 ? null : (int) Math.round(completed / completedMonths * MONTHS);
            if (projected != null && unavailability != null) {
                LocalDate endOfYear = LocalDate.of(today.getYear(), 12, 31);
                int plannedOff = unavailability.unavailableWorkingDays(freelanceId, today.plusDays(1), endOfYear);
                projected = Math.max((int) Math.round(billed), projected - plannedOff);
            }
        }
        return new DashboardStatsDto.BilledDays(today.getYear(), billed, freelances.findBilledDaysTarget(freelanceId).orElse(null),
            projected, submitted);
    }
}
