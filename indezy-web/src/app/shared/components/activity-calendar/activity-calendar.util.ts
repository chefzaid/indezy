import { ActivityReportDay, ActivityDayType, PublicHoliday } from '../../../models/activity-report.models';

/**
 * What tapping a day records: a day worked (saying where or not), a full or half day of absence, or nothing. Tapping
 * a day of the same kind again makes it a half day, once more clears it.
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

/** The month as weeks starting on Monday, with null for the days of the neighbouring months. */
export function monthWeeks(year: number, month: number): (string | null)[][] {
  const dates = monthDates(year, month);
  const leading = (weekday(dates[0]) + 6) % 7;
  const cells: (string | null)[] = [...Array<null>(leading).fill(null), ...dates];
  while (cells.length % 7 !== 0) {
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

/**
 * Records the brush on the date: a day of another kind (or none) takes the brush's; a full day of the same kind becomes
 * a half day, and a half day of it is cleared, as the clear brush clears any.
 */
export function applyBrush(days: ActivityReportDay[], date: string, brush: DayBrush): ActivityReportDay[] {
  const others = days.filter(day => day.date !== date);
  if (brush === 'CLEAR') {
    return others;
  }
  const entry = BRUSH_ENTRIES[brush];
  const existing = days.find(day => day.date === date);
  if (existing?.type === entry.type) {
    return existing.halfDay ? others : sortByDate([...others, { date, type: entry.type, halfDay: true }]);
  }
  return sortByDate([...others, { date, ...entry }]);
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

function sortByDate(days: ActivityReportDay[]): ActivityReportDay[] {
  return [...days].sort((first, second) => first.date.localeCompare(second.date));
}

function isoDate(year: number, month: number, day: number): string {
  return `${year}-${String(month).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
}

/** Day of the week of an ISO date, 0 for Sunday, independent of the browser's time zone. */
function weekday(date: string): number {
  const [year, month, day] = date.split('-').map(Number);
  return new Date(Date.UTC(year, month - 1, day)).getUTCDay();
}
