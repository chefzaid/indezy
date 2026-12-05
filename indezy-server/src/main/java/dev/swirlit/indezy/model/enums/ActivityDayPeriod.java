package dev.swirlit.indezy.model.enums;

/** The half of a day a half-day entry of an activity report covers. */
public enum ActivityDayPeriod {
    MORNING,
    AFTERNOON;

    /** The other half of the day. */
    public ActivityDayPeriod other() {
        return this == MORNING ? AFTERNOON : MORNING;
    }
}
