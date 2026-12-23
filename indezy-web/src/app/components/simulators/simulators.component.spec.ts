import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { BehaviorSubject, of } from 'rxjs';
import { SimulatorsComponent } from './simulators.component';
import { SimulatorService } from '../../services/simulator/simulator.service';
import { NotificationService } from '../../services/notification/notification.service';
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
      'compare', 'simulate', 'optimize', 'reverse', 'areArce', 'staffRoi', 'holding', 'project',
      'prefill', 'listScenarios', 'createScenario', 'updateScenario', 'deleteScenario',
      'exportPdf', 'exportCsv', 'aiReview'
    ]);
    api.compare.and.returnValue(of(compareResponse));
    api.simulate.and.returnValue(of(mockResult('SASU_IS')));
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

  it('switches across holding, reverse, projection and scenario actions', () => {
    component.onTabChange(2);
    expect(api.holding).toHaveBeenCalled();

    component.onTabChange(3);
    expect(api.reverse).toHaveBeenCalled();
    expect(api.areArce).toHaveBeenCalled();
    expect(api.staffRoi).toHaveBeenCalled();

    component.onTabChange(4);
    expect(api.project).toHaveBeenCalled();

    component.scenarioName = 'My Scenario';
    component.saveScenario();
    expect(api.createScenario).toHaveBeenCalled();

    component.runAiReview(scenario);
    expect(api.aiReview).toHaveBeenCalledWith(1);
    expect(component.aiReview?.summary).toContain('SASU');
  });
});
