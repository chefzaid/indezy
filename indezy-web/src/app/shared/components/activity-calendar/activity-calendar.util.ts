import { ActivityDayPeriod, ActivityReportDay, ActivityDayType, PublicHoliday } from '../../../models/activity-report.models';

/**
 * What tapping a day records: a day worked (saying where or not), a full or half day of absence, or nothing. Tapping
 * a day of the same kind again makes it a half day (its morning), once more clears it; a half day tapped with another
 * kind takes it for its other half.
 */
export type DayBrush = 'WORKED' | 'ONSITE' | 'REMOTE' | 'ABSENCE' | 'HALF_ABSENCE' | 'CLEAR';

/** The brushes of a day worked: without saying where (the default), on site, remote. */
export const WORK_BRUSHES: DayBrush[] = ['WORKED', 'ONSITE', 'REMOTE'];

/** The brushes of an absence: a full day, a half day. */
export const ABSENCE_BRUSHES: DayBrush[] = ['ABSENCE', 'HALF_ABSENCE'];

/** What a recorded day reads: its kind, and whether it covers half the day. */
export type DayState = 'WORKED' | 'HALF_WORKED' | 'ONSITE' | 'HALF_ONSITE' | 'REMOTE' | 'HALF_REMOTE' | 'ABSENCE' | 'HALF_ABSENCE';

const BRUSH_ENTRIES: Record<Exclude<DayBrush, 'CLEAR'>, { type: ActivityDayType; halfDay: boolean }> = {
  WORKED: { type: 'WORKED', halfDay: false },
  ONSITE: { type: 'ONSITE', halfDay: false },
  REMOTE: { type: 'REMOTE', halfDay: false },
  ABSENCE: { type: 'ABSENCE', halfDay: false },
  HALF_ABSENCE: { type: 'ABSENCE', halfDay: true }
};

export interface ActivityTotals {
  worked: number;
  onsite: number;
  remote: number;
  absence: number;
}

/** The ISO dates (yyyy-MM-dd) of a month, month being 1 to 12. */
export function monthDates(year: number, month: number): string[] {
  const length = new Date(Date.UTC(year, month, 0)).getUTCDate();
  return Array.from({ length }, (_, index) => isoDate(year, month, index + 1));
}

/** The weeks a month spans at most: a calendar shows as many, so it keeps one height from month to month. */
export const CALENDAR_WEEKS = 6;

/** The month as six weeks starting on Monday, with null for the days of the neighbouring months. */
export function monthWeeks(year: number, month: number): (string | null)[][] {
  const dates = monthDates(year, month);
  const leading = (weekday(dates[0]) + 6) % 7;
  const cells: (string | null)[] = [...Array<null>(leading).fill(null), ...dates];
  while (cells.length < CALENDAR_WEEKS * 7) {
    cells.push(null);
  }
  return Array.from({ length: cells.length / 7 }, (_, week) => cells.slice(week * 7, week * 7 + 7));
}

export function isWeekend(date: string): boolean {
  const day = weekday(date);
  return day === 0 || day === 6;
}

/** Whether the date falls within the mission, when its dates are known. */
export function isWithinMission(date: string, missionStart?: string, missionEnd?: string): boolean {
  return (!missionStart || date >= missionStart) && (!missionEnd || date <= missionEnd);
}

/** Records the brush on the date (see {@link DayBrush}); the clear brush clears the day. */
export function applyBrush(days: ActivityReportDay[], date: string, brush: DayBrush): ActivityReportDay[] {
  const others = days.filter(day => day.date !== date);
  if (brush === 'CLEAR') {
    return others;
  }
  const entry = BRUSH_ENTRIES[brush];
  return sortByDate([...others, ...tapped(date, days.filter(day => day.date === date), entry.type, entry.halfDay)]);
}

