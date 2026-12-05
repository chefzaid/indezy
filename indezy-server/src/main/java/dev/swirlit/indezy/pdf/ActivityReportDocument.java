package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Everything an activity report PDF prints, read from the report, its mission and the client's template. */
public record ActivityReportDocument(
        ActivityReportTemplate template,
        String consultantName,
        String clientName,
        String middlemanName,
        String missionRole,
        YearMonth month,
        List<ActivityDay> days,
        String comment,
        ActivityReportStatus status,
        String validatorName,
        Instant decidedAt,
        String decisionComment) {

    public ActivityReportDocument {
        days = List.copyOf(days);
    }

    /** Each recorded date's entries: its full day, or its morning before its afternoon. */
    public Map<LocalDate, List<ActivityDay>> daysByDate() {
        return days.stream().sorted(ActivityDay.IN_ORDER).collect(Collectors.groupingBy(ActivityDay::getDate, Collectors.toList()));
    }

    public double workedDays() {
        return ActivityDay.workedDays(days);
    }

    public double daysOf(ActivityDayType type) {
        return ActivityDay.daysOf(days, type);
    }
}
