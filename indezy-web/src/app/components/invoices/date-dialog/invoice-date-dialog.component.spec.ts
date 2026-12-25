import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';

import { InvoiceDateDialogComponent, InvoiceDateDialogData } from './invoice-date-dialog.component';

describe('InvoiceDateDialogComponent', () => {
  function create(data: InvoiceDateDialogData): InvoiceDateDialogComponent {
    TestBed.configureTestingModule({
      imports: [InvoiceDateDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MAT_DIALOG_DATA, useValue: data }]
    });
    const fixture = TestBed.createComponent(InvoiceDateDialogComponent);
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  it('validates date-only mode and returns the chosen ISO date', () => {
    const comp = create({
      titleKey: 'invoices.issue', messageKey: 'invoices.issueHint', labelKey: 'invoices.issueDate',
      confirmKey: 'common.confirm', date: '2026-12-10', max: '2026-12-15'
    });
    expect(comp.valid).toBeTrue();
    expect(comp.result).toBe('2026-12-10');

    comp.date = '2026-12-20';
    expect(comp.valid).toBeFalse();
    comp.date = '';
    expect(comp.valid).toBeFalse();
  });

  it('validates partial payment amounts, rejects zero/negative/overpayment, and normalizes full payment to null', () => {
    const comp = create({
      titleKey: 'invoices.pay', messageKey: 'invoices.payHint', labelKey: 'invoices.paidOn',
      confirmKey: 'common.confirm', date: '2026-12-10', max: '2026-12-15',
      amountLabelKey: 'invoices.paidAmount', amountHintKey: 'invoices.paidAmountHint',
      amount: 1000, maxAmount: 1000, currencySymbol: '€'
    });
    expect(comp.valid).toBeTrue();
    // Amount matching maxAmount within 0.005 resolves to full payment (amount: null)
    expect(comp.result).toEqual({ date: '2026-12-10', amount: null });

    // Partial payment returns exact numeric amount
    comp.amount = 400;
    expect(comp.valid).toBeTrue();
    expect(comp.result).toEqual({ date: '2026-12-10', amount: 400 });

    // Blank / null amount is valid (full payment)
    comp.amount = null;
    expect(comp.valid).toBeTrue();
    expect(comp.result).toEqual({ date: '2026-12-10', amount: null });

    // Zero, negative, NaN, and overpayment (> maxAmount + 0.001) are invalid
    comp.amount = 0;
    expect(comp.valid).toBeFalse();
    comp.amount = -50;
    expect(comp.valid).toBeFalse();
    comp.amount = Number.NaN;
    expect(comp.valid).toBeFalse();
    comp.amount = 1000.01;
    expect(comp.valid).toBeFalse();
  });
});
