import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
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
    },
    {
      month: '2027-01',
      cashIn: 8000,
      invoicesIn: 0,
      projectedBillingIn: 8000,
      taxOut: 400,
      contributionsOut: 1500,
      expensesOut: 500,
      remunerationOut: 3000,
      netCashflow: 2600,
      endingBalance: 31100,
      items: []
    }
  ]
};

describe('CashflowComponent', () => {
  let fixture: ComponentFixture<CashflowComponent>;
  let component: CashflowComponent;
  let api: jasmine.SpyObj<CashflowService>;
  let notifications: jasmine.SpyObj<NotificationService>;

  beforeEach(async () => {
    localStorage.removeItem('indezy.cashflow.startingBalance');
    api = jasmine.createSpyObj<CashflowService>('CashflowService', ['forecast', 'simulate']);
    notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error', 'info']);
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
        { provide: NotificationService, useValue: notifications }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(CashflowComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  afterEach(() => {
    localStorage.removeItem('indezy.cashflow.startingBalance');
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

  it('resets simulation, toggles expanded months, draws multi-month chart, and handles load/simulate errors', fakeAsync(() => {
    component.runSimulation();
    tick(10);
    expect(component.simulation).not.toBeNull();

    component.resetSimulation();
    tick(10);
    expect(component.simulation).toBeNull();
    expect(component.simRequest.benchWeeks).toBe(0);

    const month = sampleForecast.timeline[0];
    expect(component.totalOut(month)).toBe(3500);
    component.toggleMonth(month);
    expect(component.expandedMonth).toBe('2026-12');
    component.toggleMonth(month);
    expect(component.expandedMonth).toBeNull();

    api.forecast.and.returnValue(throwError(() => new Error('down')));
    component.loadForecast();
    expect(component.loading).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('cashflow.loadError');

    api.simulate.and.returnValue(throwError(() => new Error('down')));
    component.runSimulation();
    expect(component.simulating).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('cashflow.simulateError');
  }));

  it('restores valid saved balance from localStorage and falls back to 15000 on invalid value', () => {
    localStorage.setItem('indezy.cashflow.startingBalance', '25000');
    const f1 = TestBed.createComponent(CashflowComponent);
    expect(f1.componentInstance.startingBalance).toBe(25000);

    localStorage.setItem('indezy.cashflow.startingBalance', '-5');
    const f2 = TestBed.createComponent(CashflowComponent);
    expect(f2.componentInstance.startingBalance).toBe(15000);

    // Storage errors are swallowed cleanly
    spyOn(Storage.prototype, 'getItem').and.throwError('denied');
    spyOn(Storage.prototype, 'setItem').and.throwError('denied');
    const f3 = TestBed.createComponent(CashflowComponent);
    expect(f3.componentInstance.startingBalance).toBe(15000);
    f3.componentInstance.startingBalance = Number.NaN;
    expect(() => f3.componentInstance.loadForecast()).not.toThrow();
  });

  it('handles empty timeline and unavailable 2D canvas context gracefully', fakeAsync(() => {
    api.forecast.and.returnValue(of({ ...sampleForecast, timeline: [] }));
    component.loadForecast();
    tick(10);
    expect(component.activeForecast?.timeline).toEqual([]);

    api.forecast.and.returnValue(of(sampleForecast));
    const dprSpy = spyOnProperty(window, 'devicePixelRatio', 'get').and.returnValue(0);
    component.loadForecast();
    fixture.detectChanges();
    tick(10);
    dprSpy.and.callThrough();

    component.loadForecast();
    fixture.detectChanges();
    const canvas = fixture.nativeElement.querySelector('canvas') as HTMLCanvasElement | null;
    if (canvas) {
      spyOn(canvas, 'getContext').and.returnValue(null);
    }
    tick(10);
    expect(component.activeForecast?.timeline.length).toBe(2);
  }));
});
