import { ChangeDetectorRef } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import {
  ExpensesBreakdown,
  MultiYearStep,
  RecommendedLever,
  SimulationInput,
  SimulationResult
} from '../../models';
import { NotificationService } from '../../services/notification/notification.service';
import { SimulatorPreset } from './simulator-presets';
import * as simInput from './simulator-input-state.helper';
import * as simRhythm from './simulator-work-rhythm.helper';
import * as simState from './simulator-expenses-state.helper';
import { SimulatorViewRunners } from './simulator-view-orchestrator.helper';
import { NumericExpenseKey } from './simulator-expenses-tab.component';
import type { SimulatorView, WorkRhythmMode } from './simulators.component';

export interface SimulatorControlsHost extends simState.SimulatorExpensesStateHost {
  readonly cdr: ChangeDetectorRef;
  readonly router: Router;
  readonly route: ActivatedRoute;
  readonly notifications: NotificationService;
  input: SimulationInput;
  view: SimulatorView;
  workRhythmMode: WorkRhythmMode;
  daysPerMonth: number;
  monthsPerYear: number;
  expensePeriodMode: 'annual' | 'monthly';
  showInlineExpenses: boolean;
  expensesBreakdown: ExpensesBreakdown | null;
  inspectedResult: SimulationResult | null;
  labResult: SimulationResult | null;
  showChartTable: boolean;
  showAllStatuses: boolean;
  showCrossover: boolean;
  multiYearSteps: MultiYearStep[];
  readonly annualRevenuePreview: number;
  scheduleRecompute(): void;
  ensureViewLoaded(): void;
  runCompare(): void;
  runExpenses(): void;
  runLab(): void;
  runCrossover(): void;
  scheduleChartsRedraw(): void;
}

/**
 * Interactive UI control handlers (work rhythm, May budget, inline expenses, sweet spots,
 * view switching, presets, levers, and multi-year steps) extracted from {@link SimulatorsComponent}.
 */
export class SimulatorControlsHelper {
  constructor(private readonly host: SimulatorControlsHost) {}

  setMayBudget(amount: number): void {
    simRhythm.applyMayBudgetToInput(this.host.input, amount);
    this.host.scheduleRecompute();
  }

  toggleInlineExpenses(): void {
    this.host.showInlineExpenses = !this.host.showInlineExpenses;
    if (this.host.showInlineExpenses && !this.host.expensesBreakdown) {
      this.host.runExpenses();
    }
    this.host.cdr.markForCheck();
  }

  setWorkRhythmMode(mode: WorkRhythmMode): void {
    this.host.workRhythmMode = mode;
    if (mode === 'month') {
      this.host.daysPerMonth = simRhythm.computeDaysPerMonth(this.host.input.billedDays, this.host.monthsPerYear);
    }
    this.host.cdr.markForCheck();
  }

  onMonthlyRhythmChange(): void {
    this.host.input.billedDays = simRhythm.computeAnnualBilledDays(this.host.daysPerMonth, this.host.monthsPerYear);
    this.host.scheduleRecompute();
  }

  onYearlyDaysChange(): void {
    this.host.daysPerMonth = simRhythm.computeDaysPerMonth(this.host.input.billedDays, this.host.monthsPerYear);
    this.host.scheduleRecompute();
  }

  setExpVal(key: NumericExpenseKey, raw: number): void {
    simInput.writeExpensePeriodValue(this.host.input, key, raw, this.host.expensePeriodMode);
    this.host.scheduleRecompute();
  }

  applySweetSpot(targetGross: number): void {
    const expEst = this.host.inspectedResult?.operatingExpenses ?? this.host.labResult?.operatingExpenses ?? 7800;
    simRhythm.applySweetSpotToInput(this.host.input, this.host.annualRevenuePreview, expEst, targetGross);
    this.host.runLab();
    this.host.cdr.markForCheck();
  }

  onTabChange(index: number): void {
    const next = simState.resolveSimulatorViewByIndex(index);
    this.host.view = next;
    void this.host.router.navigate([], {
      relativeTo: this.host.route,
      queryParams: { view: next },
      queryParamsHandling: 'merge',
      replaceUrl: true
    });
    this.host.ensureViewLoaded();
  }

  applyPreset(preset: SimulatorPreset, runners: SimulatorViewRunners): void {
    simState.applyPresetState(this.host, preset, runners);
    this.host.cdr.markForCheck();
  }

  toggleChartTable(): void {
    this.host.showChartTable = !this.host.showChartTable;
    this.host.cdr.markForCheck();
    if (!this.host.showChartTable) {
      this.host.scheduleChartsRedraw();
    }
  }

  inspectRow(result: SimulationResult): void {
    this.host.inspectedResult = result;
    this.host.cdr.markForCheck();
  }

  toggleAllStatuses(): void {
    this.host.showAllStatuses = !this.host.showAllStatuses;
    this.host.runCompare();
  }

  toggleCrossover(): void {
    this.host.showCrossover = !this.host.showCrossover;
    if (this.host.showCrossover) {
      this.host.runCrossover();
    }
    this.host.cdr.markForCheck();
  }

  applyRecommendedLever(lever: RecommendedLever): void {
    simState.applyRecommendedLeverState(this.host, lever);
    this.host.notifications.success('simulators.lab.leverApplied');
    this.host.cdr.markForCheck();
  }

  addProjectionYear(): void {
    const next = simInput.appendProjectionYear(this.host.multiYearSteps, this.host.input);
    if (next !== this.host.multiYearSteps) {
      this.host.multiYearSteps = next;
      this.host.cdr.markForCheck();
    }
  }

  removeProjectionYear(index: number): void {
    const next = simInput.removeProjectionYearAt(this.host.multiYearSteps, index);
    if (next !== this.host.multiYearSteps) {
      this.host.multiYearSteps = next;
      this.host.cdr.markForCheck();
    }
  }
}
