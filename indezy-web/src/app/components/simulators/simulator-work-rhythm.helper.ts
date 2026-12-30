import { RecommendedLever, SimulationInput, defaultSimulationInput } from '../../models';
import { SimulatorPreset } from './simulator-presets';
import { applyRecommendedLeverToInput, computeSweetSpotSalaryShare } from './simulator-input-state.helper';

/** Clamps and converts annual billed days into an integer days-per-month rhythm. */
export function computeDaysPerMonth(billedDays: number, monthsPerYear: number): number {
  const months = Math.max(1, Math.min(12, monthsPerYear || 11));
  return Math.max(0, Math.min(31, Math.round((billedDays || 0) / months)));
}

/** Clamps monthly rhythm inputs into an annual billed-days count capped at 365. */
export function computeAnnualBilledDays(daysPerMonth: number, monthsPerYear: number): number {
  const days = Math.max(0, Math.min(31, Number(daysPerMonth) || 0));
  const months = Math.max(1, Math.min(12, Number(monthsPerYear) || 1));
  return Math.min(365, Math.round(days * months));
}

/** Applies a May CSE annual budget onto the simulation input. */
export function applyMayBudgetToInput(input: SimulationInput, amount: number): void {
  const safe = Math.max(0, Number(amount) || 0);
  input.optimizations.mayBudgetAnnual = safe;
  input.optimizations.mayCseEnabled = safe > 0;
}

/** Builds a fresh simulation input from a preset and returns the matching monthly days count. */
export function applyPresetToSimulation(
  preset: SimulatorPreset,
  taxYear: number,
  monthsPerYear: number
): { input: SimulationInput; daysPerMonth: number } {
  const input = preset.apply(defaultSimulationInput(taxYear));
  const daysPerMonth = Math.round((input.billedDays || 0) / Math.max(1, monthsPerYear));
  return { input, daysPerMonth };
}

/** Updates the remuneration salary share for a target gross sweet spot. */
export function applySweetSpotToInput(
  input: SimulationInput,
  annualRevenuePreview: number,
  operatingExpensesEstimate: number,
  targetGross: number
): void {
  input.remuneration.salaryShare = computeSweetSpotSalaryShare(annualRevenuePreview, operatingExpensesEstimate, targetGross);
}

/** Applies a recommended optimization lever and returns whether expenses should be recomputed. */
export function applyLeverSelection(input: SimulationInput, lever: RecommendedLever): boolean {
  return applyRecommendedLeverToInput(input, lever);
}
