import { ComplianceAlert, SimulationResult } from '../../models';

/** Maps a fiscal compliance alert severity to its Material icon name. */
export function simulatorAlertIcon(severity: ComplianceAlert['severity']): string {
  if (severity === 'RISK' || severity === 'ERROR') {
    return 'error';
  }
  if (severity === 'WARNING' || severity === 'WARN') {
    return 'warning';
  }
  return 'info';
}

/** Maps a fiscal compliance alert severity to its CSS modifier class. */
export function simulatorAlertCssClass(severity: ComplianceAlert['severity']): string {
  if (severity === 'RISK' || severity === 'ERROR') {
    return 'sev-risk';
  }
  if (severity === 'WARNING' || severity === 'WARN') {
    return 'sev-warning';
  }
  return 'sev-info';
}

/** Non-perk deductible operating expenses so stacked charts and tables never double-count perks or savings. */
export function pureOperatingExpenses(r: SimulationResult): number {
  return Math.max(0, r.operatingExpenses - r.taxFreePerksAnnual - r.retirementAndSavingsAnnual);
}
