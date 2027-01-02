import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { BehaviorSubject, of, throwError } from 'rxjs';
import { SimulatorsComponent } from './simulators.component';
import { SimulatorService } from '../../services/simulator/simulator.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import {
  ComparisonResponse,
  SimulationResult,
  SimulationScenario,
  defaultSimulationInput
} from '../../models';

function mockResult(status: SimulationResult['status'] = 'SASU_IS'): SimulationResult {
  return {
    status,
    taxYear: 2026,
    annualRevenueHt: 126000,
    operatingExpenses: 7800,
    socialContributions: 25000,
    corporateTax: 6000,
    incomeTax: 9000,
    flatTaxAndPs: 5000,
    pumaTax: 0,
    netImmediateCashAnnual: 73200,
    netImmediateCashMonthly: 6100,
    taxFreePerksAnnual: 2500,
    retirementAndSavingsAnnual: 3000,
    retainedCompanyCashAnnual: 0,
    totalNetWealthAnnual: 78700,
    effectiveRetentionPercent: 62.5,
    cdiEquivalentGrossAnnual: 122969,
    salaryGross: 45000,
    salaryNetBeforeIr: 35000,
    dividendsGross: 30000,
    dividendsNet: 20580,
    socialProtection: {
      retirementQuarters: 4,
      estimatedAnnualPensionPoints: 88,
      unemploymentCovered: false,
      dailyAllowancesCovered: true,
      pumaTriggered: false,
      pumaAmount: 0
    },
    formulaTrail: [{ category: 'REVENUE', label: 'CA HT', base: 126000, ratePercent: null, amount: 126000, reference: 'CGI' }],
    alerts: [],
    optimizationDeltas: [{ code: 'CESU', label: 'CESU', netGainAnnual: 1800, eligible: true, note: 'Solo' }]
  };
}

