import { pureOperatingExpenses, simulatorAlertCssClass, simulatorAlertIcon } from './simulator-alerts.util';
import { SimulationResult } from '../../models';

describe('simulator-alerts.util', () => {
  it('maps compliance alert severities to Material icons', () => {
    expect(simulatorAlertIcon('RISK')).toBe('error');
    expect(simulatorAlertIcon('ERROR')).toBe('error');
    expect(simulatorAlertIcon('WARNING')).toBe('warning');
    expect(simulatorAlertIcon('WARN')).toBe('warning');
    expect(simulatorAlertIcon('INFO')).toBe('info');
  });

  it('maps compliance alert severities to CSS classes', () => {
    expect(simulatorAlertCssClass('RISK')).toBe('sev-risk');
    expect(simulatorAlertCssClass('ERROR')).toBe('sev-risk');
    expect(simulatorAlertCssClass('WARNING')).toBe('sev-warning');
    expect(simulatorAlertCssClass('WARN')).toBe('sev-warning');
    expect(simulatorAlertCssClass('INFO')).toBe('sev-info');
  });

  it('subtracts tax-free perks and retirement savings from operating expenses clamped at zero', () => {
    const r = {
      operatingExpenses: 12000,
      taxFreePerksAnnual: 2500,
      retirementAndSavingsAnnual: 3000
    } as SimulationResult;
    expect(pureOperatingExpenses(r)).toBe(6500);
    expect(pureOperatingExpenses({ ...r, operatingExpenses: 4000 })).toBe(0);
  });
});
