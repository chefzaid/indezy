export type SimulatorViewKey =
  | 'compare'
  | 'expenses'
  | 'lab'
  | 'holding'
  | 'reverse'
  | 'projection'
  | 'scenarios';

export interface SimulatorViewState {
  expensesBreakdown: unknown;
  labResult: unknown;
  holdingResult: unknown;
  reverseResult: unknown;
  areResult: unknown;
  staffRoiResult: unknown;
  multiYearResult: unknown;
  showInlineExpenses: boolean;
}

export interface SimulatorViewRunners {
  runExpenses: () => void;
  runLab: () => void;
  runHolding: () => void;
  runReverse: () => void;
  runAreArce: () => void;
  runStaffRoi: () => void;
  runMultiYear: () => void;
}

/** Triggers lazy calculations needed when entering a simulator tab. */
export function ensureSimulatorViewData(
  view: SimulatorViewKey,
  state: SimulatorViewState,
  runners: SimulatorViewRunners
): void {
  if (view === 'expenses' && !state.expensesBreakdown) {
    runners.runExpenses();
  } else if (view === 'lab' && !state.labResult) {
    runners.runLab();
  } else if (view === 'holding' && !state.holdingResult) {
    runners.runHolding();
  } else if (view === 'reverse') {
    if (!state.reverseResult) {
      runners.runReverse();
    }
    if (!state.areResult) {
      runners.runAreArce();
    }
    if (!state.staffRoiResult) {
      runners.runStaffRoi();
    }
  } else if (view === 'projection' && !state.multiYearResult) {
    runners.runMultiYear();
  }
}

/** Recomputes active tab data after applying a preset or major parameter reset. */
export function recomputeActiveSimulatorView(
  view: SimulatorViewKey,
  showInlineExpenses: boolean,
  runners: SimulatorViewRunners
): void {
  if (view === 'expenses' || showInlineExpenses) {
    runners.runExpenses();
  }
  if (view === 'lab') {
    runners.runLab();
  } else if (view === 'holding') {
    runners.runHolding();
  } else if (view === 'reverse') {
    runners.runReverse();
    runners.runAreArce();
    runners.runStaffRoi();
  }
}