describe('SimulatorsComponent', () => {
  let fixture: ComponentFixture<SimulatorsComponent>;
  let component: SimulatorsComponent;
  let api: jasmine.SpyObj<SimulatorService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let queryParams$: BehaviorSubject<ReturnType<typeof convertToParamMap>>;

  const compareResponse: ComparisonResponse = {
    taxYear: 2026,
    results: [mockResult('MICRO_BNC'), mockResult('EURL_IS'), mockResult('SASU_IS')],
    bestByCash: 'MICRO_BNC',
    bestByWealth: 'EURL_IS'
  };

  const scenario: SimulationScenario = {
    id: 1,
    name: 'SASU 2026',
    description: 'Baseline',
    taxYear: 2026,
    favorite: true,
    input: defaultSimulationInput(2026),
    createdAt: '2026-01-01T10:00:00',
    updatedAt: '2026-01-01T10:00:00',
    version: 0
  };

  beforeEach(async () => {
    queryParams$ = new BehaviorSubject(convertToParamMap({}));
    api = jasmine.createSpyObj<SimulatorService>('SimulatorService', [
      'compare', 'simulate', 'expenses', 'vehicle', 'levers', 'sweep', 'crossover',
      'optimize', 'reverse', 'areArce', 'staffRoi', 'holding', 'project',
      'prefill', 'listScenarios', 'createScenario', 'updateScenario', 'deleteScenario',
      'exportPdf', 'exportCsv', 'aiReview'
    ]);
    api.compare.and.returnValue(of(compareResponse));
    api.simulate.and.returnValue(of(mockResult('SASU_IS')));
    api.expenses.and.returnValue(of({
      totalOperatingHt: 7800,
      totalDeductibleHt: 10200,
      hardwareAnnualAmortization: 1000,
      soloMealsDeductible: 1055,
      ikAmount: 2400,
      grandDeplacementAmount: 0,
      homeOfficeReimbursed: 900,
      taxFreeReimbursementsTotal: 3300,
      recoverableVatAnnual: 1560,
      lostVatInMicroAnnual: 0,
      estimatedTaxSavingsAnnual: 4590,
      realNetPersonalCostAnnual: 4265,
      taxFundedPercent: 45.0
    }));
    api.vehicle.and.returnValue(of({
      ikAnnualAmount: 4200,
      ikNetWealthImpact: 1890,
      companyVehicleAnnualCost: 7200,
      companyVehicleAndReintegration: 2400,
      companyVehicleTvs: 0,
      companyVehicleTaxableAen: 648,
      companyVehicleNetWealthImpact: 2700,
      recommended: 'COMPANY_VEHICLE',
      annualAdvantage: 810,
      trail: []
    }));
    api.levers.and.returnValue(of({
      activeLeverDeltas: [{ code: 'CESU', label: 'CESU', netGainAnnual: 1800, eligible: true, note: 'Solo' }],
      recommendedLevers: [
        {
          code: 'ANCV',
          label: 'Chèques-Vacances ANCV',
          fieldKey: 'optimizations.ancvAnnual',
          suggestedAmount: 1867,
          estimatedNetGainAnnual: 780,
          rationale: '0% IR',
          reference: 'URSSAF'
        },
        {
          code: 'IK',
          label: 'IK 4000 km',
          fieldKey: 'expenses.kmPerYear',
          suggestedAmount: 4000,
          estimatedNetGainAnnual: 1100,
          rationale: '0% charges',
          reference: 'BOFiP'
        }
      ]
    }));
    api.sweep.and.returnValue(of({
      status: 'SASU_IS',
      points: [
        { salarySharePercent: 0, salaryGross: 0, dividendsGross: 90000, netImmediateCashAnnual: 61000, totalNetWealthAnnual: 61000, socialAndTaxesTotal: 55000, pumaTax: 2500, retirementQuarters: 0 },
        { salarySharePercent: 50, salaryGross: 42000, dividendsGross: 45000, netImmediateCashAnnual: 68000, totalNetWealthAnnual: 71000, socialAndTaxesTotal: 49000, pumaTax: 0, retirementQuarters: 4 },
        { salarySharePercent: 100, salaryGross: 84000, dividendsGross: 0, netImmediateCashAnnual: 64000, totalNetWealthAnnual: 66000, socialAndTaxesTotal: 54000, pumaTax: 0, retirementQuarters: 4 }
      ],
      markers: [
        { code: 'FOUR_QUARTERS', label: '4 trimestres', salarySharePercent: 10 },
        { code: 'PUMA_FLOOR', label: 'Seuil PUMa', salarySharePercent: 14 },
        { code: 'OPTIMAL_WEALTH', label: 'Optimum', salarySharePercent: 50 }
      ],
      optimalWealthSharePercent: 50,
      optimalSafeSharePercent: 50
    }));
    api.crossover.and.returnValue(of({
      revenuePointsHt: [40000, 83600, 140000, 200000, 260000],
      series: [
        { status: 'MICRO_BNC', netCashByRevenue: [28000, 56000, 88000, 120000, 150000], totalWealthByRevenue: [28000, 56000, 88000, 120000, 150000] },
        { status: 'SASU_IS', netCashByRevenue: [22000, 50000, 84000, 122000, 158000], totalWealthByRevenue: [22000, 52000, 88000, 128000, 166000] }
      ],
      bestStatusByRevenue: ['MICRO_BNC', 'MICRO_BNC', 'SASU_IS', 'SASU_IS', 'SASU_IS']
    }));
    api.optimize.and.returnValue(of({
      objective: 'MAX_TOTAL_WEALTH',
      optimalSalaryShare: 0.4,
      optimalBaremeDividends: false,
      baseline: mockResult('SASU_IS'),
      optimized: mockResult('SASU_IS'),
      wealthGainAnnual: 3200
    }));
    api.reverse.and.returnValue(of({
      targetNetMonthly: 5000,
      billedDays: 210,
      byStatus: [{ status: 'SASU_IS', requiredTjm: 540, requiredAnnualCaHt: 113400, effectiveRetentionPercent: 58 }]
    }));
    api.areArce.and.returnValue(of({
      horizonMonths: 24,
      arceGrossCapital: 24300,
      arceNetCashTotal: 22000,
      arceReliquatRights: 16200,
      maintienAreReceived: 38000,
      maintienCorporateRetained: 90000,
      maintienTotalWealth: 128000,
      arceTotalWealth: 110000,
      recommended: 'MAINTIEN',
      arceTrail: [],
      maintienTrail: [],
      alerts: []
    }));
    api.staffRoi.and.returnValue(of({
      employeeGrossAnnual: 6000,
      employeeTotalEmployerCost: 7500,
      unlockedPerksAndSavings: 14000,
      unlockedTaxSavings: 5200,
      netFinancialImpact: 11700,
      netPositive: true,
      trail: []
    }));
    api.holding.and.returnValue(of({
      operatingProfitBeforeIs: 100000,
      operatingIs: 20750,
      upstreamDividend: 79250,
      holdingQpfcTax: 990,
      holdingOverhead: 2500,
      netCashInHolding: 75760,
      personalIfDistributedNow: 54365,
      holdingTaxDeferralGain: 21395,
      breakEvenSurplus: 11000,
      sciYear1Cashflow: 4200,
      sci10YrEquity: 140000,
      trail: [],
      alerts: []
    }));
    api.project.and.returnValue(of({
      years: [{
        calendarYear: 2026,
        status: 'MICRO_BNC',
        annualRevenueHt: 99000,
        netImmediateCash: 68000,
        perksAndSavings: 0,
        retainedCash: 0,
        totalWealthYear: 68000,
        cumulativeWealth: 68000,
        retirementQuarters: 4
      }],
      cumulativeCash: 68000,
      cumulativeRetained: 0,
      cumulativePerksAndSavings: 0,
      cumulativeTotalWealth: 68000,
      totalRetirementQuarters: 4
    }));
    api.prefill.and.returnValue(of({
      tjm: 720,
      billedDays: 205,
      annualExpenses: 5000,
      kmPerYear: 4000,
      vehicleHorsepower: 6,
      vehicleElectric: true,
      legalForm: 'SASU',
      vatExempt: false,
      accidentWorkRate: 1.0
    }));
    api.listScenarios.and.returnValue(of([scenario]));
    api.createScenario.and.returnValue(of(scenario));
    api.updateScenario.and.returnValue(of(scenario));
    api.deleteScenario.and.returnValue(of(void 0));
    api.exportPdf.and.returnValue(of(new Blob(['%PDF'], { type: 'application/pdf' })));
    api.exportCsv.and.returnValue(of(new Blob(['status\nSASU_IS'], { type: 'text/csv' })));
    api.aiReview.and.returnValue(of({
      summary: 'Strong SASU baseline.',
      traps: ['Check PUMa threshold'],
      cpaQuestions: ['Confirm 2026 IS schedule'],
      nextActions: ['Enable CESU']
    }));

    notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error', 'info']);
    const router = jasmine.createSpyObj<Router>('Router', ['navigate']);
    router.navigate.and.resolveTo(true);

    await TestBed.configureTestingModule({
      imports: [SimulatorsComponent, TranslateModule.forRoot()],
      providers: [
        { provide: SimulatorService, useValue: api },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: { confirm: () => of(true) } },
        { provide: ActivatedRoute, useValue: { queryParamMap: queryParams$.asObservable() } },
        { provide: Router, useValue: router }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(SimulatorsComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('loads comparison and scenarios on init', () => {
    expect(api.compare).toHaveBeenCalled();
    expect(api.listScenarios).toHaveBeenCalled();
    expect(component.comparison?.results.length).toBe(3);
    expect(component.scenarios.length).toBe(1);
  });

  it('prefills inputs from workspace', () => {
    component.prefillFromWorkspace();
    expect(api.prefill).toHaveBeenCalled();
    expect(component.input.tjm).toBe(720);
    expect(component.input.expenses.vehicleElectric).toBeTrue();
    expect(notifications.success).toHaveBeenCalledWith('simulators.prefillSuccess');
  });

  it('applies presets and runs auto-optimize', () => {
    component.applyPreset(component.presets[0]);
    expect(component.input.status).toBe('MICRO_BNC');
    component.runAutoOptimize();
    expect(api.optimize).toHaveBeenCalled();
    expect(component.input.remuneration.salaryShare).toBe(0.4);
  });

  it('switches across expenses, holding, reverse, projection and scenario actions', () => {
    component.onTabChange(1);
    expect(api.expenses).toHaveBeenCalled();

    component.onTabChange(3);
    expect(api.holding).toHaveBeenCalled();

    component.onTabChange(4);
    expect(api.reverse).toHaveBeenCalled();
    expect(api.areArce).toHaveBeenCalled();
    expect(api.staffRoi).toHaveBeenCalled();

    component.onTabChange(5);
    expect(api.project).toHaveBeenCalled();

    component.scenarioName = 'My Scenario';
    component.saveScenario();
    expect(api.createScenario).toHaveBeenCalled();

    component.runAiReview(scenario);
    expect(api.aiReview).toHaveBeenCalledWith(1);
    expect(component.aiReview?.summary).toContain('SASU');
  });

  it('applies every preset across views and maps all legal forms on prefill', () => {
    for (const preset of component.presets) {
      component.view = 'lab';
      component.applyPreset(preset);
      expect(component.selectedPresetId).toBe(preset.id);
    }
    component.view = 'holding';
    component.applyPreset(component.presets[0]);
    expect(api.holding).toHaveBeenCalled();
    component.view = 'reverse';
    component.applyPreset(component.presets[1]);
    expect(api.reverse).toHaveBeenCalled();

    const legalForms = ['MICRO_ENTREPRISE', 'EI', 'EURL', 'SAS', 'SARL', 'PORTAGE', 'UNKNOWN', null] as const;
    for (const legalForm of legalForms) {
      api.prefill.and.returnValue(of({
        tjm: 700, billedDays: 200, annualExpenses: 3000, kmPerYear: 0,
        vehicleHorsepower: 5, vehicleElectric: false, legalForm, vatExempt: false, accidentWorkRate: 1.0
      }));
      component.view = 'lab';
      component.prefillFromWorkspace();
    }
    api.prefill.and.returnValue(throwError(() => new Error('fail')));
    component.prefillFromWorkspace();
    expect(notifications.error).toHaveBeenCalledWith('simulators.prefillError');
  });

  it('handles compare/lab/holding/reverse/projection/scenario errors and year step mutations', () => {
    component.inspectRow(mockResult('EURL_IS'));
    expect(component.inspectedResult?.status).toBe('EURL_IS');
    component.toggleAllStatuses();
    expect(component.showAllStatuses).toBeTrue();

    // Add up to 10 years, then reject 11th; remove down to 2 years, then reject further removal
    while (component.multiYearSteps.length < 10) {
      component.addProjectionYear();
    }
    expect(component.multiYearSteps.length).toBe(10);
    component.addProjectionYear();
    expect(component.multiYearSteps.length).toBe(10);

    while (component.multiYearSteps.length > 2) {
      component.removeProjectionYear(component.multiYearSteps.length - 1);
    }
    expect(component.multiYearSteps.length).toBe(2);
    component.removeProjectionYear(0);
    expect(component.multiYearSteps.length).toBe(2);

    api.compare.and.returnValue(throwError(() => new Error('err')));
    api.simulate.and.returnValue(throwError(() => new Error('err')));
    api.optimize.and.returnValue(throwError(() => new Error('err')));
    api.holding.and.returnValue(throwError(() => new Error('err')));
    api.reverse.and.returnValue(throwError(() => new Error('err')));
    api.areArce.and.returnValue(throwError(() => new Error('err')));
    api.staffRoi.and.returnValue(throwError(() => new Error('err')));
    api.project.and.returnValue(throwError(() => new Error('err')));
    api.listScenarios.and.returnValue(throwError(() => new Error('err')));

    component.runCompare();
    component.runLab();
    component.runAutoOptimize();
    component.runHolding();
    component.runReverse();
    component.runAreArce();
    component.runStaffRoi();
    component.runMultiYear();
    component.loadScenarios();

    expect(component.loadingCompare).toBeFalse();
    expect(component.loadingLab).toBeFalse();
    expect(component.loadingHolding).toBeFalse();
    expect(component.loadingReverse).toBeFalse();
    expect(component.loadingAre).toBeFalse();
    expect(component.loadingStaff).toBeFalse();
    expect(component.loadingProjection).toBeFalse();
    expect(component.loadingScenarios).toBeFalse();
  });

  it('manages saved scenarios, diffs, exports, AI review errors, and canvas drawing', () => {
    const s2: SimulationScenario = { ...scenario, id: 2, name: 'EURL 2026', favorite: false };
    api.listScenarios.and.returnValue(of([scenario, s2]));
    component.scenarios = [scenario, s2];

    // Blank name rejected
    component.scenarioName = '   ';
    component.saveScenario();
    expect(notifications.error).toHaveBeenCalledWith('simulators.scenarios.nameRequired');

    // Load scenario into editor and update it
    component.loadScenarioIntoEditor(scenario);
    expect(component.editingScenarioId).toBe(1);
    component.saveScenario();
    expect(api.updateScenario).toHaveBeenCalledWith(1, jasmine.objectContaining({ name: 'SASU 2026' }));

    api.updateScenario.and.returnValue(throwError(() => new Error('save fail')));
    component.saveScenario();
    expect(notifications.error).toHaveBeenCalledWith('simulators.scenarios.saveError');

    // Favorite toggle success & error
    api.updateScenario.and.returnValue(of(scenario));
    component.toggleFavorite(scenario);
    api.updateScenario.and.returnValue(throwError(() => new Error('fav fail')));
    component.toggleFavorite(scenario);

    // Diff selection: 1 -> empty, 2 -> computes diff, deselect -> empty
    component.toggleDiffSelection(1);
    expect(component.diffResults.length).toBe(0);
    component.toggleDiffSelection(2);
    expect(component.diffResults.length).toBe(2);
    component.toggleDiffSelection(1);
    expect(component.diffResults.length).toBe(0);

    // Delete active editing scenario clears editingScenarioId; error notifies
    component.deleteScenario(scenario);
    expect(component.editingScenarioId).toBeNull();
    api.deleteScenario.and.returnValue(throwError(() => new Error('del fail')));
    component.deleteScenario(s2);
    expect(notifications.error).toHaveBeenCalledWith('simulators.scenarios.deleteError');

    // Exports (stub anchor click + object URL)
    spyOn(URL, 'createObjectURL').and.returnValue('blob:sim');
    spyOn(URL, 'revokeObjectURL');
    const anchor = document.createElement('a');
    spyOn(anchor, 'click');
    spyOn(document, 'createElement').and.callFake(((tag: string) =>
      tag === 'a' ? anchor : Document.prototype.createElement.call(document, tag)) as typeof document.createElement);
    component.exportScenarioPdf(scenario);
    component.exportScenarioCsv(scenario);
    expect(component.exportingId).toBeNull();

    api.exportPdf.and.returnValue(throwError(() => new Error('pdf fail')));
    api.exportCsv.and.returnValue(throwError(() => new Error('csv fail')));
    component.exportScenarioPdf(scenario);
    component.exportScenarioCsv(scenario);
    expect(notifications.error).toHaveBeenCalledWith('simulators.scenarios.exportError');

    api.aiReview.and.returnValue(throwError(() => new Error('ai fail')));
    component.runAiReview(scenario);
    expect(notifications.error).toHaveBeenCalledWith('simulators.scenarios.aiError');

    // Query param navigation & annualRevenuePreview
    queryParams$.next(convertToParamMap({ view: 'lab' }));
    expect(component.view).toBe('lab');
    expect(component.activeTabIndex).toBe(2);
    expect(component.annualRevenuePreview).toBeGreaterThan(0);
  });

  it('draws the comparison chart on compare completion, caps diff selection at 4, and exports PDF in EN', fakeAsync(() => {
    const canvas = document.createElement('canvas');
    const ctx = jasmine.createSpyObj<CanvasRenderingContext2D>('CanvasRenderingContext2D', ['scale', 'clearRect', 'fillText', 'fillRect']);
    spyOn(canvas, 'getContext').and.returnValue(ctx);
    component.compareChartRef = { nativeElement: canvas };

    component.runCompare();
    tick(10);
    expect(ctx.clearRect).toHaveBeenCalled();
    expect(ctx.fillRect).toHaveBeenCalled();
    expect(ctx.fillText).toHaveBeenCalled();

    // Caps diff selection at 4 scenarios
    component.scenarios = [1, 2, 3, 4, 5].map(id => ({ ...scenario, id, name: `S${id}` }));
    [1, 2, 3, 4, 5].forEach(id => component.toggleDiffSelection(id));
    expect(component.selectedDiffIds).toEqual([1, 2, 3, 4]);

    // Preserves non-zero ARE and employee inputs
    component.input = {
      ...component.input,
      remuneration: { ...component.input.remuneration, areDailyAmount: 90, areRemainingDays: 300, employeeAnnualGross: 12000 }
    };
    component.runAreArce();
    expect(component.input.remuneration.areDailyAmount).toBe(90);
    component.runStaffRoi();
    expect(component.input.remuneration.employeeAnnualGross).toBe(12000);

    // EN PDF export passes 'EN' language
    const translate = TestBed.inject(TranslateService);
    spyOn(translate, 'getCurrentLang').and.returnValue('en');
    spyOn(URL, 'createObjectURL').and.returnValue('blob:en');
    spyOn(URL, 'revokeObjectURL');
    const anchor = document.createElement('a');
    spyOn(anchor, 'click');
    spyOn(document, 'createElement').and.callFake(((tag: string) =>
      tag === 'a' ? anchor : Document.prototype.createElement.call(document, tag)) as typeof document.createElement);
    component.exportScenarioPdf(scenario);
    expect(api.exportPdf).toHaveBeenCalledWith(1, 'EN');
  }));

  it('covers zero prefill fallbacks, empty compare/steps, out-of-range tab, null canvas context, and scenario edge paths', fakeAsync(() => {
    // Out-of-range tab falls back to compare; annualRevenuePreview handles zero tjm/billedDays + forfaitRevenue
    component.onTabChange(99);
    expect(component.view).toBe('compare');
    component.input = { ...component.input, tjm: 0, billedDays: 0, forfaitRevenue: 15000 };
    expect(component.annualRevenuePreview).toBe(15000);

    // Prefill with zero values keeps existing/default values
    api.prefill.and.returnValue(of({
      tjm: 0, billedDays: 0, annualExpenses: 0, kmPerYear: 0,
      vehicleHorsepower: 0, vehicleElectric: false, legalForm: null, vatExempt: true, accidentWorkRate: 0
    }));
    component.prefillFromWorkspace();
    expect(component.input.expenses.vehicleHorsepower).toBe(5);
    expect(component.input.remuneration.accidentWorkRate).toBe(1.0);

    // Compare with empty results sets inspectedResult to null; missing previous inspected status falls back to results[0]
    component.inspectedResult = mockResult('PORTAGE');
    api.compare.and.returnValue(of({ taxYear: 2026, results: [mockResult('MICRO_BNC')], bestByCash: 'MICRO_BNC', bestByWealth: 'MICRO_BNC' }));
    component.runCompare();
    expect(component.inspectedResult?.status).toBe('MICRO_BNC');

    const canvas = document.createElement('canvas');
    spyOn(canvas, 'getContext').and.returnValue(null);
    component.compareChartRef = { nativeElement: canvas };
    tick(10);

    api.compare.and.returnValue(of({ taxYear: 2026, results: [], bestByCash: 'MICRO_BNC', bestByWealth: 'MICRO_BNC' }));
    component.runCompare();
    tick(10);
    expect(component.inspectedResult).toBeNull();

    // Empty multiYearSteps fallback when adding a year
    component.multiYearSteps = [];
    component.addProjectionYear();
    expect(component.multiYearSteps[0].status).toBe('SASU_IS');

    // Scenario with null description & deleting non-active editing scenario
    const sNullDesc: SimulationScenario = { ...scenario, id: 7, description: null };
    component.editingScenarioId = 99;
    component.loadScenarioIntoEditor(sNullDesc);
    expect(component.scenarioDescription).toBe('');
    component.scenarioDescription = '   ';
    component.saveScenario();
    expect(api.updateScenario).toHaveBeenCalledWith(7, jasmine.objectContaining({ description: null }));
    component.editingScenarioId = 99;
    component.deleteScenario(sNullDesc);
    expect(component.editingScenarioId).toBe(99);
  }));

  it('syncs monthly/yearly work rhythm, computes household parts, maps alert severities, and debounces recompute', fakeAsync(() => {
    component.setWorkRhythmMode('month');
    expect(component.workRhythmMode).toBe('month');
    component.daysPerMonth = 18;
    component.monthsPerYear = 11;
    component.onMonthlyRhythmChange();
    expect(component.input.billedDays).toBe(198);
    expect(component.estimatedDaysPerMonth).toBe(16.5);
    expect(component.estimatedWeeksOff).toBe(11);

    component.setWorkRhythmMode('year');
    component.input.billedDays = 220;
    component.onYearlyDaysChange();
    expect(component.daysPerMonth).toBe(20);

    // Household parts: single 0 kids = 1, married 2 kids = 3, married 3 kids = 4
    component.input.household.married = false;
    component.input.household.children = 0;
    expect(component.householdParts).toBe(1);
    component.input.household.married = true;
    component.input.household.children = 2;
    expect(component.householdParts).toBe(3);
    component.input.household.children = 3;
    expect(component.householdParts).toBe(4);

    // Alert severity mapping for backend WARNING / RISK and legacy WARN / ERROR / INFO
    expect(component.alertIcon('RISK')).toBe('error');
    expect(component.alertCssClass('RISK')).toBe('sev-risk');
    expect(component.alertIcon('WARNING')).toBe('warning');
    expect(component.alertCssClass('WARNING')).toBe('sev-warning');
    expect(component.alertIcon('INFO')).toBe('info');
    expect(component.alertCssClass('INFO')).toBe('sev-info');

    // Debounced auto-recompute
    api.compare.calls.reset();
    component.view = 'lab';
    component.scheduleRecompute();
    tick(260);
    expect(api.compare).toHaveBeenCalledTimes(1);
    expect(api.simulate).toHaveBeenCalled();

    component.view = 'holding';
    component.scheduleRecompute();
    tick(260);
    expect(api.holding).toHaveBeenCalled();

    // Expenses Simulator: monthly/annual conversion, hardware amortization preview, vehicle comparator, sweet spots
    component.expensePeriodMode = 'monthly';
    component.setExpVal('saasAndHardware', 250);
    expect(component.input.expenses.saasAndHardware).toBe(3000);
    expect(component.expVal('saasAndHardware')).toBe(250);
    component.expensePeriodMode = 'annual';
    component.setExpVal('telecomInternetAnnual', 960);
    expect(component.expVal('telecomInternetAnnual')).toBe(960);

    component.input.expenses.hardwareEquipmentPurchaseHt = 3000;
    component.input.expenses.hardwareAmortizationYears = 3;
    expect(component.hardwareAmortPreview).toBe(1000);

    component.view = 'expenses';
    component.scheduleRecompute();
    tick(260);
    expect(api.expenses).toHaveBeenCalled();

    component.runVehicleCompare();
    expect(api.vehicle).toHaveBeenCalled();
    expect(component.vehicleComparison?.recommended).toBe('COMPANY_VEHICLE');

    component.applySweetSpot(9612);
    expect(component.input.remuneration.salaryShare).toBeGreaterThan(0);
    component.applySweetSpot(0);
    expect(component.input.remuneration.salaryShare).toBe(0);

    api.expenses.and.returnValue(throwError(() => new Error('exp fail')));
    api.vehicle.and.returnValue(throwError(() => new Error('veh fail')));
    component.runExpenses();
    component.runVehicleCompare();
    expect(component.loadingExpenses).toBeFalse();
    expect(component.loadingVehicle).toBeFalse();
  }));

  it('draws sweep and crossover charts, applies recommended levers, and handles sweep/crossover/levers errors', fakeAsync(() => {
    const mockCtx = () => jasmine.createSpyObj<CanvasRenderingContext2D>('CanvasRenderingContext2D', [
      'scale', 'clearRect', 'fillText', 'fillRect', 'beginPath', 'moveTo', 'lineTo', 'stroke', 'save', 'restore', 'setLineDash'
    ]);

    const sweepCanvas = document.createElement('canvas');
    const sweepCtx = mockCtx();
    spyOn(sweepCanvas, 'getContext').and.returnValue(sweepCtx);
    component.sweepChartRef = { nativeElement: sweepCanvas };

    const crossCanvas = document.createElement('canvas');
    const crossCtx = mockCtx();
    spyOn(crossCanvas, 'getContext').and.returnValue(crossCtx);
    component.crossoverChartRef = { nativeElement: crossCanvas };

    // Run Lab -> loads sweep & levers and draws sweep chart
    component.runLab();
    tick(10);
    expect(api.sweep).toHaveBeenCalled();
    expect(api.levers).toHaveBeenCalled();
    expect(sweepCtx.stroke).toHaveBeenCalled();

    // Toggle crossover -> calls API and draws crossover chart
    component.toggleCrossover();
    tick(10);
    expect(component.showCrossover).toBeTrue();
    expect(api.crossover).toHaveBeenCalled();
    expect(crossCtx.stroke).toHaveBeenCalled();

    // Toggle crossover off
    component.toggleCrossover();
    expect(component.showCrossover).toBeFalse();

    // Apply recommended levers targeting both optimizations.* and expenses.*
    const recs = component.leversAnalysis!.recommendedLevers;
    component.applyRecommendedLever(recs[0]);
    expect(component.input.optimizations.ancvAnnual).toBe(1867);
    component.applyRecommendedLever(recs[1]);
    expect(component.input.expenses.kmPerYear).toBe(4000);
    expect(notifications.success).toHaveBeenCalledWith('simulators.lab.leverApplied');

    // Error paths for levers, sweep, and crossover
    api.levers.and.returnValue(throwError(() => new Error('levers fail')));
    api.sweep.and.returnValue(throwError(() => new Error('sweep fail')));
    api.crossover.and.returnValue(throwError(() => new Error('cross fail')));
    component.runLevers();
    component.runSweep();
    component.runCrossover();
    expect(component.leversAnalysis).toBeNull();
    expect(component.loadingSweep).toBeFalse();
    expect(component.loadingCrossover).toBeFalse();

    // Null canvas contexts, empty series/points, zero/fallback branches & defaultSimulationInput()
    expect(defaultSimulationInput().taxYear).toBe(2026);
    const nullCanvas = document.createElement('canvas');
    spyOn(nullCanvas, 'getContext').and.returnValue(null);
    component.sweepChartRef = { nativeElement: nullCanvas };
    component.crossoverChartRef = { nativeElement: nullCanvas };
    api.sweep.and.returnValue(of({
      status: 'SASU_IS',
      points: [{ salarySharePercent: 0, salaryGross: 0, dividendsGross: 0, netImmediateCashAnnual: 0, totalNetWealthAnnual: 0, socialAndTaxesTotal: 0, pumaTax: 0, retirementQuarters: 0 }],
      markers: [{ code: 'UNKNOWN_MARKER', label: 'Other', salarySharePercent: 20 }],
      optimalWealthSharePercent: 0,
      optimalSafeSharePercent: 0
    }));
    api.crossover.and.returnValue(of({ revenuePointsHt: [], series: [], bestStatusByRevenue: [] }));
    component.runSweep();
    component.runCrossover();
    tick(10);

    // activePasSummary in lab vs compare + expVal/setExpVal/hardwareAmortPreview/applySweetSpot fallbacks
    component.view = 'lab';
    component.labResult = { ...mockResult('SASU_IS'), pasSummary: { effectiveIrRatePercent: 12, appliedPasRatePercent: 10, pasWithheldAnnual: 3000, actualIrAnnual: 3600, estimatedPasRegularization: 600, customPasMode: false } };
    expect(component.activePasSummary?.effectiveIrRatePercent).toBe(12);
    component.view = 'compare';
    component.inspectedResult = null;
    expect(component.activePasSummary).toBeNull();

    component.monthsPerYear = 0;
    component.daysPerMonth = 0;
    component.input.billedDays = 0;
    component.setWorkRhythmMode('month');
    component.onMonthlyRhythmChange();
    component.onYearlyDaysChange();
    expect(component.estimatedDaysPerMonth).toBe(0);
    expect(component.estimatedWeeksOff).toBeGreaterThan(0);

    component.input.expenses.hardwareEquipmentPurchaseHt = 0;
    component.input.expenses.hardwareAmortizationYears = 0;
    expect(component.hardwareAmortPreview).toBe(0);
    component.setExpVal('accountant', Number.NaN);
    expect(component.expVal('accountant')).toBe(0);

    component.inspectedResult = null;
    component.labResult = null;
    component.applySweetSpot(7212);
    expect(component.input.remuneration.salaryShare).toBeGreaterThanOrEqual(0);

    component.applyRecommendedLever({
      code: 'X', label: 'X', fieldKey: 'unknown.x', suggestedAmount: 100, estimatedNetGainAnnual: 10, rationale: '', reference: ''
    });
  }));

  it('covers expenses tab lazy-load, zero-day preset, unknown sweep marker color, and null crossover 2D context', fakeAsync(() => {
    // ensureViewLoaded() triggers runExpenses() when switching to expenses tab with no breakdown yet
    component.expensesBreakdown = null;
    api.expenses.calls.reset();
    component.onTabChange(1);
    expect(component.view).toBe('expenses');
    expect(api.expenses).toHaveBeenCalled();

    // applyPreset with billedDays = 0 exercises || 0 fallback
    component.applyPreset({
      ...component.presets[0],
      id: 'zero',
      apply: base => ({ ...base, billedDays: 0 })
    });
    expect(component.daysPerMonth).toBe(0);

    // drawSweepChart with real ctx + UNKNOWN_MARKER + devicePixelRatio=0 covers markerColors fallback & dpr fallback
    const mockCtx = jasmine.createSpyObj<CanvasRenderingContext2D>('CanvasRenderingContext2D', [
      'scale', 'clearRect', 'fillText', 'fillRect', 'beginPath', 'moveTo', 'lineTo', 'stroke', 'save', 'restore', 'setLineDash'
    ]);
    const sweepCanvas = document.createElement('canvas');
    spyOn(sweepCanvas, 'getContext').and.returnValue(mockCtx);
    component.sweepChartRef = { nativeElement: sweepCanvas };
    spyOnProperty(window, 'devicePixelRatio', 'get').and.returnValue(0);
    api.sweep.and.returnValue(of({
      status: 'SASU_IS',
      points: [
        { salarySharePercent: 0, salaryGross: 0, dividendsGross: 0, netImmediateCashAnnual: 1000, totalNetWealthAnnual: 1500, socialAndTaxesTotal: 500, pumaTax: 0, retirementQuarters: 0 },
        { salarySharePercent: 100, salaryGross: 50000, dividendsGross: 0, netImmediateCashAnnual: 30000, totalNetWealthAnnual: 32000, socialAndTaxesTotal: 20000, pumaTax: 0, retirementQuarters: 4 }
      ],
      markers: [{ code: 'UNKNOWN_MARKER', label: 'Other', salarySharePercent: 50 }],
      optimalWealthSharePercent: 50,
      optimalSafeSharePercent: 50
    }));
    component.runSweep();
    tick(10);
    expect(mockCtx.stroke).toHaveBeenCalled();

    // drawCrossoverChart with non-empty data and null 2D context returns cleanly; also lazy-load lab tab & crossover dpr fallback
    const nullCanvas = document.createElement('canvas');
    spyOn(nullCanvas, 'getContext').and.returnValue(null);
    component.crossoverChartRef = { nativeElement: nullCanvas };
    component.runCrossover();
    tick(10);

    const crossoverCtx = jasmine.createSpyObj<CanvasRenderingContext2D>('CanvasRenderingContext2D', [
      'scale', 'clearRect', 'fillText', 'fillRect', 'beginPath', 'moveTo', 'lineTo', 'stroke', 'save', 'restore', 'setLineDash'
    ]);
    const crossoverCanvas = document.createElement('canvas');
    spyOn(crossoverCanvas, 'getContext').and.returnValue(crossoverCtx);
    component.crossoverChartRef = { nativeElement: crossoverCanvas };
    api.crossover.and.returnValue(of({
      revenuePointsHt: [50000, 100000],
      series: [{ status: 'SASU_IS', label: 'SASU IS', netCashByRevenue: [30000, 60000], totalWealthByRevenue: [32000, 65000] }],
      bestStatusByRevenue: ['SASU_IS', 'SASU_IS']
    }));
    component.runCrossover();
    tick(10);
    expect(crossoverCtx.stroke).toHaveBeenCalled();

    component.labResult = null;
    api.simulate.calls.reset();
    component.onTabChange(2);
    expect(component.view).toBe('lab');
    expect(api.simulate).toHaveBeenCalled();
  }));

  it('renders info tooltips for fiscal optimization items and maps every lever code to a tooltip key', () => {
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelectorAll('[data-sim-tip]').length).toBeGreaterThanOrEqual(5);

    expect(component.leverTooltipKey('CESU')).toBe('simulators.tooltips.cesu');
    expect(component.leverTooltipKey('IK')).toBe('simulators.tooltips.kmPerYear');
    expect(component.leverTooltipKey('COMPANY_BIKE')).toBe('simulators.tooltips.companyBike');
    expect(component.leverTooltipKey('MAY_CSE')).toBe('simulators.tooltips.mayCse');
    expect(component.leverTooltipKey('EPARGNE_SALARIALE')).toBe('simulators.tooltips.pee');
    expect(component.leverTooltipKey('IP_BOX')).toBe('simulators.tooltips.ipBox');
    expect(component.leverTooltipKey('UNKNOWN_CODE')).toBe('simulators.tooltips.salaryShare');

    // Inline business expenses simulator on first page
    component.expensesBreakdown = null;
    api.expenses.calls.reset();
    component.toggleInlineExpenses();
    expect(component.showInlineExpenses).toBeTrue();
    expect(api.expenses).toHaveBeenCalled();
    expect(component.activeExpensesBreakdown?.totalDeductibleHt).toBe(10200);
    component.toggleInlineExpenses();
    expect(component.showInlineExpenses).toBeFalse();
    component.expensesBreakdown = null;
    component.view = 'lab';
    component.labResult = null;
    expect(component.activeExpensesBreakdown).toBeNull();

    // openView navigates to named tab without magic index
    component.openView('scenarios');
    expect(component.view).toBe('scenarios');

    // runStaffRoi and runAreArce do not mutate shared input.remuneration.hasEmployee
    component.input.remuneration.hasEmployee = false;
    component.input.remuneration.employeeAnnualGross = 0;
    component.runStaffRoi();
    expect(component.input.remuneration.hasEmployee).toBeFalse();
    expect(component.input.remuneration.employeeAnnualGross).toBe(0);

    // May.fr dedicated budget and eligibility checks
    component.input.status = 'PORTAGE';
    expect(component.isMayEligible).toBeTrue();
    component.input.status = 'MICRO_BNC';
    component.input.remuneration.hasEmployee = true;
    expect(component.isMayEligible).toBeFalse();
    component.input.status = 'SASU_IS';
    expect(component.isMayEligible).toBeTrue();
    component.input.remuneration.hasEmployee = false;
    expect(component.isMayEligible).toBeFalse();
    component.setMayBudget(3500);
    expect(component.input.optimizations.mayBudgetAnnual).toBe(3500);
    expect(component.input.optimizations.mayCseEnabled).toBeTrue();
    component.setMayBudget(0);
    expect(component.input.optimizations.mayBudgetAnnual).toBe(0);
    expect(component.input.optimizations.mayCseEnabled).toBeFalse();

    expect(component.pureOperatingExpenses({
      ...mockResult('PORTAGE'),
      operatingExpenses: 10000,
      taxFreePerksAnnual: 3000,
      retirementAndSavingsAnnual: 2000
    })).toBe(5000);

    // Scenario coordinator busy guards, 409 optimistic-locking reloads, and favorite sync
    const versioned: SimulationScenario = { ...scenario, id: 10, version: 3, favorite: false };
    component.savingScenario = true;
    api.createScenario.calls.reset();
    api.updateScenario.calls.reset();
    component.saveScenario();
    expect(api.createScenario).not.toHaveBeenCalled();
    expect(api.updateScenario).not.toHaveBeenCalled();
    component.savingScenario = false;

    component.loadScenarioIntoEditor(versioned);
    api.updateScenario.and.returnValue(throwError(() => ({ status: 409 })));
    component.saveScenario();
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

    api.updateScenario.and.returnValue(of({ ...versioned, favorite: true, version: 4 }));
    component.toggleFavorite(versioned);
    expect(component.editingScenarioFavorite).toBeTrue();
    expect(component.editingScenarioVersion).toBe(4);

    api.updateScenario.and.returnValue(throwError(() => ({ status: 409 })));
    component.toggleFavorite(versioned);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

    component.exportingId = 10;
    api.exportPdf.calls.reset();
    api.exportCsv.calls.reset();
    component.exportScenarioPdf(versioned);
    component.exportScenarioCsv(versioned);
    expect(api.exportPdf).not.toHaveBeenCalled();
    expect(api.exportCsv).not.toHaveBeenCalled();
    component.exportingId = null;

    component.aiLoadingId = 10;
    api.aiReview.calls.reset();
    component.runAiReview(versioned);
    expect(api.aiReview).not.toHaveBeenCalled();
    component.aiLoadingId = null;
  });
});