/** A day's entries once tapped with a kind, a half-day brush recording half a day where a full-day one records it all. */
function tapped(date: string, parts: ActivityReportDay[], type: ActivityDayType, halfBrush: boolean): ActivityReportDay[] {
  const fullDay: ActivityReportDay[] = [{ date, type, halfDay: false }];
  if (!parts.length) {
    return halfBrush ? [halfOf(date, type, 'MORNING')] : fullDay;
  }
  if (parts.length === 1) {
    return tappedOnce(parts[0], type, halfBrush) ?? fullDay;
  }
  // Two halves: the half-day absence tapped again leaves the other half, any other kind starts the day over.
  const match = parts.find(part => part.type === type);
  return halfBrush && match ? parts.filter(part => part !== match) : fullDay;
}

/** A day holding one entry once tapped with a kind; null when the kind takes the whole day. */
function tappedOnce(entry: ActivityReportDay, type: ActivityDayType, halfBrush: boolean): ActivityReportDay[] | null {
  const { date } = entry;
  if (!entry.halfDay) {
    if (entry.type === type) {
      return [halfOf(date, type, 'MORNING')];
    }
    // A day worked tapped with a half-day absence: worked in the morning, absent in the afternoon.
    return halfBrush ? [halfOf(date, entry.type, 'MORNING'), halfOf(date, type, 'AFTERNOON')] : null;
  }
  const period = entry.period ?? 'MORNING';
  return entry.type === type ? [] : [halfOf(date, entry.type, period), halfOf(date, type, period === 'MORNING' ? 'AFTERNOON' : 'MORNING')];
}

/** Half a day of a kind, in the morning or the afternoon. */
function halfOf(date: string, type: ActivityDayType, period: ActivityDayPeriod): ActivityReportDay {
  return { date, type, halfDay: true, period };
}

/** The entries recorded on a date, the full day or the morning before the afternoon. */
export function dayParts(days: ActivityReportDay[], date: string): ActivityReportDay[] {
  return days.filter(day => day.date === date)
    .sort((first, second) => (first.period === 'AFTERNOON' ? 1 : 0) - (second.period === 'AFTERNOON' ? 1 : 0));
}

/** Records every empty business day of the month within the mission with a full day of the given type. */
export function fillBusinessDays(days: ActivityReportDay[], year: number, month: number, holidays: PublicHoliday[],
                                 type: Exclude<ActivityDayType, 'ABSENCE'>, missionStart?: string, missionEnd?: string): ActivityReportDay[] {
  const recorded = new Set(days.map(day => day.date));
  const holidayDates = new Set(holidays.map(holiday => holiday.date));
  const added = monthDates(year, month)
    .filter(date => !recorded.has(date) && !isWeekend(date) && !holidayDates.has(date))
    .filter(date => isWithinMission(date, missionStart, missionEnd))
    .map(date => ({ date, type, halfDay: false }));
  return sortByDate([...days, ...added]);
}

export function totals(days: ActivityReportDay[]): ActivityTotals {
  const duration = (day: ActivityReportDay): number => day.halfDay ? 0.5 : 1;
  const sum = (filter: (day: ActivityReportDay) => boolean): number =>
    days.filter(filter).reduce((total, day) => total + duration(day), 0);
  return {
    worked: sum(day => day.type !== 'ABSENCE'),
    onsite: sum(day => day.type === 'ONSITE'),
    remote: sum(day => day.type === 'REMOTE'),
    absence: sum(day => day.type === 'ABSENCE')
  };
}

/** What a recorded day reads, to describe it. */
export function dayState(day: ActivityReportDay): DayState {
  const prefix = day.halfDay ? 'HALF_' : '';
  return `${prefix}${day.type}` as DayState;
}

/** By date, a morning before its afternoon. */
function sortByDate(days: ActivityReportDay[]): ActivityReportDay[] {
  const half = (day: ActivityReportDay): number => day.period === 'AFTERNOON' ? 1 : 0;
  return [...days].sort((first, second) => first.date.localeCompare(second.date) || half(first) - half(second));
}

function isoDate(year: number, month: number, day: number): string {
  return `${year}-${String(month).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
}

/** Day of the week of an ISO date, 0 for Sunday, independent of the browser's time zone. */
function weekday(date: string): number {
  const [year, month, day] = date.split('-').map(Number);
  return new Date(Date.UTC(year, month - 1, day)).getUTCDay();
}
