import { computeEasterDate, countFrenchBusinessDays, getFrenchPublicHolidays } from './french-holidays';

describe('french-holidays utils', () => {
  it('computes Easter Sunday and the 11 French public holidays for a year', () => {
    const easter2026 = computeEasterDate(2026);
    expect(easter2026.getFullYear()).toBe(2026);
    expect(easter2026.getMonth()).toBe(3); // April
    expect(easter2026.getDate()).toBe(5);

    const holidays = getFrenchPublicHolidays(2026);
    expect(holidays.length).toBe(11);
  });

  it('counts business days in 2026 excluding weekday French public holidays', () => {
    // 2026: 261 weekdays, 9 weekday holidays (15 Aug & 1 Nov fall on weekends)
    expect(countFrenchBusinessDays(2026)).toBe(252);
  });
});
