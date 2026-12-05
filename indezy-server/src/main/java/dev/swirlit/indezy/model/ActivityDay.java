package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.ActivityDayPeriod;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;

/**
 * One recorded entry of an activity report's day: worked (saying where or not) or absent, for the full day or for its
 * morning or afternoon; a day holds one full-day entry, or a morning and an afternoon of their own kinds.
 */
@Embeddable
@Getter
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class ActivityDay {

    @Column(name = "day_date", nullable = false)
    private LocalDate date;

    @Enumerated(EnumType.STRING)
    @Column(name = "day_type", nullable = false)
    private ActivityDayType type;

    @Column(name = "half_day", nullable = false)
    private boolean halfDay;

    /** The half a half-day entry covers; none for a full day, nor for a half day recorded before the halves were told. */
    @Enumerated(EnumType.STRING)
    @Column(name = "day_period", length = 10)
    private ActivityDayPeriod period;

    /** By date, a day's full entry or its morning before its afternoon. */
    public static final Comparator<ActivityDay> IN_ORDER = Comparator.comparing(ActivityDay::getDate)
        .thenComparingInt(day -> day.getHalf() == null ? -1 : day.getHalf().ordinal());

    public ActivityDay(LocalDate date, ActivityDayType type, boolean halfDay) {
        this(date, type, halfDay, null);
    }

    /** The half the entry covers: a half day recorded before the halves were told reads as the morning. */
    public ActivityDayPeriod getHalf() {
        if (!halfDay) {
            return null;
        }
        return period != null ? period : ActivityDayPeriod.MORNING;
    }

    /** The share of the day the entry covers: 1 for a full day, 0.5 for a half day. */
    public double getDuration() {
        return halfDay ? 0.5 : 1;
    }

    /** The worked share of the day, 0 for an absence. */
    public double getWorkedDuration() {
        return type.isWorked() ? getDuration() : 0;
    }

    /** Days worked, on site and remotely, half days counting for 0.5. */
    public static double workedDays(Collection<ActivityDay> days) {
        return days.stream().mapToDouble(ActivityDay::getWorkedDuration).sum();
    }

    /** Days of one type (on site, remote or absent), half days counting for 0.5. */
    public static double daysOf(Collection<ActivityDay> days, ActivityDayType type) {
        return days.stream().filter(day -> day.type == type).mapToDouble(ActivityDay::getDuration).sum();
    }
}
