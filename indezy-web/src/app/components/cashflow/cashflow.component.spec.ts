import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of } from 'rxjs';
import { CashflowComponent } from './cashflow.component';
import { CashflowService } from '../../services/cashflow/cashflow.service';
import { NotificationService } from '../../services/notification/notification.service';
import { CashflowForecast } from '../../models';

const sampleForecast: CashflowForecast = {
  months: 12,
  generatedOn: '2026-12-23',
  legalForm: 'SASU',
  vatExempt: false,
  startingBalance: 20000,
  netCashNext30d: 8500,
  netCashNext90d: 24000,
  minProjectedBalance: 18500,
  minBalanceMonth: '2026-12',
  runwayMonths: 12,
  taxReserve: {
    vatCollectedPending: 2000,
    vatDeductiblePending: 400,
    netVatReserve: 1600,
    accruedContributions: 3200,
    upcomingTaxes90d: 600,
    totalTaxReserve: 5400,
    safeToPayYourself: 14600
  },
  timeline: [
    {
      month: '2026-12',
      cashIn: 12000,
      invoicesIn: 12000,
      projectedBillingIn: 0,
      taxOut: 600,
      contributionsOut: 2000,
      expensesOut: 900,
      remunerationOut: 0,
      netCashflow: 8500,
      endingBalance: 28500,
      items: [{ kind: 'INVOICE', label: 'F2026-0001', expectedOn: '2026-12-28', amount: 12000, inflow: true, reference: 'Acme' }]
    }
  ]
};

describe('CashflowComponent', () => {
  let fixture: ComponentFixture<CashflowComponent>;
  let component: CashflowComponent;
  let api: jasmine.SpyObj<CashflowService>;

  beforeEach(async () => {
    api = jasmine.createSpyObj<CashflowService>('CashflowService', ['forecast', 'simulate']);
    api.forecast.and.returnValue(of(sampleForecast));
    api.simulate.and.returnValue(of({
      baseline: sampleForecast,
      simulated: { ...sampleForecast, runwayMonths: 9 },
      endBalanceDelta: -12000,
      runwayDeltaMonths: -3
    }));

    await TestBed.configureTestingModule({
      imports: [CashflowComponent, TranslateModule.forRoot()],
      providers: [
        { provide: CashflowService, useValue: api },
        { provide: NotificationService, useValue: jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error', 'info']) }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(CashflowComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('loads 12-month cashflow forecast and renders safe-to-pay KPI', () => {
    expect(api.forecast).toHaveBeenCalled();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('[data-cashflow-safe]')?.textContent).toContain('14');
    expect(el.querySelector('[data-cashflow-runway]')?.textContent).toContain('12');
  });

  it('runs what-if simulation and displays delta', () => {
    component.simRequest.benchWeeks = 4;
    component.runSimulation();
    fixture.detectChanges();
    expect(api.simulate).toHaveBeenCalled();
    expect(component.simulation?.endBalanceDelta).toBe(-12000);
    expect(component.activeForecast?.runwayMonths).toBe(9);
  });
});
