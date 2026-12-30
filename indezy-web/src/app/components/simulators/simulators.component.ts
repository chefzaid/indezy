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
import { Subject, Subscription, debounceTime } from 'rxjs';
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
import {
  ALL_LEGAL_STATUSES,
  AiReviewResponse,
  AreArceComparison,
  AreMode,
  CORE_COMPARE_STATUSES,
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
  mapWorkspaceLegalForm,
  resolveLeverTooltipKey
} from './simulator-presets';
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

const VIEWS: readonly SimulatorView[] = ['compare', 'expenses', 'lab', 'holding', 'reverse', 'projection', 'scenarios'];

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
  private optimizeSub?: Subscription;
  private areSub?: Subscription;
  private staffSub?: Subscription;
  private multiYearSub?: Subscription;
  readonly translate = inject(TranslateService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  readonly cdr = inject(ChangeDetectorRef);
  readonly destroyRef = inject(DestroyRef);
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
  readonly vehicleTypes: readonly VehicleType[] = ['CAR', 'MOTORCYCLE', 'MOPED'];
  readonly holdingOpCos: readonly LegalStatus[] = ['SASU_IS', 'EURL_IS'];
  readonly activityYears: readonly number[] = [1, 2, 3, 4, 5, 6, 7, 8];
  readonly areModes: readonly AreMode[] = ['NONE', 'MAINTIEN', 'ARCE'];
  readonly objectives: readonly OptimizationObjective[] = [
    'MAX_NET_CASH',
    'MAX_TOTAL_WEALTH',
    'MAX_NET_SAFE_PROTECTION',
    'MAX_NET_UNDER_ARE'
  ];

  readonly presets: readonly SimulatorPreset[] = SIMULATOR_PRESETS;

  private readonly recompute$ = new Subject<void>();
  private compareSub?: Subscription;
  private labSub?: Subscription;
  private leversSub?: Subscription;
  private sweepSub?: Subscription;
  private crossoverSub?: Subscription;
  private expensesSub?: Subscription;
  private holdingSub?: Subscription;
  private reverseSub?: Subscription;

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
  multiYearSteps: MultiYearStep[] = [
    { yearOffset: 0, status: 'MICRO_BNC', tjm: 550, billedDays: 180, acreEligible: true, areMode: 'NONE' },
    { yearOffset: 1, status: 'SASU_IS', tjm: 620, billedDays: 205, acreEligible: false, areMode: 'MAINTIEN' },
    { yearOffset: 2, status: 'EURL_IS', tjm: 680, billedDays: 210, acreEligible: false, areMode: 'NONE' },
    { yearOffset: 3, status: 'HOLDING_SASU_IS', tjm: 750, billedDays: 210, acreEligible: false, areMode: 'NONE' }
  ];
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

  get activeTabIndex(): number {
    return Math.max(0, VIEWS.indexOf(this.view));
  }

  get annualRevenuePreview(): number {
    return (this.input.tjm || 0) * (this.input.billedDays || 0) + (this.input.forfaitRevenue || 0);
  }

  get estimatedDaysPerMonth(): number {
    return Math.round(((this.input.billedDays || 0) / 12) * 10) / 10;
  }

  get estimatedWeeksOff(): number {
    const offDays = Math.max(0, 253 - (this.input.billedDays || 0));
    return Math.round((offDays / 5) * 10) / 10;
  }

  get householdParts(): number {
    const base = this.input.household.married ? 2 : 1;
    const kids = Math.max(0, this.input.household.children || 0);
    return base + (kids <= 2 ? kids * 0.5 : 1 + (kids - 2));
  }

  get activePasSummary(): PasSummary | null {
    return (this.view === 'lab' ? this.labResult?.pasSummary : this.inspectedResult?.pasSummary) ?? null;
  }

  get activeExpensesBreakdown(): ExpensesBreakdown | null {
    return this.expensesBreakdown ?? (this.view === 'lab' ? this.labResult?.expensesBreakdown : this.inspectedResult?.expensesBreakdown) ?? null;
  }

  openView(view: SimulatorView): void {
    this.onTabChange(Math.max(0, VIEWS.indexOf(view)));
  }

  get isMayEligible(): boolean {
    const st = this.input.status;
    if (st === 'PORTAGE' || st === 'CAE' || st === 'CUMUL_PORTAGE_MICRO') {
      return true;
    }
    const isMicro = st === 'MICRO_BNC' || st === 'MICRO_BNC_CIPAV' || st === 'MICRO_BIC_SERVICES';
    return !isMicro && this.input.remuneration.hasEmployee;
  }

  setMayBudget(amount: number): void {
    const safe = Math.max(0, Number(amount) || 0);
    this.input.optimizations.mayBudgetAnnual = safe;
    this.input.optimizations.mayCseEnabled = safe > 0;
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
      const m = Math.max(1, Math.min(12, this.monthsPerYear || 11));
      this.daysPerMonth = Math.max(0, Math.min(31, Math.round((this.input.billedDays || 0) / m)));
    }
    this.cdr.markForCheck();
  }

  onMonthlyRhythmChange(): void {
    const d = Math.max(0, Math.min(31, Number(this.daysPerMonth) || 0));
    const m = Math.max(1, Math.min(12, Number(this.monthsPerYear) || 1));
    this.input.billedDays = Math.min(365, Math.round(d * m));
    this.scheduleRecompute();
  }

  onYearlyDaysChange(): void {
    const m = Math.max(1, Math.min(12, this.monthsPerYear || 11));
    this.daysPerMonth = Math.max(0, Math.min(31, Math.round((this.input.billedDays || 0) / m)));
    this.scheduleRecompute();
  }

  scheduleRecompute(): void {
    this.recompute$.next();
  }

  alertIcon(severity: ComplianceAlert['severity']): string {
    if (severity === 'RISK' || severity === 'ERROR') {
      return 'error';
    }
    if (severity === 'WARNING' || severity === 'WARN') {
      return 'warning';
    }
    return 'info';
  }

  alertCssClass(severity: ComplianceAlert['severity']): string {
    if (severity === 'RISK' || severity === 'ERROR') {
      return 'sev-risk';
    }
    if (severity === 'WARNING' || severity === 'WARN') {
      return 'sev-warning';
    }
    return 'sev-info';
  }

  get hardwareAmortPreview(): number {
    const purchase = Math.max(0, this.input.expenses.hardwareEquipmentPurchaseHt || 0);
    const years = Math.max(1, Math.min(10, this.input.expenses.hardwareAmortizationYears || 3));
    return Math.round(purchase / years);
  }

  expVal(key: NumericExpenseKey): number {
    const annual = Number(this.input.expenses[key] || 0);
    return this.expensePeriodMode === 'monthly' ? Math.round((annual / 12) * 100) / 100 : annual;
  }

  setExpVal(key: NumericExpenseKey, raw: number): void {
    const v = Math.max(0, Number(raw) || 0);
    (this.input.expenses as unknown as Record<string, number>)[key] =
      this.expensePeriodMode === 'monthly' ? Math.round(v * 12) : v;
    this.scheduleRecompute();
  }

  /** Non-perk deductible operating expenses so the stacked chart and table never double-count perks or savings. */
  pureOperatingExpenses(r: SimulationResult): number {
    return Math.max(0, r.operatingExpenses - r.taxFreePerksAnnual - r.retirementAndSavingsAnnual);
  }

  applySweetSpot(targetGross: number): void {
    const expEst = this.inspectedResult?.operatingExpenses ?? this.labResult?.operatingExpenses ?? 7800;
    const avail = Math.max(1, this.annualRevenuePreview - expEst);
    const budget = targetGross === 0 ? 0 : targetGross * 1.45;
    this.input.remuneration.salaryShare = Math.min(1, Math.max(0, Math.round((budget / avail) * 1000) / 1000));
    this.runLab();
    this.cdr.markForCheck();
  }

  runExpenses(): void {
    this.loadingExpenses = true;
    this.cdr.markForCheck();
    this.expensesSub?.unsubscribe();
    this.expensesSub = this.api.expenses(this.input).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.expensesBreakdown = res;
        this.loadingExpenses = false;
        this.cdr.markForCheck();
      },
      error: () => {
        this.loadingExpenses = false;
        this.notifications.error('simulators.computeError');
        this.cdr.markForCheck();
      }
    });
  }

  runVehicleCompare(): void {
    this.loadingVehicle = true;
    this.cdr.markForCheck();
    this.api.vehicle(this.input).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.vehicleComparison = res;
        this.loadingVehicle = false;
        this.cdr.markForCheck();
      },
      error: () => {
        this.loadingVehicle = false;
        this.notifications.error('simulators.computeError');
        this.cdr.markForCheck();
      }
    });
  }

  ngOnInit(): void {
    this.destroyRef.onDestroy(() => {
      this.chartsController.destroy();
      this.compareSub?.unsubscribe();
      this.labSub?.unsubscribe();
      this.leversSub?.unsubscribe();
      this.sweepSub?.unsubscribe();
      this.crossoverSub?.unsubscribe();
      this.expensesSub?.unsubscribe();
      this.holdingSub?.unsubscribe();
      this.reverseSub?.unsubscribe();
      this.areSub?.unsubscribe();
      this.staffSub?.unsubscribe();
      this.multiYearSub?.unsubscribe();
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
      if (requested && VIEWS.includes(requested)) {
        this.view = requested;
      }
      this.ensureViewLoaded();
      this.cdr.markForCheck();
    });
    this.runCompare();
    this.loadScenarios();
  }

  onTabChange(index: number): void {
    const next = VIEWS[index] ?? 'compare';
    this.view = next;
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: { view: next },
      queryParamsHandling: 'merge',
      replaceUrl: true
    });
    this.ensureViewLoaded();
  }

  private ensureViewLoaded(): void {
    if (this.view === 'expenses' && !this.expensesBreakdown) {
      this.runExpenses();
    } else if (this.view === 'lab' && !this.labResult) {
      this.runLab();
    } else if (this.view === 'holding' && !this.holdingResult) {
      this.runHolding();
    } else if (this.view === 'reverse') {
      if (!this.reverseResult) {
        this.runReverse();
      }
      if (!this.areResult) {
        this.runAreArce();
      }
      if (!this.staffRoiResult) {
        this.runStaffRoi();
      }
    } else if (this.view === 'projection' && !this.multiYearResult) {
      this.runMultiYear();
    }
  }

  applyPreset(preset: SimulatorPreset): void {
    this.selectedPresetId = preset.id;
    this.input = preset.apply(defaultSimulationInput(this.input.taxYear));
    this.daysPerMonth = Math.round((this.input.billedDays || 0) / Math.max(1, this.monthsPerYear));
    this.optimizeResult = null;
    this.expensesBreakdown = null;
    this.runCompare();
    if (this.view === 'expenses' || this.showInlineExpenses) {
      this.runExpenses();
    }
    if (this.view === 'lab') {
      this.runLab();
    } else if (this.view === 'holding') {
      this.runHolding();
    } else if (this.view === 'reverse') {
      this.runReverse();
      this.runAreArce();
      this.runStaffRoi();
    }
    this.cdr.markForCheck();
  }

  prefillFromWorkspace(): void {
    this.prefilling = true;
    this.cdr.markForCheck();
    this.api.prefill().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: p => {
        this.prefilling = false;
        const hasWorkspaceExpenses = (p.annualExpenses || 0) > 0;
        this.input = {
          ...this.input,
          tjm: p.tjm || this.input.tjm,
          billedDays: p.billedDays || this.input.billedDays,
          vatOptIn: !p.vatExempt,
          status: mapWorkspaceLegalForm(p.legalForm) ?? this.input.status,
          expenses: {
            ...this.input.expenses,
            accountant: hasWorkspaceExpenses ? 0 : this.input.expenses.accountant,
            bankAndInsurance: hasWorkspaceExpenses ? 0 : this.input.expenses.bankAndInsurance,
            cfe: hasWorkspaceExpenses ? 0 : this.input.expenses.cfe,
            saasAndHardware: hasWorkspaceExpenses ? 0 : this.input.expenses.saasAndHardware,
            travelAndMeals: hasWorkspaceExpenses ? 0 : this.input.expenses.travelAndMeals,
            otherDeductible: p.annualExpenses || this.input.expenses.otherDeductible,
            kmPerYear: p.kmPerYear || 0,
            vehicleHorsepower: p.vehicleHorsepower || 5,
            vehicleElectric: p.vehicleElectric
          },
          remuneration: {
            ...this.input.remuneration,
            accidentWorkRate: p.accidentWorkRate || 1.0
          }
        };
        this.daysPerMonth = Math.max(0, Math.min(31, Math.round((this.input.billedDays || 0) / Math.max(1, this.monthsPerYear))));
        this.notifications.success('simulators.prefillSuccess');
        this.runCompare();
        if (this.view === 'lab') {
          this.runLab();
        }
        this.cdr.markForCheck();
      },
      error: () => {
        this.prefilling = false;
        this.notifications.error('simulators.prefillError');
        this.cdr.markForCheck();
      }
    });
  }

  runCompare(): void {
    this.loadingCompare = true;
    const statuses = this.showAllStatuses ? ALL_LEGAL_STATUSES : CORE_COMPARE_STATUSES;
    this.cdr.markForCheck();
    this.compareSub?.unsubscribe();
    this.compareSub = this.api.compare(this.input, statuses).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.comparison = res;
        this.loadingCompare = false;
        if (this.inspectedResult) {
          this.inspectedResult = res.results.find(r => r.status === this.inspectedResult?.status) ?? res.results[0] ?? null;
        } else {
          this.inspectedResult = res.results.find(r => r.status === this.input.status) ?? res.results[0] ?? null;
        }
        this.cdr.markForCheck();
        this.scheduleChartsRedraw();
      },
      error: () => {
        this.loadingCompare = false;
        this.notifications.error('simulators.computeError');
        this.cdr.markForCheck();
      }
    });
  }

  toggleChartTable(): void {
    this.showChartTable = !this.showChartTable;
    this.cdr.markForCheck();
    if (!this.showChartTable) {
      this.scheduleChartsRedraw();
    }
  }

  private scheduleChartsRedraw(): void {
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
    this.loadingLab = true;
    this.cdr.markForCheck();
    this.labSub?.unsubscribe();
    this.labSub = this.api.simulate(this.input).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.labResult = res;
        this.loadingLab = false;
        this.cdr.markForCheck();
      },
      error: () => {
        this.loadingLab = false;
        this.notifications.error('simulators.computeError');
        this.cdr.markForCheck();
      }
    });
    this.runLevers();
    this.runSweep();
  }

  runLevers(): void {
    this.leversSub?.unsubscribe();
    this.leversSub = this.api.levers(this.input).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.leversAnalysis = res;
        this.cdr.markForCheck();
      },
      error: () => {
        this.leversAnalysis = null;
        this.cdr.markForCheck();
      }
    });
  }

  runSweep(): void {
    this.loadingSweep = true;
    this.cdr.markForCheck();
    this.sweepSub?.unsubscribe();
    this.sweepSub = this.api.sweep(this.input).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.sweepResult = res;
        this.loadingSweep = false;
        this.cdr.markForCheck();
        this.scheduleChartsRedraw();
      },
      error: () => {
        this.loadingSweep = false;
        this.cdr.markForCheck();
      }
    });
  }

  toggleCrossover(): void {
    this.showCrossover = !this.showCrossover;
    if (this.showCrossover) {
      this.runCrossover();
    }
    this.cdr.markForCheck();
  }

  runCrossover(): void {
    this.loadingCrossover = true;
    this.cdr.markForCheck();
    this.crossoverSub?.unsubscribe();
    this.crossoverSub = this.api.crossover(this.input).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.crossoverResult = res;
        this.loadingCrossover = false;
        this.cdr.markForCheck();
        this.scheduleChartsRedraw();
      },
      error: () => {
        this.loadingCrossover = false;
        this.notifications.error('simulators.computeError');
        this.cdr.markForCheck();
      }
    });
  }

  applyRecommendedLever(lever: RecommendedLever): void {
    const [section, field] = lever.fieldKey.split('.');
    if (section === 'optimizations' && field) {
      (this.input.optimizations as unknown as Record<string, number>)[field] = lever.suggestedAmount;
      if (field === 'mayBudgetAnnual' || field === 'mayCseAmount') {
        this.input.optimizations.mayCseEnabled = lever.suggestedAmount > 0;
      }
    } else if (section === 'expenses' && field) {
      (this.input.expenses as unknown as Record<string, number>)[field] = lever.suggestedAmount;
      if (this.expensesBreakdown || this.view === 'expenses' || this.showInlineExpenses) {
        this.runExpenses();
      }
    }
    this.notifications.success('simulators.lab.leverApplied');
    this.runLab();
    this.runCompare();
    this.cdr.markForCheck();
  }

  runAutoOptimize(): void {
    this.loadingLab = true;
    this.cdr.markForCheck();
    this.labSub?.unsubscribe();
    this.optimizeSub?.unsubscribe();
    this.optimizeSub = this.api.optimize(this.input, this.objective).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.optimizeResult = res;
        this.labResult = res.optimized;
        this.input = {
          ...this.input,
          remuneration: {
            ...this.input.remuneration,
            salaryShare: res.optimalSalaryShare,
            preferBaremeForDividends: res.optimalBaremeDividends
          }
        };
        this.loadingLab = false;
        this.notifications.success('simulators.optimizeSuccess');
        this.cdr.markForCheck();
      },
      error: () => {
        this.loadingLab = false;
        this.notifications.error('simulators.computeError');
        this.cdr.markForCheck();
      }
    });
  }

  runHolding(): void {
    this.loadingHolding = true;
    this.cdr.markForCheck();
    this.holdingSub?.unsubscribe();
    this.holdingSub = this.api.holding(this.input).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.holdingResult = res;
        this.loadingHolding = false;
        this.cdr.markForCheck();
      },
      error: () => {
        this.loadingHolding = false;
        this.notifications.error('simulators.computeError');
        this.cdr.markForCheck();
      }
    });
  }

  runReverse(): void {
    this.loadingReverse = true;
    this.cdr.markForCheck();
    this.reverseSub?.unsubscribe();
    this.reverseSub = this.api.reverse(this.input, this.targetNetMonthly).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.reverseResult = res;
        this.loadingReverse = false;
        this.cdr.markForCheck();
      },
      error: () => {
        this.loadingReverse = false;
        this.notifications.error('simulators.computeError');
        this.cdr.markForCheck();
      }
    });
  }

  runAreArce(): void {
    this.loadingAre = true;
    const effectiveInput: SimulationInput = {
      ...this.input,
      remuneration: {
        ...this.input.remuneration,
        areDailyAmount: this.input.remuneration.areDailyAmount > 0 ? this.input.remuneration.areDailyAmount : 75,
        areRemainingDays: this.input.remuneration.areRemainingDays > 0 ? this.input.remuneration.areRemainingDays : 540
      }
    };
    this.cdr.markForCheck();
    this.areSub?.unsubscribe();
    this.areSub = this.api.areArce(effectiveInput, this.areHorizonMonths).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.areResult = res;
        this.loadingAre = false;
        this.cdr.markForCheck();
      },
      error: () => {
        this.loadingAre = false;
        this.notifications.error('simulators.computeError');
        this.cdr.markForCheck();
      }
    });
  }

  runStaffRoi(): void {
    this.loadingStaff = true;
    const effectiveInput: SimulationInput = {
      ...this.input,
      remuneration: {
        ...this.input.remuneration,
        hasEmployee: true,
        employeeAnnualGross: this.input.remuneration.employeeAnnualGross > 0 ? this.input.remuneration.employeeAnnualGross : 6000
      }
    };
    this.cdr.markForCheck();
    this.staffSub?.unsubscribe();
    this.staffSub = this.api.staffRoi(effectiveInput).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.staffRoiResult = res;
        this.loadingStaff = false;
        this.cdr.markForCheck();
      },
      error: () => {
        this.loadingStaff = false;
        this.notifications.error('simulators.computeError');
        this.cdr.markForCheck();
      }
    });
  }

  addProjectionYear(): void {
    if (this.multiYearSteps.length >= 10) {
      return;
    }
    const last = this.multiYearSteps[this.multiYearSteps.length - 1];
    this.multiYearSteps = [
      ...this.multiYearSteps,
      {
        yearOffset: this.multiYearSteps.length,
        status: last?.status ?? 'SASU_IS',
        tjm: last?.tjm ?? this.input.tjm,
        billedDays: last?.billedDays ?? this.input.billedDays,
        acreEligible: false,
        areMode: 'NONE'
      }
    ];
    this.cdr.markForCheck();
  }

  removeProjectionYear(index: number): void {
    if (this.multiYearSteps.length <= 2) {
      return;
    }
    this.multiYearSteps = this.multiYearSteps
      .filter((_, i) => i !== index)
      .map((step, i) => ({ ...step, yearOffset: i }));
    this.cdr.markForCheck();
  }

  runMultiYear(): void {
    this.loadingProjection = true;
    this.cdr.markForCheck();
    this.multiYearSub?.unsubscribe();
    this.multiYearSub = this.api.project(this.input, this.multiYearSteps).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.multiYearResult = res;
        this.loadingProjection = false;
        this.cdr.markForCheck();
      },
      error: () => {
        this.loadingProjection = false;
        this.notifications.error('simulators.computeError');
        this.cdr.markForCheck();
      }
    });
  }

  loadScenarios(): void {
    this.scenariosCoordinator.loadScenarios();
  }

  saveScenario(): void {
    this.scenariosCoordinator.saveScenario();
  }

  loadScenarioIntoEditor(scenario: SimulationScenario): void {
    this.scenariosCoordinator.loadScenarioIntoEditor(scenario);
  }

  toggleFavorite(scenario: SimulationScenario): void {
    this.scenariosCoordinator.toggleFavorite(scenario);
  }

  deleteScenario(scenario: SimulationScenario): void {
    this.scenariosCoordinator.deleteScenario(scenario);
  }

  toggleDiffSelection(id: number): void {
    this.scenariosCoordinator.toggleDiffSelection(id);
  }

  exportScenarioPdf(scenario: SimulationScenario): void {
    this.scenariosCoordinator.exportScenarioPdf(scenario);
  }

  exportScenarioCsv(scenario: SimulationScenario): void {
    this.scenariosCoordinator.exportScenarioCsv(scenario);
  }

  runAiReview(scenario: SimulationScenario): void {
    this.scenariosCoordinator.runAiReview(scenario);
  }

  statusLabel(status: LegalStatus): string {
    return this.translate.instant(`simulators.statuses.${status}`);
  }

  /** Maps a backend optimization lever/delta code to its detailed i18n tooltip key. */
  leverTooltipKey(code: string): string {
    return resolveLeverTooltipKey(code);
  }
}
