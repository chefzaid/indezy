import { ActivityReportDay, PublicHoliday } from '../../../models/activity-report.models';
import {
  applyBrush,
  dayParts,
  dayState,
  fillBusinessDays,
  isWeekend,
  isWithinMission,
  monthDates,
  monthWeeks,
  totals
} from './activity-calendar.util';

describe('activity calendar util', () => {
  const novemberHolidays: PublicHoliday[] = [
    { date: '2026-11-01', holiday: 'ALL_SAINTS' },
    { date: '2026-11-11', holiday: 'ARMISTICE' }
  ];

  it('lists the ISO dates of a month, leap years included', () => {
    expect(monthDates(2026, 11).length).toBe(30);
    expect(monthDates(2026, 11)[0]).toBe('2026-11-01');
    expect(monthDates(2026, 11)[29]).toBe('2026-11-30');
    expect(monthDates(2028, 2).length).toBe(29);
    expect(monthDates(2026, 2).length).toBe(28);
  });

  it('lays the month out in weeks starting on Monday', () => {
    // 1 November 2026 is a Sunday: six empty days before it.
    const weeks = monthWeeks(2026, 11);
    expect(weeks.length).toBe(6);
    expect(weeks[0]).toEqual([null, null, null, null, null, null, '2026-11-01']);
    expect(weeks[1][0]).toBe('2026-11-02');
    expect(weeks[5]).toEqual(['2026-11-30', null, null, null, null, null, null]);
    // 1 February 2027 is a Monday: four full weeks, then two empty ones so every month keeps one height.
    expect(monthWeeks(2027, 2).length).toBe(6);
    expect(monthWeeks(2027, 2)[0][0]).toBe('2027-02-01');
    expect(monthWeeks(2027, 2)[4]).toEqual([null, null, null, null, null, null, null]);
  });

  it('tells weekends apart whatever the browser time zone', () => {
    expect(isWeekend('2026-11-01')).toBeTrue();
    expect(isWeekend('2026-11-07')).toBeTrue();
    expect(isWeekend('2026-11-02')).toBeFalse();
  });

  it('keeps dates within the known mission dates', () => {
    expect(isWithinMission('2026-11-02')).toBeTrue();
    expect(isWithinMission('2026-11-02', '2026-11-03')).toBeFalse();
    expect(isWithinMission('2026-11-03', '2026-11-03', '2026-11-03')).toBeTrue();
    expect(isWithinMission('2026-11-04', undefined, '2026-11-03')).toBeFalse();
  });

  it('records a brush on a day, replaces another kind, and clears it when cleared', () => {
    let days: ActivityReportDay[] = applyBrush([], '2026-11-03', 'ONSITE');
    days = applyBrush(days, '2026-11-02', 'WORKED');
    expect(days).toEqual([
      { date: '2026-11-02', type: 'WORKED', halfDay: false },
      { date: '2026-11-03', type: 'ONSITE', halfDay: false }
    ]);
    days = applyBrush(days, '2026-11-03', 'ABSENCE');
    expect(days[1]).toEqual({ date: '2026-11-03', type: 'ABSENCE', halfDay: false });
    expect(applyBrush(days, '2026-11-02', 'CLEAR')).toEqual([{ date: '2026-11-03', type: 'ABSENCE', halfDay: false }]);
    expect(applyBrush(days, '2026-11-02', 'REMOTE')[0]).toEqual({ date: '2026-11-02', type: 'REMOTE', halfDay: false });
  });

  it('makes a day of the same kind a half day, then clears it', () => {
    let days = applyBrush([], '2026-11-02', 'WORKED');
    days = applyBrush(days, '2026-11-02', 'WORKED');
    expect(days).toEqual([{ date: '2026-11-02', type: 'WORKED', halfDay: true, period: 'MORNING' }]);
    expect(applyBrush(days, '2026-11-02', 'WORKED')).toEqual([]);
    // A full day of absence tapped with the half-day brush becomes half a day, as with the full-day one.
    expect(applyBrush(applyBrush([], '2026-11-02', 'ABSENCE'), '2026-11-02', 'HALF_ABSENCE'))
      .toEqual([{ date: '2026-11-02', type: 'ABSENCE', halfDay: true, period: 'MORNING' }]);
    expect(applyBrush(applyBrush([], '2026-11-02', 'HALF_ABSENCE'), '2026-11-02', 'ABSENCE')).toEqual([]);
  });

  it('gives a half day another kind for its other half, a day holding a morning and an afternoon', () => {
    // Half a day on site, the afternoon remote.
    let days = applyBrush(applyBrush([], '2026-11-02', 'ONSITE'), '2026-11-02', 'ONSITE');
    days = applyBrush(days, '2026-11-02', 'REMOTE');
    expect(days).toEqual([
      { date: '2026-11-02', type: 'ONSITE', halfDay: true, period: 'MORNING' },
      { date: '2026-11-02', type: 'REMOTE', halfDay: true, period: 'AFTERNOON' }
    ]);
    expect(totals(days)).toEqual({ worked: 1, onsite: 0.5, remote: 0.5, absence: 0 });
    // A day worked tapped with a half-day absence: worked in the morning, absent in the afternoon.
    const halfAbsent = applyBrush(applyBrush([], '2026-11-03', 'WORKED'), '2026-11-03', 'HALF_ABSENCE');
    expect(halfAbsent).toEqual([
      { date: '2026-11-03', type: 'WORKED', halfDay: true, period: 'MORNING' },
      { date: '2026-11-03', type: 'ABSENCE', halfDay: true, period: 'AFTERNOON' }
    ]);
    // Tapped with the half-day absence again, the afternoon goes; with another kind, the day starts over.
    expect(applyBrush(halfAbsent, '2026-11-03', 'HALF_ABSENCE')).toEqual([{ date: '2026-11-03', type: 'WORKED', halfDay: true, period: 'MORNING' }]);
    expect(applyBrush(days, '2026-11-02', 'REMOTE')).toEqual([{ date: '2026-11-02', type: 'REMOTE', halfDay: false }]);
    // An afternoon given first keeps its half, the new half taking the morning; other days stay as they are.
    const afternoon: ActivityReportDay = { date: '2026-11-04', type: 'REMOTE', halfDay: true, period: 'AFTERNOON' };
    expect(applyBrush([afternoon, ...halfAbsent], '2026-11-04', 'HALF_ABSENCE')).toEqual([
      ...halfAbsent,
      { date: '2026-11-04', type: 'ABSENCE', halfDay: true, period: 'MORNING' },
      afternoon
    ]);
  });

  it('fills the empty business days within the mission, skipping weekends, holidays and recorded days', () => {
    const recorded: ActivityReportDay[] = [{ date: '2026-11-03', type: 'ABSENCE', halfDay: false }];
    const filled = fillBusinessDays(recorded, 2026, 11, novemberHolidays, 'REMOTE', '2026-11-02', '2026-11-13');

    expect(filled.map(day => day.date)).toEqual([
      '2026-11-02', '2026-11-03', '2026-11-04', '2026-11-05', '2026-11-06',
      '2026-11-09', '2026-11-10', '2026-11-12', '2026-11-13'
    ]);
    expect(filled[1]).toEqual(recorded[0]);
    expect(filled[0]).toEqual({ date: '2026-11-02', type: 'REMOTE', halfDay: false });
    expect(fillBusinessDays([], 2026, 11, novemberHolidays, 'WORKED').length).toBe(20);
  });

  it('adds up worked, on-site, remote and absent days with half days', () => {
    expect(totals([
      { date: '2026-11-02', type: 'ONSITE', halfDay: false },
      { date: '2026-11-03', type: 'REMOTE', halfDay: true },
      { date: '2026-11-04', type: 'ABSENCE', halfDay: true },
      { date: '2026-11-05', type: 'ONSITE', halfDay: true },
      // Worked without saying where: in the days worked, in neither place.
      { date: '2026-11-06', type: 'WORKED', halfDay: false }
    ])).toEqual({ worked: 3, onsite: 1.5, remote: 0.5, absence: 0.5 });
    expect(totals([])).toEqual({ worked: 0, onsite: 0, remote: 0, absence: 0 });
  });

  it('names what a recorded day reads', () => {
    expect(dayState({ date: '2026-11-02', type: 'REMOTE', halfDay: true })).toBe('HALF_REMOTE');
    expect(dayState({ date: '2026-11-02', type: 'WORKED', halfDay: true })).toBe('HALF_WORKED');
    expect(dayState({ date: '2026-11-02', type: 'ABSENCE', halfDay: false })).toBe('ABSENCE');
  });

  it('defaults missing half-day period to morning and orders dayParts morning before afternoon', () => {
    const legacyHalf: ActivityReportDay = { date: '2026-11-05', type: 'REMOTE', halfDay: true };
    expect(applyBrush([legacyHalf], '2026-11-05', 'ONSITE')).toEqual([
      { date: '2026-11-05', type: 'REMOTE', halfDay: true, period: 'MORNING' },
      { date: '2026-11-05', type: 'ONSITE', halfDay: true, period: 'AFTERNOON' }
    ]);

    const parts = dayParts([
      { date: '2026-11-05', type: 'ONSITE', halfDay: true, period: 'AFTERNOON' },
      { date: '2026-11-05', type: 'REMOTE', halfDay: true, period: 'MORNING' },
      { date: '2026-11-06', type: 'WORKED', halfDay: false }
    ], '2026-11-05');
    expect(parts.map(part => part.period)).toEqual(['MORNING', 'AFTERNOON']);

    const ordered = dayParts([
      { date: '2026-11-05', type: 'REMOTE', halfDay: true, period: 'MORNING' },
      { date: '2026-11-05', type: 'ONSITE', halfDay: true, period: 'AFTERNOON' }
    ], '2026-11-05');
    expect(ordered.map(part => part.period)).toEqual(['MORNING', 'AFTERNOON']);
  });
});
