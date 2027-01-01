import {
  ChangeDetectionStrategy,
  ChangeDetectorRef,
  Component,
  DestroyRef,
  ElementRef,
  OnInit,
  ViewChild,
  inject
} from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { Subject, debounceTime } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { MatTabsModule } from '@angular/material/tabs';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { SimulatorViewRunners, ensureSimulatorViewData } from './simulator-view-orchestrator.helper';
import * as simState from './simulator-expenses-state.helper';
import * as simInput from './simulator-input-state.helper';
import * as simRhythm from './simulator-work-rhythm.helper';
import {
  ALL_LEGAL_STATUSES,
  AiReviewResponse,
  AreArceComparison,
  AreMode,
  ComparisonResponse,
  ComplianceAlert,
  CrossoverResponse,
  ExpensesBreakdown,
  HoldingProjection,
  LegalStatus,
  LeversAnalysis,
  MultiYearProjection,
  MultiYearStep,
  OptimizationObjective,
  OptimizeResponse,
  PasSummary,
  RecommendedLever,
  ReverseTjmResult,
  SimulationInput,
  SimulationResult,
  SimulationScenario,
  StaffRoiResult,
  SweepResponse,
  TAX_ZONE_REGIMES,
  VehicleComparison,
  defaultSimulationInput
} from '../../models';
import { VehicleType } from '../../models/expense.models';
import { SimulatorService } from '../../services/simulator/simulator.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import {
  SIMULATOR_PRESETS,
  SimulatorPreset,
  resolveLeverTooltipKey
} from './simulator-presets';
import { pureOperatingExpenses, simulatorAlertCssClass, simulatorAlertIcon } from './simulator-alerts.util';
import { SimulatorEngineRunner } from './simulator-engine.runner';
import { SimulatorScenariosCoordinator } from './simulator-scenarios.coordinator';
import { SimulatorChartsController } from './simulator-charts.controller';
import { SimulatorCompareTabComponent } from './simulator-compare-tab.component';
import { ExpensePeriodMode, NumericExpenseKey, SimulatorExpensesTabComponent } from './simulator-expenses-tab.component';
import { SimulatorLabTabComponent } from './simulator-lab-tab.component';
import { SimulatorHoldingTabComponent } from './simulator-holding-tab.component';
import { SimulatorReverseTabComponent } from './simulator-reverse-tab.component';
import { SimulatorProjectionTabComponent } from './simulator-projection-tab.component';
import { SimulatorScenariosTabComponent } from './simulator-scenarios-tab.component';

export type { ExpensePeriodMode } from './simulator-expenses-tab.component';
export type SimulatorView = 'compare' | 'expenses' | 'lab' | 'holding' | 'reverse' | 'projection' | 'scenarios';
export type DisclosureTier = 'essential' | 'optimized' | 'expert';
export type WorkRhythmMode = 'year' | 'month';

