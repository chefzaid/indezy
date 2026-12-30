import { LegalStatus, MultiYearStep, RecommendedLever, SimulationInput } from '../../models';
import { ExpensePeriodMode, NumericExpenseKey } from './simulator-expenses-tab.component';

/** Default 4-year status trajectory used by the Simulators Multi-Year Projection tab. */
export function defaultMultiYearSteps(): MultiYearStep[] {
  return [
    { yearOffset: 0, status: 'MICRO_BNC', tjm: 550, billedDays: 180, acreEligible: true, areMode: 'NONE' },
    { yearOffset: 1, status: 'SASU_IS', tjm: 620, billedDays: 205, acreEligible: false, areMode: 'MAINTIEN' },
    { yearOffset: 2, status: 'EURL_IS', tjm: 680, billedDays: 210, acreEligible: false, areMode: 'NONE' },
    { yearOffset: 3, status: 'HOLDING_SASU_IS', tjm: 750, billedDays: 210, acreEligible: false, areMode: 'NONE' }
  ];
}

export function computeAnnualRevenuePreview(input: SimulationInput): number {
  return (input.tjm || 0) * (input.billedDays || 0) + (input.forfaitRevenue || 0);
}

export function computeEstimatedDaysPerMonth(billedDays: number | undefined): number {
  return Math.round(((billedDays || 0) / 12) * 10) / 10;
}

export function computeEstimatedWeeksOff(billedDays: number | undefined): number {
  const offDays = Math.max(0, 253 - (billedDays || 0));
  return Math.round((offDays / 5) * 10) / 10;
}

export function computeHouseholdParts(input: SimulationInput): number {
  const base = input.household.married ? 2 : 1;
  const kids = Math.max(0, input.household.children || 0);
  return base + (kids <= 2 ? kids * 0.5 : 1 + (kids - 2));
}

export function isStatusMayEligible(status: LegalStatus, hasEmployee: boolean): boolean {
  if (status === 'PORTAGE' || status === 'CAE' || status === 'CUMUL_PORTAGE_MICRO') {
    return true;
  }
  const isMicro = status === 'MICRO_BNC' || status === 'MICRO_BNC_CIPAV' || status === 'MICRO_BIC_SERVICES';
  return !isMicro && hasEmployee;
}

export function computeHardwareAmortPreview(input: SimulationInput): number {
  const purchase = Math.max(0, input.expenses.hardwareEquipmentPurchaseHt || 0);
  const years = Math.max(1, Math.min(10, input.expenses.hardwareAmortizationYears || 3));
  return Math.round(purchase / years);
}

export function readExpensePeriodValue(
  input: SimulationInput,
  key: NumericExpenseKey,
  mode: ExpensePeriodMode
): number {
  const annual = Number(input.expenses[key] || 0);
  return mode === 'monthly' ? Math.round((annual / 12) * 100) / 100 : annual;
}

export function writeExpensePeriodValue(
  input: SimulationInput,
  key: NumericExpenseKey,
  raw: number,
  mode: ExpensePeriodMode
): void {
  const safe = Math.max(0, Number(raw) || 0);
  (input.expenses as unknown as Record<string, number>)[key] =
    mode === 'monthly' ? Math.round(safe * 12) : safe;
}

export function computeSweetSpotSalaryShare(annualRevenue: number, operatingExpenses: number, targetGross: number): number {
  const avail = Math.max(1, annualRevenue - operatingExpenses);
  const budget = targetGross === 0 ? 0 : targetGross * 1.45;
  return Math.min(1, Math.max(0, Math.round((budget / avail) * 1000) / 1000));
}

/** Applies a recommended optimization/expense lever to {@code input}; returns whether an expense field changed. */
export function applyRecommendedLeverToInput(input: SimulationInput, lever: RecommendedLever): boolean {
  const [section, field] = lever.fieldKey.split('.');
  if (section === 'optimizations' && field) {
    (input.optimizations as unknown as Record<string, number>)[field] = lever.suggestedAmount;
    if (field === 'mayBudgetAnnual' || field === 'mayCseAmount') {
      input.optimizations.mayCseEnabled = lever.suggestedAmount > 0;
    }
    return false;
  }
  if (section === 'expenses' && field) {
    (input.expenses as unknown as Record<string, number>)[field] = lever.suggestedAmount;
    return true;
  }
  return false;
}

export function appendProjectionYear(steps: MultiYearStep[], input: SimulationInput): MultiYearStep[] {
  if (steps.length >= 10) {
    return steps;
  }
  const last = steps[steps.length - 1];
  return [
    ...steps,
    {
      yearOffset: steps.length,
      status: last?.status ?? 'SASU_IS',
      tjm: last?.tjm ?? input.tjm,
      billedDays: last?.billedDays ?? input.billedDays,
      acreEligible: false,
      areMode: 'NONE'
    }
  ];
}

export function removeProjectionYearAt(steps: MultiYearStep[], index: number): MultiYearStep[] {
  if (steps.length <= 2) {
    return steps;
  }
  return steps
    .filter((_, i) => i !== index)
    .map((step, i) => ({ ...step, yearOffset: i }));
}
