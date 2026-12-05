package dev.swirlit.indezy.model.enums;

/**
 * What a day of an activity report records: work, without saying where (the default), on the client's premises or
 * remotely, or an absence. Only the days that say where count in the on-site and remote totals and in the kilometres.
 */
public enum ActivityDayType {
    WORKED,
    ONSITE,
    REMOTE,
    ABSENCE;

    public boolean isWorked() {
        return this != ABSENCE;
    }
}
