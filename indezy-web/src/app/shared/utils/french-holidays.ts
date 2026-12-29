/** Computes Easter Sunday for a Gregorian year (Anonymous Gregorian algorithm). */
export function computeEasterDate(year: number): Date {
  const a = year % 19;
  const b = Math.floor(year / 100);
  const c = year % 100;
  const d = Math.floor(b / 4);
  const e = b % 4;
  const f = Math.floor((b + 8) / 25);
  const g = Math.floor((b - f + 1) / 3);
  const h = (19 * a + b - d - g + 15) % 30;
  const i = Math.floor(c / 4);
  const k = c % 4;
  const l = (32 + 2 * e + 2 * i - h - k) % 7;
  const m = Math.floor((a + 11 * h + 22 * l) / 451);
  const month = Math.floor((h + l - 7 * m + 114) / 31) - 1;
  const day = ((h + l - 7 * m + 114) % 31) + 1;
  return new Date(year, month, day);
}

/** Returns the 11 French national public holidays for a calendar year. */
export function getFrenchPublicHolidays(year: number): Date[] {
  const easter = computeEasterDate(year);

  const easterMonday = new Date(easter);
  easterMonday.setDate(easterMonday.getDate() + 1);

  const ascension = new Date(easter);
  ascension.setDate(ascension.getDate() + 39);

  const whitMonday = new Date(easter);
  whitMonday.setDate(whitMonday.getDate() + 50);

  return [
    new Date(year, 0, 1),   // New Year
    easterMonday,
    new Date(year, 4, 1),   // Labour Day
    new Date(year, 4, 8),   // Victory Day
    ascension,
    whitMonday,
    new Date(year, 6, 14),  // Bastille Day
    new Date(year, 7, 15),  // Assumption
    new Date(year, 10, 1),  // All Saints
    new Date(year, 10, 11), // Armistice
    new Date(year, 11, 25)  // Christmas
  ];
}

/** Counts Monday–Friday business days in a calendar year excluding French public holidays. */
export function countFrenchBusinessDays(year: number): number {
  const start = new Date(year, 0, 1);
  const end = new Date(year, 11, 31);
  let businessDays = 0;

  for (const current = new Date(start); current <= end; current.setDate(current.getDate() + 1)) {
    const day = current.getDay();
    if (day !== 0 && day !== 6) {
      businessDays++;
    }
  }

  let holidaysOnBusinessDays = 0;
  for (const holiday of getFrenchPublicHolidays(year)) {
    const day = holiday.getDay();
    if (day !== 0 && day !== 6) {
      holidaysOnBusinessDays++;
    }
  }

  return businessDays - holidaysOnBusinessDays;
}
