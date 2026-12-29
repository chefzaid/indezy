import { formatCurrency, formatIsoDate, todayIsoDate } from './format';

describe('format utils', () => {
  it('formats currencies with cached formatters and optional fraction digits', () => {
    expect(formatCurrency(650, 'EUR', 'en-GB', 0)).toContain('650');
    expect(formatCurrency(650, 'EUR', 'en-GB', 0)).toContain('€');
    expect(formatCurrency(1234.5, 'USD', 'en-US')).toContain('$1,234.50');
    expect(formatCurrency(100)).toContain('100');
  });

  it('formats ISO dates and returns empty string for nullish input', () => {
    expect(formatIsoDate(null, 'en-GB')).toBe('');
    expect(formatIsoDate(undefined)).toBe('');
    expect(formatIsoDate('2026-07-14', 'en-GB', 'long')).toContain('2026');
    expect(formatIsoDate('2026-07-14', 'fr-FR', 'short')).toContain('2026');
  });

  it('formats local todayIsoDate as YYYY-MM-DD', () => {
    expect(todayIsoDate(new Date(2026, 3, 5))).toBe('2026-04-05');
    expect(todayIsoDate()).toMatch(/^\d{4}-\d{2}-\d{2}$/);
  });
});
