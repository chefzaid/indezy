import {
  AreMode,
  ExpensesBreakdown,
  LegalStatus,
  OptimizationObjective,
  PasSummary,
  RecommendedLever,
  SimulationInput,
  SimulationResult
} from '../../models';
import { VehicleType } from '../../models/expense.models';
import { SimulatorPreset } from './simulator-presets';
import { applyLeverSelection, applyPresetToSimulation } from './simulator-work-rhythm.helper';
import { SimulatorViewRunners, recomputeActiveSimulatorView } from './simulator-view-orchestrator.helper';
import type { SimulatorView } from './simulators.component';

export const SIMULATOR_VIEWS: readonly SimulatorView[] = [
  'compare', 'expenses', 'lab', 'holding', 'reverse', 'projection', 'scenarios'
];
export const SIMULATOR_VEHICLE_TYPES: readonly VehicleType[] = ['CAR', 'MOTORCYCLE', 'MOPED'];
export const SIMULATOR_HOLDING_OPCOS: readonly LegalStatus[] = ['SASU_IS', 'EURL_IS'];
export const SIMULATOR_ACTIVITY_YEARS: readonly number[] = [1, 2, 3, 4, 5, 6, 7, 8];
export const SIMULATOR_ARE_MODES: readonly AreMode[] = ['NONE', 'MAINTIEN', 'ARCE'];
export const SIMULATOR_OBJECTIVES: readonly OptimizationObjective[] = [
  'MAX_NET_CASH',
  'MAX_TOTAL_WEALTH',
  'MAX_NET_SAFE_PROTECTION',
  'MAX_NET_UNDER_ARE'
];

export function resolveActiveSimulatorTabIndex(view: SimulatorView): number {
  return Math.max(0, SIMULATOR_VIEWS.indexOf(view));
}

export function resolveSimulatorViewByIndex(index: number): SimulatorView {
  return SIMULATOR_VIEWS[index] ?? 'compare';
}

export function resolveActivePasSummary(
  view: SimulatorView,
  labResult: SimulationResult | null,
  inspectedResult: SimulationResult | null
): PasSummary | null {
  return (view === 'lab' ? labResult?.pasSummary : inspectedResult?.pasSummary) ?? null;
}

export function resolveActiveExpensesBreakdown(
  view: SimulatorView,
  expensesBreakdown: ExpensesBreakdown | null,
  labResult: SimulationResult | null,
  inspectedResult: SimulationResult | null
): ExpensesBreakdown | null {
  return expensesBreakdown ?? (view === 'lab' ? labResult?.expensesBreakdown : inspectedResult?.expensesBreakdown) ?? null;
}

export interface SimulatorExpensesStateHost {
  view: SimulatorView;
  input: SimulationInput;
  selectedPresetId: string | null;
  monthsPerYear: number;
  daysPerMonth: number;
  showInlineExpenses: boolean;
  optimizeResult: unknown;
  expensesBreakdown: ExpensesBreakdown | null;
  runCompare(): void;
  runExpenses(): void;
  runLab(): void;
}

export function applyPresetState(
  host: SimulatorExpensesStateHost,
  preset: SimulatorPreset,
  runners: SimulatorViewRunners
): void {
  host.selectedPresetId = preset.id;
  const applied = applyPresetToSimulation(preset, host.input.taxYear, host.monthsPerYear);
  host.input = applied.input;
  host.daysPerMonth = applied.daysPerMonth;
  host.optimizeResult = null;
  host.expensesBreakdown = null;
  host.runCompare();
  recomputeActiveSimulatorView(host.view, host.showInlineExpenses, runners);
}

export function applyRecommendedLeverState(host: SimulatorExpensesStateHost, lever: RecommendedLever): void {
  const expenseChanged = applyLeverSelection(host.input, lever);
  if (expenseChanged && (host.expensesBreakdown || host.view === 'expenses' || host.showInlineExpenses)) {
    host.runExpenses();
  }
  host.runLab();
  host.runCompare();
}
