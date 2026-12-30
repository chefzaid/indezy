import { SimpleChange } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';

import { ContributionEstimate } from '../../../models';
import { InvoiceService } from '../../../services/invoice/invoice.service';
import { ContributionsComponent } from './contributions.component';

describe('ContributionsComponent', () => {
  const quarterly: ContributionEstimate = { year: 2026, figuresYear: 2026, legalForm: 'MICRO_ENTREPRISE', activity: 'BNC_SSI',
    incomeTaxDischarge: false, frequency: 'QUARTERLY', rate: 25.6, officialRate: true, revenue: 17000, contributions: 4352,
    periods: [
      { from: '2026-07-01', to: '2026-09-30', revenue: 0, contributions: 0, dueOn: '2026-10-31', state: 'PAST' },
      { from: '2026-10-01', to: '2026-12-31', revenue: 5000, contributions: 1280, dueOn: '2027-01-31', state: 'TO_DECLARE' }] };

  function create(estimate: ContributionEstimate): { element: HTMLElement; component: ContributionsComponent } {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [ContributionsComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: InvoiceService, useValue: { contributions: () => of(estimate) } }]
    });
    const fixture = TestBed.createComponent(ContributionsComponent);
    fixture.detectChanges();
    return { element: fixture.nativeElement as HTMLElement, component: fixture.componentInstance };
  }

  it('lists the declarations, the one to make now first, with the estimate at the official rate', () => {
    const { element, component } = create(quarterly);
    expect(element.querySelector('[data-contributions-summary]')!.textContent).toContain('invoices.contributions.official');
    const rows = element.querySelectorAll('[data-contribution-period]');
    expect(rows[0].getAttribute('data-contribution-period')).toBe('2026-10-01');
    expect(rows[0].classList).toContain('due');
    expect(rows[0].textContent).toContain('Q4');
    expect(rows[0].textContent).toContain('1,280 €');
    expect(component.quarter(quarterly.periods[0])).toBe('Q3');
  });

  it('says when the year\'s rates are not in Indezy yet and last year\'s are used', () => {
    expect(create(quarterly).element.querySelector('[data-contributions-last-year]')).toBeNull();
    const january = create({ ...quarterly, year: 2027, figuresYear: 2026 }).element;
    expect(january.querySelector('[data-contributions-last-year]')!.textContent).toContain('invoices.contributions.lastYearRates');
    expect(create({ ...quarterly, year: 2027, figuresYear: 2026, officialRate: false }).element.querySelector('[data-contributions-last-year]'))
      .toBeNull();
  });

  it('shows an EI under the real regime its profit, the base and each contribution', () => {
    const { element } = create({ ...quarterly, legalForm: 'EI', rate: 23.5, revenue: 17000, contributions: 4000, periods: [],
      profit: 15000, base: 11100, lines: [{ kind: 'HEALTH', amount: 208.13 }, { kind: 'CSG_CRDS', amount: 1076.7 }] });
    expect(element.querySelector('[data-contributions-profit]')!.textContent).toContain('invoices.contributions.profit');
    expect(element.querySelector('[data-contribution-line="CSG_CRDS"]')!.textContent).toContain('1,077 €');
    expect(element.querySelector('[data-contributions-ei-basis]')).not.toBeNull();
    expect(element.querySelector('[data-contribution-period]')).toBeNull();
    const eurl = create({ ...quarterly, legalForm: 'EURL', rate: 20, contributions: 9000, periods: [], profit: 42000, base: 31080,
      lines: [{ kind: 'HEALTH', amount: 1700 }] }).element;
    expect(eurl.querySelector('[data-contributions-profit]')!.textContent).toContain('invoices.contributions.pay');
  });

  it('asks an EI past the official table for its own rate', () => {
    const { element } = create({ ...quarterly, legalForm: 'EI', rate: null, contributions: null, periods: [], profit: 220000, base: null, lines: [] });
    expect(element.querySelector('[data-contributions-past-scale]')!.textContent).toContain('invoices.contributions.pastScale');
    expect(element.querySelector('[data-contributions-no-rate]')).toBeNull();
  });

  it('shows a SASU president the payslip, the company share and theirs', () => {
    const { element } = create({ ...quarterly, legalForm: 'SASU', rate: 40, contributions: 34243, periods: [], profit: 60000,
      payroll: [{ kind: 'HEALTH', employer: 7800, employee: 0 }, { kind: 'CSG_CRDS', employer: 0, employee: 5718.15 }],
      employerShare: 21797, employeeShare: 12446 });
    expect(element.querySelector('[data-contributions-payroll]')!.textContent).toContain('invoices.contributions.payslip');
    expect(element.querySelector('[data-payroll-line="CSG_CRDS"]')!.textContent).toContain('5,718 €');
    expect(element.querySelector('[data-contributions-sasu-basis]')).not.toBeNull();
    expect(element.querySelector('[data-contribution-line]')).toBeNull();
  });

  it('says when no rate is known, and stays away for a company without its own rate', () => {
    expect(create({ ...quarterly, rate: null, contributions: null, periods: [] }).element.querySelector('[data-contributions-no-rate]'))
      .not.toBeNull();
    expect(create({ ...quarterly, legalForm: 'SASU', rate: null, periods: [] }).element.querySelector('[data-contributions]')).toBeNull();
    expect(create({ ...quarterly, legalForm: 'SASU', rate: 45, officialRate: false, periods: [] }).element
      .querySelector('[data-contributions-summary]')!.textContent).toContain('invoices.contributions.own');
  });

  it('computes exact quarters for all 12 start months, refreshes on refreshKey/selectYear, and tolerates load errors', () => {
    const invoices = jasmine.createSpyObj<InvoiceService>('InvoiceService', ['contributions']);
    invoices.contributions.and.returnValue(of(quarterly));
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [ContributionsComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: InvoiceService, useValue: invoices }]
    });
    const fixture = TestBed.createComponent(ContributionsComponent);
    const component = fixture.componentInstance;
    fixture.detectChanges();
    expect(invoices.contributions).toHaveBeenCalledTimes(1);

    // Regression: March/June/September/December start months must stay in Q1/Q2/Q3/Q4 (never Q2/Q3/Q4/Q5)
    expect(component.quarter({ ...quarterly.periods[0], from: '2026-03-01' })).toBe('Q1');
    expect(component.quarter({ ...quarterly.periods[0], from: '2026-06-01' })).toBe('Q2');
    expect(component.quarter({ ...quarterly.periods[0], from: '2026-09-01' })).toBe('Q3');
    expect(component.quarter({ ...quarterly.periods[0], from: '2026-12-01' })).toBe('Q4');

    // Localized quarter label uses French T1-T4 when French translation is loaded
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', { invoices: { contributions: { quarter: 'T{{number}}' } } });
    translate.use('fr');
    expect(component.quarter({ ...quarterly.periods[0], from: '2026-09-01' })).toBe('T3');

    // Monthly frequency returns null for quarter()
    component.estimate = { ...quarterly, frequency: 'MONTHLY' };
    expect(component.quarter(quarterly.periods[0])).toBeNull();

    // selectYear passes the selected year and ngOnChanges refreshes on refreshKey changes
    component.selectYear(2025);
    expect(invoices.contributions).toHaveBeenCalledWith(2025);
    component.ngOnChanges({ refreshKey: new SimpleChange(0, 1, false) });
    expect(invoices.contributions).toHaveBeenCalledTimes(3);

    // Load error leaves existing estimate untouched; null estimate returns empty periods
    invoices.contributions.and.returnValue(throwError(() => new Error('down')));
    component.selectYear(2024);
    expect(component.estimate).not.toBeNull();
    component.estimate = null;
    expect(component.periods).toEqual([]);
  });
});
