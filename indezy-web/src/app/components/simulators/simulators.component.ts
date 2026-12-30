import { HttpErrorResponse } from '@angular/common/http';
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
import { Subject, Subscription, debounceTime, forkJoin } from 'rxjs';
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
import { saveBlob } from '../../shared/utils/download-file';
import {
  SIMULATOR_PRESETS,
  SimulatorPreset,
  mapWorkspaceLegalForm,
  resolveLeverTooltipKey
} from './simulator-presets';
import {
  drawSimulatorCompareChart,
  drawSimulatorCrossoverChart,
  drawSimulatorSweepChart
} from './simulator-charts';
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
  private readonly api = inject(SimulatorService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private optimizeSub?: Subscription;
  private aiReviewSub?: Subscription;
  private areSub?: Subscription;
  private staffSub?: Subscription;
  private multiYearSub?: Subscription;
  private deletingScenarioIds = new Set<number>();
  private togglingFavoriteIds = new Set<number>();
  private readonly translate = inject(TranslateService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly cdr = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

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
  private resizeObserver: ResizeObserver | null = null;
  private compareSub?: Subscription;
  private labSub?: Subscription;
  private leversSub?: Subscription;
  private sweepSub?: Subscription;
  private crossoverSub?: Subscription;
  private expensesSub?: Subscription;
  private holdingSub?: Subscription;
  private reverseSub?: Subscription;
  private diffSub?: Subscription;
  private chartsRedrawTimer: ReturnType<typeof setTimeout> | null = null;
  private destroyed = false;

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
      this.destroyed = true;
      if (this.chartsRedrawTimer !== null) {
        clearTimeout(this.chartsRedrawTimer);
        this.chartsRedrawTimer = null;
      }
      this.resizeObserver?.disconnect();
      this.resizeObserver = null;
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
      this.diffSub?.unsubscribe();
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
    if (this.chartsRedrawTimer !== null) {
      clearTimeout(this.chartsRedrawTimer);
    }
    this.chartsRedrawTimer = setTimeout(() => {
      this.chartsRedrawTimer = null;
      if (this.destroyed) {
        return;
      }
      if (!this.showChartTable) {
        this.drawCompareChart();
        if (this.crossoverResult) {
          this.drawCrossoverChart();
        }
      }
      if (this.sweepResult) {
        this.drawSweepChart();
      }
      this.observeChartsResize();
    }, 0);
  }

  private observeChartsResize(): void {
    if (typeof ResizeObserver === 'undefined') {
      return;
    }
    this.resizeObserver?.disconnect();
    const targets = [
      this.compareChartRef?.nativeElement,
      this.crossoverChartRef?.nativeElement,
      this.sweepChartRef?.nativeElement
    ].filter((el): el is HTMLCanvasElement => Boolean(el));
    if (!targets.length) {
      this.resizeObserver = null;
      return;
    }
    this.resizeObserver = new ResizeObserver(() => {
      if (!this.showChartTable) {
        this.drawCompareChart();
        if (this.crossoverResult) {
          this.drawCrossoverChart();
        }
      }
      if (this.sweepResult) {
        this.drawSweepChart();
      }
    });
    targets.forEach(el => this.resizeObserver!.observe(el));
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
    this.loadingScenarios = true;
    this.cdr.markForCheck();
    this.api.listScenarios().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: list => {
        this.scenarios = list;
        this.loadingScenarios = false;
        this.cdr.markForCheck();
      },
      error: () => {
        this.loadingScenarios = false;
        this.cdr.markForCheck();
      }
    });
  }

  saveScenario(): void {
    if (this.savingScenario) {
      return;
    }
    const trimmed = this.scenarioName.trim();
    if (!trimmed) {
      this.notifications.error('simulators.scenarios.nameRequired');
      return;
    }
    this.savingScenario = true;
    this.cdr.markForCheck();
    const request = {
      name: trimmed,
      description: this.scenarioDescription.trim() || null,
      taxYear: this.input.taxYear,
      favorite: this.editingScenarioId ? this.editingScenarioFavorite : false,
      input: this.input,
      version: this.editingScenarioVersion
    };
    const obs$ = this.editingScenarioId
      ? this.api.updateScenario(this.editingScenarioId, request)
      : this.api.createScenario(request);
    obs$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: saved => {
        this.savingScenario = false;
        this.editingScenarioId = saved.id;
        this.editingScenarioVersion = saved.version;
        this.editingScenarioFavorite = Boolean(saved.favorite);
        this.notifications.success('simulators.scenarios.saved');
        this.loadScenarios();
      },
      error: (err: HttpErrorResponse) => {
        this.savingScenario = false;
        if (err?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.loadScenarios();
        } else {
          this.notifications.error('simulators.scenarios.saveError');
        }
        this.cdr.markForCheck();
      }
    });
  }

  loadScenarioIntoEditor(scenario: SimulationScenario): void {
    this.input = structuredClone(scenario.input);
    this.scenarioName = scenario.name;
    this.scenarioDescription = scenario.description ?? '';
    this.editingScenarioId = scenario.id;
    this.editingScenarioVersion = scenario.version;
    this.editingScenarioFavorite = Boolean(scenario.favorite);
    this.notifications.success('simulators.scenarios.loaded');
    this.runCompare();
    this.runLab();
    this.cdr.markForCheck();
  }

  toggleFavorite(scenario: SimulationScenario): void {
    if (this.togglingFavoriteIds.has(scenario.id)) {
      return;
    }
    this.togglingFavoriteIds.add(scenario.id);
    this.api.updateScenario(scenario.id, {
      name: scenario.name,
      description: scenario.description,
      taxYear: scenario.taxYear,
      favorite: !scenario.favorite,
      input: scenario.input,
      version: scenario.version
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: saved => {
        this.togglingFavoriteIds.delete(scenario.id);
        if (this.editingScenarioId === scenario.id) {
          this.editingScenarioFavorite = Boolean(saved?.favorite ?? !scenario.favorite);
          if (saved?.version !== undefined) {
            this.editingScenarioVersion = saved.version;
          }
        }
        this.loadScenarios();
      },
      error: (err: HttpErrorResponse) => {
        this.togglingFavoriteIds.delete(scenario.id);
        if (err?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.loadScenarios();
        } else {
          this.notifications.error('simulators.scenarios.saveError');
        }
      }
    });
  }

  deleteScenario(scenario: SimulationScenario): void {
    if (this.deletingScenarioIds.has(scenario.id)) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'simulators.scenarios.deleteConfirm',
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.deletingScenarioIds.has(scenario.id)) {
        return;
      }
      this.deletingScenarioIds.add(scenario.id);
      this.api.deleteScenario(scenario.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.deletingScenarioIds.delete(scenario.id);
          if (this.editingScenarioId === scenario.id) {
            this.editingScenarioId = null;
            this.editingScenarioVersion = undefined;
            this.editingScenarioFavorite = false;
          }
          this.selectedDiffIds = this.selectedDiffIds.filter(id => id !== scenario.id);
          this.scenarios = this.scenarios.filter(s => s.id !== scenario.id);
          this.refreshDiff();
          this.notifications.success('simulators.scenarios.deleted');
          this.loadScenarios();
        },
        error: () => {
          this.deletingScenarioIds.delete(scenario.id);
          this.notifications.error('simulators.scenarios.deleteError');
        }
      });
    });
  }

  toggleDiffSelection(id: number): void {
    if (this.selectedDiffIds.includes(id)) {
      this.selectedDiffIds = this.selectedDiffIds.filter(v => v !== id);
    } else if (this.selectedDiffIds.length < 4) {
      this.selectedDiffIds = [...this.selectedDiffIds, id];
    }
    this.refreshDiff();
  }

  private refreshDiff(): void {
    this.diffSub?.unsubscribe();
    const chosen = this.scenarios.filter(s => this.selectedDiffIds.includes(s.id));
    if (chosen.length < 2) {
      this.diffResults = [];
      this.cdr.markForCheck();
      return;
    }
    this.diffSub = forkJoin(chosen.map(s => this.api.simulate(s.input)))
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: results => {
          this.diffResults = chosen.map((scenario, idx) => ({ scenario, result: results[idx] }));
          this.cdr.markForCheck();
        },
        error: () => {
          this.diffResults = [];
          this.notifications.error('simulators.computeError');
          this.cdr.markForCheck();
        }
      });
  }

  exportScenarioPdf(scenario: SimulationScenario): void {
    if (this.exportingId !== null) {
      return;
    }
    this.exportingId = scenario.id;
    const lang = this.translate.getCurrentLang() === 'en' ? 'EN' : 'FR';
    this.cdr.markForCheck();
    this.api.exportPdf(scenario.id, lang).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => {
        this.exportingId = null;
        saveBlob(blob, `indezy-simulation-${scenario.id}.pdf`);
        this.cdr.markForCheck();
      },
      error: () => {
        this.exportingId = null;
        this.notifications.error('simulators.scenarios.exportError');
        this.cdr.markForCheck();
      }
    });
  }

  exportScenarioCsv(scenario: SimulationScenario): void {
    if (this.exportingId !== null) {
      return;
    }
    this.exportingId = scenario.id;
    this.cdr.markForCheck();
    this.api.exportCsv(scenario.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => {
        this.exportingId = null;
        saveBlob(blob, `indezy-simulation-${scenario.id}.csv`);
        this.cdr.markForCheck();
      },
      error: () => {
        this.exportingId = null;
        this.notifications.error('simulators.scenarios.exportError');
        this.cdr.markForCheck();
      }
    });
  }

  runAiReview(scenario: SimulationScenario): void {
    if (this.aiLoadingId !== null) {
      return;
    }
    this.aiLoadingId = scenario.id;
    this.aiReview = null;
    this.aiReviewScenarioName = scenario.name;
    this.cdr.markForCheck();
    this.aiReviewSub?.unsubscribe();
    this.aiReviewSub = this.api.aiReview(scenario.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: review => {
        this.aiReview = review;
        this.aiLoadingId = null;
        this.cdr.markForCheck();
      },
      error: () => {
        this.aiLoadingId = null;
        this.notifications.error('simulators.scenarios.aiError');
        this.cdr.markForCheck();
      }
    });
  }

  statusLabel(status: LegalStatus): string {
    return this.translate.instant(`simulators.statuses.${status}`);
  }

  private drawCompareChart(): void {
    const canvas = this.compareChartRef?.nativeElement;
    if (!canvas || !this.comparison?.results.length) {
      return;
    }
    drawSimulatorCompareChart(
      canvas,
      this.comparison.results,
      status => this.statusLabel(status),
      result => this.pureOperatingExpenses(result)
    );
  }

  private drawSweepChart(): void {
    const canvas = this.sweepChartRef?.nativeElement;
    if (!canvas || !this.sweepResult) {
      return;
    }
    drawSimulatorSweepChart(canvas, this.sweepResult);
  }

  private drawCrossoverChart(): void {
    const canvas = this.crossoverChartRef?.nativeElement;
    if (!canvas || !this.crossoverResult) {
      return;
    }
    drawSimulatorCrossoverChart(canvas, this.crossoverResult);
  }

  /** Maps a backend optimization lever/delta code to its detailed i18n tooltip key. */
  leverTooltipKey(code: string): string {
    return resolveLeverTooltipKey(code);
  }
}
