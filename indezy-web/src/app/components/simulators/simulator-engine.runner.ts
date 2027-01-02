import { ChangeDetectorRef, DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import {
  ALL_LEGAL_STATUSES,
  AreArceComparison,
  CORE_COMPARE_STATUSES,
  ComparisonResponse,
  CrossoverResponse,
  ExpensesBreakdown,
  HoldingProjection,
  LeversAnalysis,
  MultiYearProjection,
  MultiYearStep,
  OptimizationObjective,
  OptimizeResponse,
  ReverseTjmResult,
  SimulationInput,
  SimulationResult,
  StaffRoiResult,
  SweepResponse,
  VehicleComparison
} from '../../models';
import { NotificationService } from '../../services/notification/notification.service';
import { SimulatorService } from '../../services/simulator/simulator.service';
import {
  runAreArceSimulation,
  runHoldingSimulation,
  runMultiYearSimulation,
  runReverseSimulation,
  runStaffRoiSimulation,
  runWorkspacePrefill
} from './simulator-advanced-runners.helper';
import type { SimulatorView } from './simulators.component';

export interface SimulatorEngineHost {
  readonly api: SimulatorService;
  readonly notifications: NotificationService;
  readonly cdr: ChangeDetectorRef;
  readonly destroyRef: DestroyRef;
  view: SimulatorView;
  input: SimulationInput;
  monthsPerYear: number;
  daysPerMonth: number;
  showAllStatuses: boolean;
  prefilling: boolean;
  loadingCompare: boolean;
  comparison: ComparisonResponse | null;
  inspectedResult: SimulationResult | null;
  loadingCrossover: boolean;
  crossoverResult: CrossoverResponse | null;
  loadingExpenses: boolean;
  expensesBreakdown: ExpensesBreakdown | null;
  loadingVehicle: boolean;
  vehicleComparison: VehicleComparison | null;
  loadingLab: boolean;
  labResult: SimulationResult | null;
  objective: OptimizationObjective;
  optimizeResult: OptimizeResponse | null;
  loadingSweep: boolean;
  sweepResult: SweepResponse | null;
  leversAnalysis: LeversAnalysis | null;
  loadingHolding: boolean;
  holdingResult: HoldingProjection | null;
  targetNetMonthly: number;
  loadingReverse: boolean;
  reverseResult: ReverseTjmResult | null;
  areHorizonMonths: number;
  loadingAre: boolean;
  areResult: AreArceComparison | null;
  loadingStaff: boolean;
  staffRoiResult: StaffRoiResult | null;
  loadingProjection: boolean;
  multiYearSteps: MultiYearStep[];
  multiYearResult: MultiYearProjection | null;
  scheduleChartsRedraw(): void;
}

/**
 * Coordinates all backend HTTP computation requests and in-flight subscription cancellation
 * extracted from {@link SimulatorsComponent}.
 */
export class SimulatorEngineRunner {
  private compareSub?: Subscription;
  private labSub?: Subscription;
  private optimizeSub?: Subscription;
  private leversSub?: Subscription;
  private sweepSub?: Subscription;
  private crossoverSub?: Subscription;
  private expensesSub?: Subscription;
  private holdingSub?: Subscription;
  private reverseSub?: Subscription;
  private areSub?: Subscription;
  private staffSub?: Subscription;
  private multiYearSub?: Subscription;

  constructor(private readonly host: SimulatorEngineHost) {}

  destroy(): void {
    this.compareSub?.unsubscribe();
    this.labSub?.unsubscribe();
    this.optimizeSub?.unsubscribe();
    this.leversSub?.unsubscribe();
    this.sweepSub?.unsubscribe();
    this.crossoverSub?.unsubscribe();
    this.expensesSub?.unsubscribe();
    this.holdingSub?.unsubscribe();
    this.reverseSub?.unsubscribe();
    this.areSub?.unsubscribe();
    this.staffSub?.unsubscribe();
    this.multiYearSub?.unsubscribe();
  }

  prefillFromWorkspace(): void {
    runWorkspacePrefill(this.host, () => {
      this.runCompare();
      if (this.host.view === 'lab') {
        this.runLab();
      }
    });
  }

  runCompare(): void {
    this.host.loadingCompare = true;
    const statuses = this.host.showAllStatuses ? ALL_LEGAL_STATUSES : CORE_COMPARE_STATUSES;
    this.host.cdr.markForCheck();
    this.compareSub?.unsubscribe();
    this.compareSub = this.host.api.compare(this.host.input, statuses).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: res => {
        this.host.comparison = res;
        this.host.loadingCompare = false;
        if (this.host.inspectedResult) {
          this.host.inspectedResult =
            res.results.find(r => r.status === this.host.inspectedResult?.status) ?? res.results[0] ?? null;
        } else {
          this.host.inspectedResult =
            res.results.find(r => r.status === this.host.input.status) ?? res.results[0] ?? null;
        }
        this.host.cdr.markForCheck();
        this.host.scheduleChartsRedraw();
      },
      error: () => {
        this.host.loadingCompare = false;
        this.host.notifications.error('simulators.computeError');
        this.host.cdr.markForCheck();
      }
    });
  }

  runExpenses(): void {
    this.host.loadingExpenses = true;
    this.host.cdr.markForCheck();
    this.expensesSub?.unsubscribe();
    this.expensesSub = this.host.api.expenses(this.host.input).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: res => {
        this.host.expensesBreakdown = res;
        this.host.loadingExpenses = false;
        this.host.cdr.markForCheck();
      },
      error: () => {
        this.host.loadingExpenses = false;
        this.host.notifications.error('simulators.computeError');
        this.host.cdr.markForCheck();
      }
    });
  }

  runVehicleCompare(): void {
    this.host.loadingVehicle = true;
    this.host.cdr.markForCheck();
    this.host.api.vehicle(this.host.input).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: res => {
        this.host.vehicleComparison = res;
        this.host.loadingVehicle = false;
        this.host.cdr.markForCheck();
      },
      error: () => {
        this.host.loadingVehicle = false;
        this.host.notifications.error('simulators.computeError');
        this.host.cdr.markForCheck();
      }
    });
  }

  runLab(): void {
    this.host.loadingLab = true;
    this.host.cdr.markForCheck();
    this.labSub?.unsubscribe();
    this.labSub = this.host.api.simulate(this.host.input).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: res => {
        this.host.labResult = res;
        this.host.loadingLab = false;
        this.host.cdr.markForCheck();
      },
      error: () => {
        this.host.loadingLab = false;
        this.host.notifications.error('simulators.computeError');
        this.host.cdr.markForCheck();
      }
    });
    this.runLevers();
    this.runSweep();
  }

  runLevers(): void {
    this.leversSub?.unsubscribe();
    this.leversSub = this.host.api.levers(this.host.input).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: res => {
        this.host.leversAnalysis = res;
        this.host.cdr.markForCheck();
      },
      error: () => {
        this.host.leversAnalysis = null;
        this.host.cdr.markForCheck();
      }
    });
  }

  runSweep(): void {
    this.host.loadingSweep = true;
    this.host.cdr.markForCheck();
    this.sweepSub?.unsubscribe();
    this.sweepSub = this.host.api.sweep(this.host.input).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: res => {
        this.host.sweepResult = res;
        this.host.loadingSweep = false;
        this.host.cdr.markForCheck();
        this.host.scheduleChartsRedraw();
      },
      error: () => {
        this.host.loadingSweep = false;
        this.host.cdr.markForCheck();
      }
    });
  }

  runCrossover(): void {
    this.host.loadingCrossover = true;
    this.host.cdr.markForCheck();
    this.crossoverSub?.unsubscribe();
    this.crossoverSub = this.host.api.crossover(this.host.input).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: res => {
        this.host.crossoverResult = res;
        this.host.loadingCrossover = false;
        this.host.cdr.markForCheck();
        this.host.scheduleChartsRedraw();
      },
      error: () => {
        this.host.loadingCrossover = false;
        this.host.notifications.error('simulators.computeError');
        this.host.cdr.markForCheck();
      }
    });
  }

  runAutoOptimize(): void {
    this.host.loadingLab = true;
    this.host.cdr.markForCheck();
    this.labSub?.unsubscribe();
    this.optimizeSub?.unsubscribe();
    this.optimizeSub = this.host.api.optimize(this.host.input, this.host.objective)
      .pipe(takeUntilDestroyed(this.host.destroyRef))
      .subscribe({
        next: res => {
          this.host.optimizeResult = res;
          this.host.labResult = res.optimized;
          this.host.input = {
            ...this.host.input,
            remuneration: {
              ...this.host.input.remuneration,
              salaryShare: res.optimalSalaryShare,
              preferBaremeForDividends: res.optimalBaremeDividends
            }
          };
          this.host.loadingLab = false;
          this.host.notifications.success('simulators.optimizeSuccess');
          this.host.cdr.markForCheck();
        },
        error: () => {
          this.host.loadingLab = false;
          this.host.notifications.error('simulators.computeError');
          this.host.cdr.markForCheck();
        }
      });
  }

  runHolding(): void {
    this.holdingSub?.unsubscribe();
    this.holdingSub = runHoldingSimulation(this.host);
  }

  runReverse(): void {
    this.reverseSub?.unsubscribe();
    this.reverseSub = runReverseSimulation(this.host);
  }

  runAreArce(): void {
    this.areSub?.unsubscribe();
    this.areSub = runAreArceSimulation(this.host);
  }

  runStaffRoi(): void {
    this.staffSub?.unsubscribe();
    this.staffSub = runStaffRoiSimulation(this.host);
  }

  runMultiYear(): void {
    this.multiYearSub?.unsubscribe();
    this.multiYearSub = runMultiYearSimulation(this.host);
  }
}
