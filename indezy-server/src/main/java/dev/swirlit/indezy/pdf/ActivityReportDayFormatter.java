package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.enums.ActivityDayPeriod;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.PublicHoliday;
import dev.swirlit.indezy.util.FrenchPublicHolidays;

import java.io.IOException;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Day-level cell formatting, remarks, holiday shading, and signature decision formatting
 * extracted from {@link ActivityReportPage}.
 */
final class ActivityReportDayFormatter {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private final DocumentLanguage language;
    private final Locale locale;
    private final boolean showsLocation;
    private final Map<LocalDate, List<ActivityDay>> days;
    private final SortedMap<LocalDate, PublicHoliday> holidays;

    ActivityReportDayFormatter(DocumentLanguage language, boolean showsLocation,
                               Map<LocalDate, List<ActivityDay>> days, SortedMap<LocalDate, PublicHoliday> holidays) {
        this.language = language;
        this.locale = language.locale();
        this.showsLocation = showsLocation;
        this.days = days;
        this.holidays = holidays;
    }

    String monthTitle(java.time.YearMonth month) {
        String name = month.getMonth().getDisplayName(TextStyle.FULL_STANDALONE, locale);
        return capitalize(name) + " " + month.getYear();
    }

    /** Daily table row cells: date, weekday, worked duration, optional location, and remarks. */
    List<String> dailyRow(LocalDate date) {
        List<ActivityDay> parts = parts(date);
        double worked = worked(parts);
        List<String> cells = new ArrayList<>(List.of(date(date), capitalize(weekday(date, TextStyle.FULL)),
            worked > 0 ? number(worked) : ""));
        if (showsLocation) {
            cells.add(places(parts, this::locationLabel, " / "));
        }
        cells.add(remark(date, parts));
        return cells;
    }

    /** One day of the calendar grid: its number, weekday initial, worked share, location code (when shown) and absence. */
    List<String> gridColumn(LocalDate date) {
        List<ActivityDay> parts = parts(date);
        double worked = worked(parts);
        double absent = absent(parts);
        String workedCell = worked > 0 ? number(worked) : "";
        if (worked == 0 && holidays.containsKey(date)) {
            workedCell = ActivityReportLabel.GRID_HOLIDAY_CODE.in(language);
        }
        List<String> values = new ArrayList<>(List.of(String.valueOf(date.getDayOfMonth()), weekday(date, TextStyle.NARROW),
            workedCell));
        if (showsLocation) {
            values.add(places(parts, this::locationCode, "/"));
        }
        values.add(absent > 0 ? number(absent) : "");
        return values;
    }

    /** Who approved or rejected the report, when (Paris time) and why, wrapped into the signature box. */
    List<String> decisionLines(PdfPageWriter writer, ActivityReportDocument report, float bodySize, float maxWidth) throws IOException {
        boolean decided = report.status() == ActivityReportStatus.VALIDATED || report.status() == ActivityReportStatus.REJECTED;
        if (!decided || report.decidedAt() == null) {
            return List.of();
        }
        boolean validated = report.status() == ActivityReportStatus.VALIDATED;
        ZonedDateTime decidedAt = report.decidedAt().atZone(PARIS);
        List<String> lines = new ArrayList<>();
        lines.add(writer.ellipsize((validated ? ActivityReportLabel.VALIDATED_BY : ActivityReportLabel.REJECTED_BY)
            .format(language, report.validatorName()), true, bodySize, maxWidth));
        lines.add(ActivityReportLabel.DECIDED_AT.format(language, date(decidedAt.toLocalDate()),
            decidedAt.format(DateTimeFormatter.ofPattern("HH:mm"))));
        if (report.decisionComment() != null) {
            String note = (validated ? ActivityReportLabel.VALIDATOR_COMMENT : ActivityReportLabel.REASON)
                .format(language, report.decisionComment());
            List<String> wrapped = writer.wrap(note, false, bodySize, maxWidth);
            lines.add(wrapped.get(0));
            if (wrapped.size() > 1) {
                lines.add(writer.ellipsize(String.join(" ", wrapped.subList(1, wrapped.size())), false, bodySize, maxWidth));
            }
        }
        return lines;
    }

    boolean isOff(LocalDate date) {
        return FrenchPublicHolidays.isWeekend(date) || holidays.containsKey(date);
    }

    String date(LocalDate date) {
        return date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy", locale));
    }

    String number(double value) {
        NumberFormat format = NumberFormat.getNumberInstance(locale);
        format.setMaximumFractionDigits(1);
        return format.format(value);
    }

    private List<ActivityDay> parts(LocalDate date) {
        return days.getOrDefault(date, List.of());
    }

    private static double worked(List<ActivityDay> parts) {
        return parts.stream().mapToDouble(ActivityDay::getWorkedDuration).sum();
    }

    private static double absent(List<ActivityDay> parts) {
        return parts.stream().filter(part -> part.getType() == ActivityDayType.ABSENCE).mapToDouble(ActivityDay::getDuration).sum();
    }

    private static String places(List<ActivityDay> parts, Function<ActivityDayType, String> name, String separator) {
        return parts.stream().filter(part -> part.getType().isWorked()).map(part -> name.apply(part.getType()))
            .filter(place -> !place.isEmpty()).distinct().collect(Collectors.joining(separator));
    }

    private String remark(LocalDate date, List<ActivityDay> parts) {
        List<String> notes = new ArrayList<>(2);
        double absent = absent(parts);
        if (absent > 0) {
            if (absent < 1) {
                ActivityDayPeriod half = parts.stream()
                    .filter(part -> part.getType() == ActivityDayType.ABSENCE)
                    .map(ActivityDay::getHalf)
                    .filter(period -> period != null)
                    .findFirst().orElse(null);
                if (half != null) {
                    String periodLabel = (half == ActivityDayPeriod.MORNING ?
                        ActivityReportLabel.HALF_DAY_MORNING : ActivityReportLabel.HALF_DAY_AFTERNOON).in(language);
                    notes.add(ActivityReportLabel.HALF_DAY_ABSENCE_PERIOD.format(language, periodLabel));
                } else {
                    notes.add(ActivityReportLabel.HALF_DAY_ABSENCE.in(language));
                }
            } else {
                notes.add(ActivityReportLabel.ABSENCE.in(language));
            }
        }
        PublicHoliday holiday = holidays.get(date);
        if (holiday != null) {
            notes.add(ActivityReportLabel.HOLIDAY.format(language, ActivityReportLabel.holidayName(holiday, language)));
        }
        return String.join(" · ", notes);
    }

    private String locationLabel(ActivityDayType type) {
        return switch (type) {
            case ONSITE -> ActivityReportLabel.ONSITE.in(language);
            case REMOTE -> ActivityReportLabel.REMOTE.in(language);
            default -> "";
        };
    }

    private String locationCode(ActivityDayType type) {
        return switch (type) {
            case ONSITE -> ActivityReportLabel.GRID_ONSITE_CODE.in(language);
            case REMOTE -> ActivityReportLabel.GRID_REMOTE_CODE.in(language);
            default -> "";
        };
    }

    private String weekday(LocalDate date, TextStyle style) {
        return date.getDayOfWeek().getDisplayName(style, locale);
    }

    private String capitalize(String text) {
        return text.substring(0, 1).toUpperCase(locale) + text.substring(1);
    }
}