@Component({
  selector: 'app-simulators',
  imports: [
    DecimalPipe,
    FormsModule,
    MatButtonModule,
    MatButtonToggleModule,
    MatCardModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressSpinnerModule,
    MatSelectModule,
    MatTabsModule,
    MatTooltipModule,
    TranslateModule,
    PageHeaderComponent,
    SimulatorCompareTabComponent,
    SimulatorExpensesTabComponent,
    SimulatorLabTabComponent,
    SimulatorHoldingTabComponent,
    SimulatorReverseTabComponent,
    SimulatorProjectionTabComponent,
    SimulatorScenariosTabComponent
  ],
  templateUrl: './simulators.component.html',
  styleUrls: ['./simulators.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class SimulatorsComponent implements OnInit {
  readonly api = inject(SimulatorService);
  readonly notifications = inject(NotificationService);
  readonly confirm = inject(ConfirmDialogService);
  readonly translate = inject(TranslateService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  readonly cdr = inject(ChangeDetectorRef);
  readonly destroyRef = inject(DestroyRef);
  private readonly engineRunner = new SimulatorEngineRunner(this);
  private readonly scenariosCoordinator = new SimulatorScenariosCoordinator(this);
  private readonly chartsController = new SimulatorChartsController(this);

  @ViewChild(SimulatorCompareTabComponent) private compareTab?: SimulatorCompareTabComponent;
  @ViewChild(SimulatorLabTabComponent) private labTab?: SimulatorLabTabComponent;
  private compareChartOverride?: ElementRef<HTMLCanvasElement>;
  private crossoverChartOverride?: ElementRef<HTMLCanvasElement>;
  private sweepChartOverride?: ElementRef<HTMLCanvasElement>;

  get compareChartRef(): ElementRef<HTMLCanvasElement> | undefined {
    return this.compareChartOverride ?? this.compareTab?.compareChartRef;
  }

  set compareChartRef(ref: ElementRef<HTMLCanvasElement> | undefined) {
    this.compareChartOverride = ref;
  }

  get crossoverChartRef(): ElementRef<HTMLCanvasElement> | undefined {
    return this.crossoverChartOverride ?? this.compareTab?.crossoverChartRef;
  }

  set crossoverChartRef(ref: ElementRef<HTMLCanvasElement> | undefined) {
    this.crossoverChartOverride = ref;
  }

  get sweepChartRef(): ElementRef<HTMLCanvasElement> | undefined {
    return this.sweepChartOverride ?? this.labTab?.sweepChartRef;
  }

  set sweepChartRef(ref: ElementRef<HTMLCanvasElement> | undefined) {
    this.sweepChartOverride = ref;
  }

  readonly allStatuses = ALL_LEGAL_STATUSES;
  readonly taxZones = TAX_ZONE_REGIMES;
  readonly vehicleTypes: readonly VehicleType[] = simState.SIMULATOR_VEHICLE_TYPES;
  readonly holdingOpCos: readonly LegalStatus[] = simState.SIMULATOR_HOLDING_OPCOS;
  readonly activityYears: readonly number[] = simState.SIMULATOR_ACTIVITY_YEARS;
  readonly areModes: readonly AreMode[] = simState.SIMULATOR_ARE_MODES;
  readonly objectives: readonly OptimizationObjective[] = simState.SIMULATOR_OBJECTIVES;

  readonly presets: readonly SimulatorPreset[] = SIMULATOR_PRESETS;

  private readonly recompute$ = new Subject<void>();

  view: SimulatorView = 'compare';
  disclosureTier: DisclosureTier = 'essential';
  workRhythmMode: WorkRhythmMode = 'year';
  expensePeriodMode: ExpensePeriodMode = 'annual';
  daysPerMonth = 19;
  monthsPerYear = 11;
  showPasPanel = false;
  showInlineExpenses = false;
  showAllStatuses = false;
  showChartTable = false;

  input: SimulationInput = defaultSimulationInput(2026);
  selectedPresetId: string | null = null;

  // Compare, Expenses & Lab state
  loadingCompare = false;
  comparison: ComparisonResponse | null = null;
  inspectedResult: SimulationResult | null = null;
  showCrossover = false;
  loadingCrossover = false;
  crossoverResult: CrossoverResponse | null = null;

  loadingExpenses = false;
  expensesBreakdown: ExpensesBreakdown | null = null;
  loadingVehicle = false;
  vehicleComparison: VehicleComparison | null = null;

  loadingLab = false;
  labResult: SimulationResult | null = null;
  objective: OptimizationObjective = 'MAX_TOTAL_WEALTH';
  optimizeResult: OptimizeResponse | null = null;
  loadingSweep = false;
  sweepResult: SweepResponse | null = null;
  leversAnalysis: LeversAnalysis | null = null;

  // Holding state
  loadingHolding = false;
  holdingResult: HoldingProjection | null = null;

  // Reverse TJM, ARE/ARCE & Staff ROI state
  targetNetMonthly = 5000;
  loadingReverse = false;
  reverseResult: ReverseTjmResult | null = null;
  areHorizonMonths = 24;
  loadingAre = false;
  areResult: AreArceComparison | null = null;
  loadingStaff = false;
  staffRoiResult: StaffRoiResult | null = null;

  // Multi-Year Trajectory state
  loadingProjection = false;
  multiYearSteps: MultiYearStep[] = simInput.defaultMultiYearSteps();
  multiYearResult: MultiYearProjection | null = null;

  // Saved Scenarios, Diff & AI Review state
  scenarios: SimulationScenario[] = [];
  loadingScenarios = false;
  savingScenario = false;
  scenarioName = '';
  scenarioDescription = '';
  editingScenarioId: number | null = null;
  editingScenarioVersion: number | undefined;
  editingScenarioFavorite = false;
  selectedDiffIds: number[] = [];
  diffResults: { scenario: SimulationScenario; result: SimulationResult }[] = [];
  exportingId: number | null = null;
  aiLoadingId: number | null = null;
  aiReview: AiReviewResponse | null = null;
  aiReviewScenarioName = '';
  prefilling = false;

  get activeTabIndex(): number { return simState.resolveActiveSimulatorTabIndex(this.view); }
  get annualRevenuePreview(): number { return simInput.computeAnnualRevenuePreview(this.input); }
  get estimatedDaysPerMonth(): number { return simInput.computeEstimatedDaysPerMonth(this.input.billedDays); }
  get estimatedWeeksOff(): number { return simInput.computeEstimatedWeeksOff(this.input.billedDays); }
  get householdParts(): number { return simInput.computeHouseholdParts(this.input); }
  get activePasSummary(): PasSummary | null { return simState.resolveActivePasSummary(this.view, this.labResult, this.inspectedResult); }
  get activeExpensesBreakdown(): ExpensesBreakdown | null {
    return simState.resolveActiveExpensesBreakdown(this.view, this.expensesBreakdown, this.labResult, this.inspectedResult);
  }
  openView(view: SimulatorView): void { this.onTabChange(simState.resolveActiveSimulatorTabIndex(view)); }
  get isMayEligible(): boolean { return simInput.isStatusMayEligible(this.input.status, this.input.remuneration.hasEmployee); }

  setMayBudget(amount: number): void {
    simRhythm.applyMayBudgetToInput(this.input, amount);
    this.scheduleRecompute();
  }

  toggleInlineExpenses(): void {
    this.showInlineExpenses = !this.showInlineExpenses;
    if (this.showInlineExpenses && !this.expensesBreakdown) {
      this.runExpenses();
    }
    this.cdr.markForCheck();
  }

  setWorkRhythmMode(mode: WorkRhythmMode): void {
    this.workRhythmMode = mode;
    if (mode === 'month') {
      this.daysPerMonth = simRhythm.computeDaysPerMonth(this.input.billedDays, this.monthsPerYear);
    }
    this.cdr.markForCheck();
  }

  onMonthlyRhythmChange(): void {
    this.input.billedDays = simRhythm.computeAnnualBilledDays(this.daysPerMonth, this.monthsPerYear);
    this.scheduleRecompute();
  }

  onYearlyDaysChange(): void {
    this.daysPerMonth = simRhythm.computeDaysPerMonth(this.input.billedDays, this.monthsPerYear);
    this.scheduleRecompute();
  }

  scheduleRecompute(): void { this.recompute$.next(); }
  alertIcon(severity: ComplianceAlert['severity']): string { return simulatorAlertIcon(severity); }
  alertCssClass(severity: ComplianceAlert['severity']): string { return simulatorAlertCssClass(severity); }
  get hardwareAmortPreview(): number { return simInput.computeHardwareAmortPreview(this.input); }
  expVal(key: NumericExpenseKey): number { return simInput.readExpensePeriodValue(this.input, key, this.expensePeriodMode); }

  setExpVal(key: NumericExpenseKey, raw: number): void {
    simInput.writeExpensePeriodValue(this.input, key, raw, this.expensePeriodMode);
    this.scheduleRecompute();
  }

  /** Non-perk deductible operating expenses so the stacked chart and table never double-count perks or savings. */
  pureOperatingExpenses(r: SimulationResult): number { return pureOperatingExpenses(r); }

  applySweetSpot(targetGross: number): void {
    const expEst = this.inspectedResult?.operatingExpenses ?? this.labResult?.operatingExpenses ?? 7800;
    simRhythm.applySweetSpotToInput(this.input, this.annualRevenuePreview, expEst, targetGross);
    this.runLab();
    this.cdr.markForCheck();
  }

  runExpenses(): void {
    this.engineRunner.runExpenses();
  }

  runVehicleCompare(): void {
    this.engineRunner.runVehicleCompare();
  }

  ngOnInit(): void {
    this.destroyRef.onDestroy(() => {
      this.chartsController.destroy();
      this.engineRunner.destroy();
    });
    this.recompute$.pipe(debounceTime(250), takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      this.runCompare();
      if (this.view === 'expenses' || this.showInlineExpenses) {
        this.runExpenses();
      }
      if (this.view === 'lab') {
        this.runLab();
      } else if (this.view === 'holding') {
        this.runHolding();
      }
    });
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      const requested = params.get('view') as SimulatorView | null;
      if (requested && simState.SIMULATOR_VIEWS.includes(requested)) {
        this.view = requested;
      }
      this.ensureViewLoaded();
      this.cdr.markForCheck();
    });
    this.runCompare();
    this.loadScenarios();
  }

  onTabChange(index: number): void {
    const next = simState.resolveSimulatorViewByIndex(index);
    this.view = next;
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: { view: next },
      queryParamsHandling: 'merge',
      replaceUrl: true
    });
    this.ensureViewLoaded();
  }

  private get viewRunners(): SimulatorViewRunners {
    return {
      runExpenses: (): void => this.runExpenses(),
      runLab: (): void => this.runLab(),
      runHolding: (): void => this.runHolding(),
      runReverse: (): void => this.runReverse(),
      runAreArce: (): void => this.runAreArce(),
      runStaffRoi: (): void => this.runStaffRoi(),
      runMultiYear: (): void => this.runMultiYear()
    };
  }

  private ensureViewLoaded(): void {
    ensureSimulatorViewData(this.view, this, this.viewRunners);
  }

  applyPreset(preset: SimulatorPreset): void {
    simState.applyPresetState(this, preset, this.viewRunners);
    this.cdr.markForCheck();
  }

  prefillFromWorkspace(): void {
    this.engineRunner.prefillFromWorkspace();
  }

  runCompare(): void {
    this.engineRunner.runCompare();
  }

  toggleChartTable(): void {
    this.showChartTable = !this.showChartTable;
    this.cdr.markForCheck();
    if (!this.showChartTable) {
      this.scheduleChartsRedraw();
    }
  }

  scheduleChartsRedraw(): void {
    this.chartsController.scheduleRedraw();
  }

  inspectRow(result: SimulationResult): void {
    this.inspectedResult = result;
    this.cdr.markForCheck();
  }

  toggleAllStatuses(): void {
    this.showAllStatuses = !this.showAllStatuses;
    this.runCompare();
  }

  runLab(): void {
    this.engineRunner.runLab();
  }

  runLevers(): void {
    this.engineRunner.runLevers();
  }

  runSweep(): void {
    this.engineRunner.runSweep();
  }

  toggleCrossover(): void {
    this.showCrossover = !this.showCrossover;
    if (this.showCrossover) {
      this.runCrossover();
    }
    this.cdr.markForCheck();
  }

  runCrossover(): void {
    this.engineRunner.runCrossover();
  }

  applyRecommendedLever(lever: RecommendedLever): void {
    simState.applyRecommendedLeverState(this, lever);
    this.notifications.success('simulators.lab.leverApplied');
    this.cdr.markForCheck();
  }

  runAutoOptimize(): void { this.engineRunner.runAutoOptimize(); }
  runHolding(): void { this.engineRunner.runHolding(); }
  runReverse(): void { this.engineRunner.runReverse(); }
  runAreArce(): void { this.engineRunner.runAreArce(); }
  runStaffRoi(): void { this.engineRunner.runStaffRoi(); }

  addProjectionYear(): void {
    const next = simInput.appendProjectionYear(this.multiYearSteps, this.input);
    if (next !== this.multiYearSteps) {
      this.multiYearSteps = next;
      this.cdr.markForCheck();
    }
  }

  removeProjectionYear(index: number): void {
    const next = simInput.removeProjectionYearAt(this.multiYearSteps, index);
    if (next !== this.multiYearSteps) {
      this.multiYearSteps = next;
      this.cdr.markForCheck();
    }
  }

  runMultiYear(): void { this.engineRunner.runMultiYear(); }
  loadScenarios(): void { this.scenariosCoordinator.loadScenarios(); }
  saveScenario(): void { this.scenariosCoordinator.saveScenario(); }
  loadScenarioIntoEditor(scenario: SimulationScenario): void { this.scenariosCoordinator.loadScenarioIntoEditor(scenario); }
  toggleFavorite(scenario: SimulationScenario): void { this.scenariosCoordinator.toggleFavorite(scenario); }
  deleteScenario(scenario: SimulationScenario): void { this.scenariosCoordinator.deleteScenario(scenario); }
  toggleDiffSelection(id: number): void { this.scenariosCoordinator.toggleDiffSelection(id); }
  exportScenarioPdf(scenario: SimulationScenario): void { this.scenariosCoordinator.exportScenarioPdf(scenario); }
  exportScenarioCsv(scenario: SimulationScenario): void { this.scenariosCoordinator.exportScenarioCsv(scenario); }
  runAiReview(scenario: SimulationScenario): void { this.scenariosCoordinator.runAiReview(scenario); }
  statusLabel(status: LegalStatus): string { return this.translate.instant(`simulators.statuses.${status}`); }
  leverTooltipKey(code: string): string { return resolveLeverTooltipKey(code); }
}
