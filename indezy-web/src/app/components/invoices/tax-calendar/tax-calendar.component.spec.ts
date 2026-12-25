import { SimpleChange } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';

import { DesSummary, TaxDeadline } from '../../../models';
import { InvoiceService } from '../../../services/invoice/invoice.service';
import { TaxCalendarComponent } from './tax-calendar.component';

describe('TaxCalendarComponent', () => {
  function create(deadlines: TaxDeadline[]): HTMLElement {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [TaxCalendarComponent, TranslateModule.forRoot()],
      providers: [{ provide: InvoiceService, useValue: { taxCalendar: () => of(deadlines) } }]
    });
    const fixture = TestBed.createComponent(TaxCalendarComponent);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('lists the deadlines, the VAT instalments by month with their estimate', () => {
    const element = create([
      { kind: 'CFE', dueOn: '2026-12-15', monthOnly: false, amount: null },
      { kind: 'VAT_INSTALMENT', dueOn: '2027-07-31', monthOnly: true, amount: 1650 }]);
    expect(element.querySelector('[data-tax-deadline="CFE"]')!.textContent).toContain('15 December 2026');
    const vat = element.querySelector('[data-tax-deadline="VAT_INSTALMENT"]')!.textContent!;
    expect(vat).toContain('July 2027');
    expect(vat).toContain('1,650 €');
  });

  it('names the period of a normal-regime VAT return, a month or a quarter', () => {
    const element = create([
      { kind: 'VAT_PERIOD_RETURN', dueOn: '2026-12-17', monthOnly: false, amount: 400, covers: '2026-11', months: 1 },
      { kind: 'VAT_PERIOD_RETURN', dueOn: '2027-04-21', monthOnly: false, amount: null, covers: '2027-01', months: 3 }]);
    const returns = element.querySelectorAll('[data-tax-deadline="VAT_PERIOD_RETURN"]');
    expect(returns.length).toBe(2);
    expect(returns[0].textContent).toContain('invoices.taxCalendar.monthReturn');
    expect(returns[0].textContent).toContain('17 December 2026');
    expect(returns[0].textContent).toContain('400 €');
    expect(returns[1].textContent).toContain('invoices.taxCalendar.quarterReturn');
    expect(returns[1].textContent).not.toContain('€');
  });

  it('stays away without a deadline', () => {
    expect(create([]).querySelector('[data-tax-calendar]')).toBeNull();
  });

  it('loads DES summary on click, reloads on refreshKey change, and tolerates bad input or errors', () => {
    const des: DesSummary = {
      year: 2026, month: 11, dueOn: '2026-12-14', totalEur: 5000,
      lines: [{ buyerName: 'EU Corp', buyerVatNumber: 'BE0123456789', countryCode: 'BE', amountEur: 5000, invoiceCount: 1 }]
    };
    const svc = jasmine.createSpyObj<InvoiceService>('InvoiceService', ['taxCalendar', 'desSummary']);
    svc.taxCalendar.and.returnValue(of([{ kind: 'DES', dueOn: '2026-12-14', monthOnly: false, amount: 5000, covers: '2026-11' }]));
    svc.desSummary.and.returnValue(of(des));

    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [TaxCalendarComponent, TranslateModule.forRoot()],
      providers: [{ provide: InvoiceService, useValue: svc }]
    });
    const fixture = TestBed.createComponent(TaxCalendarComponent);
    const comp = fixture.componentInstance;
    // ngOnChanges before ngOnInit is ignored
    comp.ngOnChanges({ refreshKey: new SimpleChange(0, 1, true) });
    expect(svc.taxCalendar).not.toHaveBeenCalled();

    fixture.detectChanges();
    expect(svc.taxCalendar).toHaveBeenCalledTimes(1);

    // Invalid covers string ignored; valid DES click loads summary
    comp.openDes('invalid');
    expect(svc.desSummary).not.toHaveBeenCalled();
    (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('[data-open-des]')!.click();
    fixture.detectChanges();
    expect(svc.desSummary).toHaveBeenCalledWith(2026, 11);
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-des-summary]')!.textContent).toContain('BE0123456789');

    // DES error swallowed cleanly; refreshKey change reloads; non-array & error responses handled safely
    svc.desSummary.and.returnValue(throwError(() => new Error('500')));
    comp.openDes('2026-10');

    svc.taxCalendar.and.returnValue(of(null as unknown as TaxDeadline[]));
    comp.ngOnChanges({ refreshKey: new SimpleChange(1, 2, false) });
    expect(comp.deadlines).toEqual([]);

    svc.taxCalendar.and.returnValue(throwError(() => new Error('down')));
    comp.ngOnChanges({ refreshKey: new SimpleChange(2, 3, false) });
    comp.ngOnChanges({});
    expect(svc.taxCalendar).toHaveBeenCalledTimes(3);
  });
});
