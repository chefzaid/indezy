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
import { mapWorkspaceLegalForm } from './simulator-presets';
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
    this.host.prefilling = true;
    this.host.cdr.markForCheck();
    this.host.api.prefill().pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: p => {
        this.host.prefilling = false;
        const hasWorkspaceExpenses = (p.annualExpenses || 0) > 0;
        this.host.input = {
          ...this.host.input,
          tjm: p.tjm || this.host.input.tjm,
          billedDays: p.billedDays || this.host.input.billedDays,
          vatOptIn: !p.vatExempt,
          status: mapWorkspaceLegalForm(p.legalForm) ?? this.host.input.status,
          expenses: {
            ...this.host.input.expenses,
            accountant: hasWorkspaceExpenses ? 0 : this.host.input.expenses.accountant,
            bankAndInsurance: hasWorkspaceExpenses ? 0 : this.host.input.expenses.bankAndInsurance,
            cfe: hasWorkspaceExpenses ? 0 : this.host.input.expenses.cfe,
            saasAndHardware: hasWorkspaceExpenses ? 0 : this.host.input.expenses.saasAndHardware,
            travelAndMeals: hasWorkspaceExpenses ? 0 : this.host.input.expenses.travelAndMeals,
            otherDeductible: p.annualExpenses || this.host.input.expenses.otherDeductible,
            kmPerYear: p.kmPerYear || 0,
            vehicleHorsepower: p.vehicleHorsepower || 5,
            vehicleElectric: p.vehicleElectric
          },
          remuneration: {
            ...this.host.input.remuneration,
            accidentWorkRate: p.accidentWorkRate || 1.0
          }
        };
        this.host.daysPerMonth = Math.max(
          0,
          Math.min(31, Math.round((this.host.input.billedDays || 0) / Math.max(1, this.host.monthsPerYear)))
        );
        this.host.notifications.success('simulators.prefillSuccess');
        this.runCompare();
        if (this.host.view === 'lab') {
          this.runLab();
        }
        this.host.cdr.markForCheck();
      },
      error: () => {
        this.host.prefilling = false;
        this.host.notifications.error('simulators.prefillError');
        this.host.cdr.markForCheck();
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
    this.host.loadingHolding = true;
    this.host.cdr.markForCheck();
    this.holdingSub?.unsubscribe();
    this.holdingSub = this.host.api.holding(this.host.input).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: res => {
        this.host.holdingResult = res;
        this.host.loadingHolding = false;
        this.host.cdr.markForCheck();
      },
      error: () => {
        this.host.loadingHolding = false;
        this.host.notifications.error('simulators.computeError');
        this.host.cdr.markForCheck();
      }
    });
  }

  runReverse(): void {
    this.host.loadingReverse = true;
    this.host.cdr.markForCheck();
    this.reverseSub?.unsubscribe();
    this.reverseSub = this.host.api.reverse(this.host.input, this.host.targetNetMonthly)
      .pipe(takeUntilDestroyed(this.host.destroyRef))
      .subscribe({
        next: res => {
          this.host.reverseResult = res;
          this.host.loadingReverse = false;
          this.host.cdr.markForCheck();
        },
        error: () => {
          this.host.loadingReverse = false;
          this.host.notifications.error('simulators.computeError');
          this.host.cdr.markForCheck();
        }
      });
  }

  runAreArce(): void {
    this.host.loadingAre = true;
    const effectiveInput: SimulationInput = {
      ...this.host.input,
      remuneration: {
        ...this.host.input.remuneration,
        areDailyAmount: this.host.input.remuneration.areDailyAmount > 0 ? this.host.input.remuneration.areDailyAmount : 75,
        areRemainingDays: this.host.input.remuneration.areRemainingDays > 0 ? this.host.input.remuneration.areRemainingDays : 540
      }
    };
    this.host.cdr.markForCheck();
    this.areSub?.unsubscribe();
    this.areSub = this.host.api.areArce(effectiveInput, this.host.areHorizonMonths)
      .pipe(takeUntilDestroyed(this.host.destroyRef))
      .subscribe({
        next: res => {
          this.host.areResult = res;
          this.host.loadingAre = false;
          this.host.cdr.markForCheck();
        },
        error: () => {
          this.host.loadingAre = false;
          this.host.notifications.error('simulators.computeError');
          this.host.cdr.markForCheck();
        }
      });
  }

  runStaffRoi(): void {
    this.host.loadingStaff = true;
    const effectiveInput: SimulationInput = {
      ...this.host.input,
      remuneration: {
        ...this.host.input.remuneration,
        hasEmployee: true,
        employeeAnnualGross: this.host.input.remuneration.employeeAnnualGross > 0
          ? this.host.input.remuneration.employeeAnnualGross
          : 6000
      }
    };
    this.host.cdr.markForCheck();
    this.staffSub?.unsubscribe();
    this.staffSub = this.host.api.staffRoi(effectiveInput).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: res => {
        this.host.staffRoiResult = res;
        this.host.loadingStaff = false;
        this.host.cdr.markForCheck();
      },
      error: () => {
        this.host.loadingStaff = false;
        this.host.notifications.error('simulators.computeError');
        this.host.cdr.markForCheck();
      }
    });
  }

  runMultiYear(): void {
    this.host.loadingProjection = true;
    this.host.cdr.markForCheck();
    this.multiYearSub?.unsubscribe();
    this.multiYearSub = this.host.api.project(this.host.input, this.host.multiYearSteps)
      .pipe(takeUntilDestroyed(this.host.destroyRef))
      .subscribe({
        next: res => {
          this.host.multiYearResult = res;
          this.host.loadingProjection = false;
          this.host.cdr.markForCheck();
        },
        error: () => {
          this.host.loadingProjection = false;
          this.host.notifications.error('simulators.computeError');
          this.host.cdr.markForCheck();
        }
      });
  }
}
