import { countKey } from './count-key';

describe('countKey', () => {
  it('takes the singular for one, the form of today for none where there is one, else the plural', () => {
    expect(countKey('dashboard.charts.daysLate', 1)).toBe('dashboard.charts.daysLateOne');
    expect(countKey('dashboard.charts.daysLate', 2)).toBe('dashboard.charts.daysLate');
    expect(countKey('dashboard.charts.daysLate', 0)).toBe('dashboard.charts.daysLate');
    expect(countKey('dashboard.charts.endsInDays', 0, true)).toBe('dashboard.charts.endsInDaysToday');
    expect(countKey('dashboard.charts.endsInDays', 1, true)).toBe('dashboard.charts.endsInDaysOne');
    expect(countKey('dashboard.charts.endsInDays', null, true)).toBe('dashboard.charts.endsInDays');
  });
});
