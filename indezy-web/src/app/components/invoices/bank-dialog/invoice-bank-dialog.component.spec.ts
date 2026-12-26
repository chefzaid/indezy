import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';

import { BankMatch, Invoice } from '../../../models';
import { InvoiceService } from '../../../services/invoice/invoice.service';
import { InvoiceBankDialogComponent, STATEMENT_MAX_BYTES } from './invoice-bank-dialog.component';
import en from '../../../../assets/i18n/en.json';

describe('InvoiceBankDialogComponent', () => {
  const matches: BankMatch[] = [
    { date: '2026-11-20', label: 'VIR SEPA FACT F2026 0001', amount: 1234.56, invoiceId: 7, invoiceNumber: 'F2026-0001', clientName: 'Acme',
      reason: 'NUMBER' },
    { date: '2026-11-21', label: 'REMISE CHEQUE', amount: 77.77, invoiceId: null, invoiceNumber: null, clientName: null, reason: null },
    { date: '2026-11-22', label: 'VIR BETA', amount: 900, invoiceId: 8, invoiceNumber: 'F2026-0002', clientName: 'Beta', reason: 'CLIENT' }];

  function create(openInvoices: Invoice[] = []) {
    const invoices = jasmine.createSpyObj('InvoiceService', ['reconcile', 'setPaid']);
    const dialog = jasmine.createSpyObj('MatDialogRef', ['close']);
    TestBed.configureTestingModule({
      imports: [InvoiceBankDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: InvoiceService, useValue: invoices },
        { provide: MatDialogRef, useValue: dialog },
        { provide: MAT_DIALOG_DATA, useValue: { openInvoices } },
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(InvoiceBankDialogComponent);
    fixture.detectChanges();
    return { fixture, component: fixture.componentInstance, invoices, dialog };
  }

  it('lists the credits with their invoices ticked, then marks those kept paid on their day', () => {
    const { fixture, component, invoices, dialog } = create();
    invoices.reconcile.and.returnValue(of(matches));
    component.match('Date;Libellé;Montant');
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;
    expect(element.querySelector('[data-bank-summary]')!.textContent).toContain('Credits read: 3, matched with an invoice: 2.');
    expect(element.querySelector('[data-bank-credit="0"]')!.textContent).toContain('Its number is in the label');
    expect(element.querySelector('[data-bank-credit="1"]')!.textContent).toContain('No invoice found');
    expect([...component.kept]).toEqual([0, 2]);
    expect(element.querySelector('[data-bank-mark-paid]')!.textContent).toContain('Mark 2 invoices paid');

    component.toggle(2);
    expect([...component.kept]).toEqual([0]);
    const paid = { id: 7, status: 'PAID' } as Invoice;
    invoices.setPaid.and.returnValue(of(paid));
    component.markPaid();
    expect(invoices.setPaid).toHaveBeenCalledOnceWith(7, '2026-11-20');
    expect(dialog.close).toHaveBeenCalledWith([paid]);
  });

  it('says when the statement holds no credit, is too large or cannot be read or saved', () => {
    const { fixture, component, invoices } = create();
    invoices.reconcile.and.returnValue(of([]));
    component.match('x');
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-bank-none]')).not.toBeNull();

    const big = new File(['x'], 'big.csv');
    Object.defineProperty(big, 'size', { value: STATEMENT_MAX_BYTES + 1 });
    component.read({ target: { files: [big] } } as unknown as Event);
    expect(component.error).toBe('invoices.bank.tooLarge');
    component.read({ target: { files: [] } } as unknown as Event);

    invoices.reconcile.and.returnValue(throwError(() => new Error('400')));
    component.match('x');
    expect(component.error).toBe('invoices.bank.readError');

    invoices.reconcile.and.returnValue(of(matches));
    component.match('x');
    invoices.setPaid.and.returnValue(throwError(() => new Error('409')));
    component.markPaid();
    expect(component.error).toBe('invoices.bank.saveError');
    expect(component.saving).toBeFalse();
  });

  it('keeps each invoice paid when a later one fails, and pays only the others when tried again', () => {
    const { component, invoices, dialog } = create();
    invoices.reconcile.and.returnValue(of(matches));
    component.match('x');
    const first = { id: 7, status: 'PAID' } as Invoice;
    const second = { id: 9, status: 'PAID' } as Invoice;
    invoices.setPaid.and.returnValues(of(first), throwError(() => new Error('down')), of(second));
    component.markPaid();
    expect(component.error).toBe('invoices.bank.saveError');
    expect(component.updated).toEqual([first]);
    expect([...component.kept]).toEqual([2]);

    component.markPaid();
    expect(invoices.setPaid).toHaveBeenCalledTimes(3);
    expect(dialog.close).toHaveBeenCalledWith([first, second]);
  });

  it('reads the chosen file before matching it', async () => {
    const { component, invoices } = create();
    invoices.reconcile.and.returnValue(of(matches));
    component.read({ target: { files: [new File(['Date;Libellé;Montant\n'], 's.csv')] } } as unknown as Event);
    await new Promise(resolve => setTimeout(resolve, 20));
    expect(invoices.reconcile).toHaveBeenCalledWith('Date;Libellé;Montant\n');
  });

  it('manually assigns an open invoice to an unmatched row, excludes taken invoices, and guards toggle/markPaid/file errors', async () => {
    const inv7 = { id: 7, number: 'F2026-0001', clientName: 'Acme', total: 1234.56, remainingAmount: 1234.56 } as Invoice;
    const inv99 = { id: 99, number: 'F2026-0099', clientName: 'Gamma', total: 77.77 } as Invoice;
    const { fixture, component, invoices } = create([inv7, inv99]);

    // Guards before matches are loaded
    expect(component.matched()).toEqual([]);
    expect(component.availableInvoices(0).map(i => i.id)).toEqual([7, 99]);
    component.assignInvoice(0, 99);
    component.markPaid();
    expect(invoices.setPaid).not.toHaveBeenCalled();

    invoices.reconcile.and.returnValue(of(matches));
    component.match('csv');
    fixture.detectChanges();

    // Row 1 is unmatched; invoice 7 is taken by row 0, so only 99 is available for row 1
    expect(component.availableInvoices(1).map(i => i.id)).toEqual([99]);
    // Null or unknown invoice id is a no-op
    component.assignInvoice(1, null);
    component.assignInvoice(1, 777);
    expect(component.matches![1].invoiceId).toBeNull();

    // Assigning 99 updates row 1 and checks it in kept
    component.assignInvoice(1, 99);
    expect(component.matches![1].invoiceId).toBe(99);
    expect(component.matches![1].invoiceNumber).toBe('F2026-0099');
    expect(component.kept.has(1)).toBeTrue();

    // Toggle off and back on
    component.toggle(1);
    expect(component.kept.has(1)).toBeFalse();
    component.toggle(1);
    expect(component.kept.has(1)).toBeTrue();

    // File.text() rejection sets readError
    const unreadable = { size: 10, text: () => Promise.reject(new Error('io')) } as unknown as File;
    component.read({ target: { files: [unreadable] } } as unknown as Event);
    await new Promise(resolve => setTimeout(resolve, 20));
    expect(component.error).toBe('invoices.bank.readError');

    // Optional MAT_DIALOG_DATA omitted defaults openInvoices to []
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [InvoiceBankDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: InvoiceService, useValue: invoices },
        { provide: MatDialogRef, useValue: jasmine.createSpyObj('MatDialogRef', ['close']) }
      ]
    });
    expect(TestBed.createComponent(InvoiceBankDialogComponent).componentInstance.openInvoices).toEqual([]);
  });
});
