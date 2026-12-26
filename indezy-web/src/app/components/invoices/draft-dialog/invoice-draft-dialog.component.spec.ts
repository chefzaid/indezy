import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';

import { ClientDto, Expense, Invoice, InvoiceDraft, ProjectDto, Quote, QuoteDraft } from '../../../models';
import { InvoiceService } from '../../../services/invoice/invoice.service';
import { InvoiceDraftDialogComponent, InvoiceDraftDialogData } from './invoice-draft-dialog.component';

describe('InvoiceDraftDialogComponent', () => {
  let close: jasmine.Spy;
  const clients = [{ id: 3, companyName: 'Acme' }, { id: 4, companyName: 'Alten' }] as ClientDto[];
  const projects = [{ id: 8, role: 'Java lead', clientId: 3, middlemanId: 4 }, { id: 9, role: 'Architect', clientId: 3 }] as ProjectDto[];

  function create(data: Partial<InvoiceDraftDialogData> = {}): InvoiceDraftDialogComponent {
    close = jasmine.createSpy('close');
    TestBed.configureTestingModule({
      imports: [InvoiceDraftDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: MAT_DIALOG_DATA, useValue: { clients, projects, vatRate: 20, ...data } },
        { provide: MatDialogRef, useValue: { close } }]
    });
    const fixture = TestBed.createComponent(InvoiceDraftDialogComponent);
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  it('starts a new draft with one line at the workspace\'s VAT rate and counts its totals as the server does', () => {
    const component = create();
    expect(component.titleKey).toBe('invoices.newTitle');
    expect(component.lines.length).toBe(1);
    component.lines.at(0).patchValue({ description: 'Audit', quantity: 18.5, unitPrice: 633.33 });
    component.addLine();
    component.lines.at(1).patchValue({ description: 'Frais', quantity: 1, unitPrice: 0.05, vatRate: 5.5 });

    expect(component.totals.excludingVat).toBeCloseTo(11716.66, 2);
    expect(component.totals.vat).toBeCloseTo(2343.32, 2);
    expect(component.totals.total).toBeCloseTo(14059.98, 2);
    component.removeLine(1);
    expect(component.lines.length).toBe(1);

    // Half a day at 16.65: 8.325 is 8.33, as the server rounds it (HALF_UP), not 8.32 from 832.4999… cents; its VAT 1.67.
    component.lines.at(0).patchValue({ quantity: 0.5, unitPrice: 16.65, vatRate: 20 });
    expect(component.totals).toEqual({ excludingVat: 8.33, vat: 1.67, total: 10 });
  });

  it('offers the missions of the chosen client, as client or ESN, and drops one that no longer fits', () => {
    const component = create();
    component.form.patchValue({ clientId: 4, projectId: 8 });
    expect(component.projects.map(project => project.id)).toEqual([8]);
    component.form.patchValue({ clientId: 3 });
    component.clientChanged();
    expect(component.form.value.projectId).toBe(8);
    component.form.patchValue({ clientId: 4, projectId: 9 });
    component.clientChanged();
    expect(component.form.value.projectId).toBeNull();
  });

  it('changes a draft and closes with it, trimmed', () => {
    const invoice = { id: 5, clientId: 3, projectId: 9, periodStart: '2026-10-01', periodEnd: '2026-10-31', language: 'EN', notes: 'PO 12',
      lines: [{ description: 'Audit', quantity: 2, unitPrice: 700, vatRate: 0 }] } as unknown as Invoice;
    const component = create({ invoice, vatRate: 0 });
    expect(component.titleKey).toBe('invoices.editTitle');
    expect(component.form.value.language).toBe('EN');
    component.lines.at(0).patchValue({ description: ' Audit SI ' });
    component.form.patchValue({ notes: ' ' });

    component.save();

    expect(close).toHaveBeenCalledWith({ clientId: 3, projectId: 9, periodStart: '2026-10-01', periodEnd: '2026-10-31', language: 'EN',
      notes: null, lines: [{ description: 'Audit SI', quantity: 2, unitPrice: 700, vatRate: 0 }], currency: 'EUR', exchangeRate: null });
  });

  it('opens again with what was written and not saved', () => {
    const draft = { clientId: 3, projectId: 9, periodStart: '2026-11-01', periodEnd: '2026-11-30', language: 'FR', notes: 'Bon de commande 7',
      lines: [{ description: 'Audit', quantity: 3, unitPrice: 650, vatRate: 20 }, { description: 'Atelier', quantity: 1, unitPrice: 400, vatRate: 20 }],
      currency: 'EUR', exchangeRate: null } as InvoiceDraft;
    const component = create({ draft });
    expect(component.titleKey).toBe('invoices.newTitle');
    expect(component.lines.length).toBe(2);
    component.save();
    expect(close).toHaveBeenCalledWith(draft);
  });

  it('writes an invoice in another currency with its rate to the euro, and shows its total in euros', () => {
    const component = create({ vatRate: 0 });
    expect(component.foreign).toBeFalse();
    expect(component.symbol).toBe('€');
    component.form.patchValue({ clientId: 3, currency: 'USD', exchangeRate: 0.92 });
    component.lines.at(0).patchValue({ description: 'Review', unitPrice: 1000 });

    expect(component.foreign).toBeTrue();
    expect(component.symbol).toBe('$');
    expect(component.totalInEuros).toBe(920);
    component.form.patchValue({ exchangeRate: -1 });
    component.save();
    expect(close).not.toHaveBeenCalled();
    component.form.patchValue({ exchangeRate: 0.92 });
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ currency: 'USD', exchangeRate: 0.92 }));

    // Back to the euro, the rate is dropped.
    close.calls.reset();
    component.form.patchValue({ currency: 'EUR' });
    expect(component.totalInEuros).toBeNull();
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ currency: 'EUR', exchangeRate: null }));
  });

  it('keeps a credit note\'s client', () => {
    const note = { id: 6, kind: 'CREDIT_NOTE', clientId: 3, projectId: null, language: 'FR', currency: 'GBP', exchangeRate: 1.15,
      lines: [{ description: 'Audit', quantity: 1, unitPrice: 700, vatRate: 0 }] } as unknown as Invoice;
    const component = create({ invoice: note });
    expect(component.form.controls.clientId.disabled).toBeTrue();
    // In the currency and at the rate of its invoice.
    expect(component.form.controls.currency.disabled).toBeTrue();
    expect(component.symbol).toBe('£');
    expect(component.titleKey).toBe('invoices.editCreditNote');
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ clientId: 3 }));
  });

  it('opens again with the quote written and not saved', () => {
    const quoteDraft = { clientId: 3, projectId: null, language: 'EN', validityDays: 15, depositPercent: 30, notes: null,
      lines: [{ description: 'Audit', quantity: 1, unitPrice: 900, vatRate: 20 }] } as QuoteDraft;
    const component = create({ forQuote: true, quoteDraft });
    expect(component.titleKey).toBe('quotes.newTitle');
    expect(component.form.value.validityDays).toBe(15);
    expect(component.lines.length).toBe(1);
  });

  it('writes a quote with how long it holds and the deposit it asks, instead of a period', () => {
    const component = create({ forQuote: true });
    expect(component.titleKey).toBe('quotes.newTitle');
    expect(component.form.value.validityDays).toBe(30);
    component.form.patchValue({ clientId: 3, depositPercent: 101 });
    component.lines.at(0).patchValue({ description: 'Audit', unitPrice: 800 });
    component.save();
    expect(close).not.toHaveBeenCalled();
    component.form.patchValue({ depositPercent: null });
    component.save();
    expect(close).toHaveBeenCalledWith({ clientId: 3, projectId: null, language: 'FR', notes: null, validityDays: 30, depositPercent: null,
      lines: [{ description: 'Audit', quantity: 1, unitPrice: 800, vatRate: 20 }], currency: 'EUR' });
  });

  it('changes a quote draft, keeping its validity and deposit', () => {
    const quote = { id: 5, clientId: 3, projectId: 9, language: 'EN', notes: 'Start in two weeks', validityDays: 15, depositPercent: 30,
      lines: [{ description: 'Audit', quantity: 5, unitPrice: 800, vatRate: 0 }] } as unknown as Quote;
    const component = create({ forQuote: true, quote });
    expect(component.titleKey).toBe('quotes.editTitle');
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ projectId: 9, language: 'EN', validityDays: 15, depositPercent: 30,
      notes: 'Start in two weeks' }));
  });

  it('keeps the dialog open while the draft is incomplete, and stops at fifty lines', () => {
    const component = create();
    component.save();
    expect(close).not.toHaveBeenCalled();
    // A negative quantity takes off; none bills nothing.
    component.form.patchValue({ clientId: 3 });
    component.lines.at(0).patchValue({ description: 'Remise', quantity: 0, unitPrice: 100 });
    component.save();
    expect(close).not.toHaveBeenCalled();
    component.lines.at(0).patchValue({ quantity: -1 });
    expect(component.totals.excludingVat).toBe(-100);
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ lines: [jasmine.objectContaining({ quantity: -1 })] }));
    close.calls.reset();
    for (let index = 1; index < 50; index++) {
      component.addLine();
    }
    expect(component.canAddLine).toBeFalse();
  });

  it('prefills defaultNotes, allows explicitly clearing them, and attaches rebillable expenses sorted by project', () => {
    const expMatching: Expense = {
      id: 11, spentOn: '2026-11-05', label: 'TGV', category: 'TRAVEL', amount: 120, vat: 20, vatRate: 20,
      projectId: 8, projectRole: 'Java lead', notes: 'Lyon', receipt: null, rebillable: true, invoiceId: null,
      distanceKm: null, vehicleHorsepower: null, vehicleElectric: false
    };
    const expOther: Expense = {
      id: 12, spentOn: '2026-11-06', label: null, category: 'MEALS', amount: 30, vat: 3, vatRate: 10,
      projectId: 9, projectRole: null, notes: null, receipt: null, rebillable: true, invoiceId: null,
      distanceKm: null, vehicleHorsepower: null, vehicleElectric: false
    };
    const expInvoiced: Expense = { ...expOther, id: 13, invoiceId: 99 };
    const component = create({ defaultNotes: 'IBAN FR76...', rebillableExpenses: [expOther, expInvoiced, expMatching] });
    expect(component.form.controls.notes.value).toBe('IBAN FR76...');

    component.form.patchValue({ clientId: 3, projectId: 8 });
    expect(component.availableRebillableExpenses.map(e => e.id)).toEqual([11, 12]);

    component.attachExpense(expMatching);
    expect(component.attachedExpenseIds.has(11)).toBeTrue();
    expect(component.lines.at(1).value).toEqual({
      description: 'Frais refacturés (2026-11-05): TGV · Lyon · Java lead',
      quantity: 1,
      unitPrice: 100,
      vatRate: 20
    });
    // Attaching the same expense twice is a no-op
    component.attachExpense(expMatching);
    expect(component.lines.length).toBe(2);

    // Removing an attached expense line detaches its ID so it can be re-attached and is not silently linked on save
    component.removeLine(1);
    expect(component.attachedExpenseIds.has(11)).toBeFalse();
    expect(component.availableRebillableExpenses.map(e => e.id)).toEqual([11, 12]);
    component.attachExpense(expMatching);
    expect(component.attachedExpenseIds.has(11)).toBeTrue();

    // EN language + clearing defaultNotes emits empty string '' (not null); EU reverse charge attaches expense at 0% VAT (HT)
    component.form.patchValue({ language: 'EN', notes: '   ', vatTreatment: 'EU_REVERSE_CHARGE' });
    component.onVatTreatmentChange('EU_REVERSE_CHARGE');
    expect(component.lines.at(0).get('vatRate')?.value).toBe(0);
    expect(component.lines.at(1).get('vatRate')?.value).toBe(0);
    component.attachExpense(expOther);
    expect(component.lines.at(2).value).toEqual({
      description: 'Expense rebilled (2026-11-06)',
      quantity: 1,
      unitPrice: 27,
      vatRate: 0
    });

    // Whitespace-only line description is rejected client-side
    component.lines.at(0).patchValue({ description: '   ', unitPrice: 600 });
    component.save();
    expect(close).not.toHaveBeenCalled();

    component.lines.at(0).patchValue({ description: 'Consulting', unitPrice: 600 });
    component.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({
      notes: '',
      vatTreatment: 'EU_REVERSE_CHARGE',
      expenseIds: [11, 12]
    }));

    // Quote and credit note dialogs hide rebillable expenses
    TestBed.resetTestingModule();
    expect(create({ forQuote: true, rebillableExpenses: [expMatching] }).availableRebillableExpenses).toEqual([]);
    TestBed.resetTestingModule();
    expect(create({ invoice: { id: 6, kind: 'CREDIT_NOTE', clientId: 3, projectId: null, language: 'FR', lines: [] } as unknown as Invoice,
      rebillableExpenses: [expMatching] }).availableRebillableExpenses).toEqual([]);
  });

  it('fetches ECB exchange rates for foreign currencies and handles errors cleanly', () => {
    const invoiceService = jasmine.createSpyObj<InvoiceService>('InvoiceService', ['exchangeRate']);
    invoiceService.exchangeRate.and.returnValue(of({ currency: 'CHF', rateToEur: 1.07, date: '2026-12-20' } as unknown as ReturnType<InvoiceService['exchangeRate']> extends import('rxjs').Observable<infer T> ? T : never));
    close = jasmine.createSpy('close');
    TestBed.configureTestingModule({
      imports: [InvoiceDraftDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MAT_DIALOG_DATA, useValue: { clients, projects, vatRate: 0 } },
        { provide: MatDialogRef, useValue: { close } },
        { provide: InvoiceService, useValue: invoiceService }
      ]
    });
    const fixture = TestBed.createComponent(InvoiceDraftDialogComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    // EUR is a no-op
    component.fetchEcbRate();
    expect(invoiceService.exchangeRate).not.toHaveBeenCalled();

    component.form.patchValue({ currency: 'CHF' });
    const pendingRate = new Subject<{ currency: 'CHF'; rateToEur: number; date: string; source: string }>();
    invoiceService.exchangeRate.and.returnValue(pendingRate.asObservable());
    component.fetchEcbRate();
    component.fetchEcbRate(); // concurrent click ignored while fetchingRate is true
    expect(invoiceService.exchangeRate).toHaveBeenCalledTimes(1);
    pendingRate.next({ currency: 'CHF', rateToEur: 1.07, date: '2026-12-20', source: 'ECB' });
    pendingRate.complete();
    expect(component.form.controls.exchangeRate.value).toBe(1.07);
    expect(component.fetchingRate).toBeFalse();

    // NON_EU_EXPORT and VAT_EXEMPT_FRANCHISE zero out line VAT rates and affect expense unitPrice
    component.form.patchValue({ vatTreatment: 'NON_EU_EXPORT' });
    component.onVatTreatmentChange('NON_EU_EXPORT');
    expect(component.lines.at(0).get('vatRate')?.value).toBe(0);
    component.form.patchValue({ vatTreatment: 'VAT_EXEMPT_FRANCHISE' });
    component.onVatTreatmentChange('VAT_EXEMPT_FRANCHISE');
    expect(component.lines.at(0).get('vatRate')?.value).toBe(0);

    invoiceService.exchangeRate.and.returnValue(throwError(() => new Error('offline')));
    component.fetchEcbRate();
    expect(component.fetchingRate).toBeFalse();

    // vatRate=0 attaches full TTC expense amount
    const exp: Expense = {
      id: 21, spentOn: '2026-11-05', label: 'Hotel', category: 'TRAVEL', amount: 150, vat: 15, vatRate: 10,
      projectId: null, projectRole: null, notes: null, receipt: null, rebillable: true, invoiceId: null,
      distanceKm: null, vehicleHorsepower: null, vehicleElectric: false
    };
    component.attachExpense(exp);
    expect(component.lines.at(1).value.unitPrice).toBe(150);
  });

  it('handles empty draft lines, null currency/language/vatTreatment, unsorted rebillable expenses, and zero-line save guard', () => {
    const exp: Expense = {
      id: 31, spentOn: '2026-11-05', label: 'Train', category: 'TRAVEL', amount: 60, vat: 0, vatRate: 0,
      projectId: 9, projectRole: null, notes: null, receipt: null, rebillable: true, invoiceId: null,
      distanceKm: null, vehicleHorsepower: null, vehicleElectric: false
    };
    const emptyQuoteDraft = { clientId: 3, projectId: null, language: 'FR', validityDays: 30, depositPercent: 20, notes: null, lines: [] } as QuoteDraft;
    const qComp = create({ forQuote: true, quoteDraft: emptyQuoteDraft, defaultNotes: 'Default' });
    expect(qComp.lines.length).toBe(1);
    qComp.lines.at(0).patchValue({ description: 'Scope', quantity: 1, unitPrice: 500, vatRate: 20 });
    qComp.form.patchValue({ language: null, currency: null, notes: 'Custom note' });
    expect(qComp.symbol).toBe('€');
    qComp.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({
      language: 'FR', currency: 'EUR', depositPercent: 20, notes: 'Custom note'
    }));

    TestBed.resetTestingModule();
    const emptyInvDraft = { clientId: 3, projectId: null, language: 'FR', lines: [] } as InvoiceDraft;
    const invComp = create({ draft: emptyInvDraft, rebillableExpenses: [exp] });
    expect(invComp.lines.length).toBe(1);
    expect(invComp.availableRebillableExpenses.map(e => e.id)).toEqual([31]);
    invComp.form.patchValue({ currency: null, language: null });
    expect(invComp.foreign).toBeFalse();
    invComp.fetchEcbRate(); // no InvoiceService / null currency -> safe no-op
    invComp.onVatTreatmentChange(null); // keeps existing vatRate
    expect(invComp.lines.at(0).get('vatRate')?.value).toBe(20);
    invComp.lines.at(0).patchValue({ quantity: null, unitPrice: null, vatRate: null });
    expect(invComp.totals).toEqual({ excludingVat: 0, vat: 0, total: 0 });
    invComp.removeLine(0);
    invComp.save();
    expect(close).not.toHaveBeenCalled();
  });

  it('covers askBeforeClosing predicate, unsorted expense ordering, null vat/notes/currency/language save, and out-of-bounds removeLine', () => {
    const backdrop = new Subject<MouseEvent>();
    const keydown = new Subject<KeyboardEvent>();
    const afterClosed = new Subject<unknown>();
    const realClose = jasmine.createSpy('close');
    const dialogRef = Object.assign(Object.create(MatDialogRef.prototype), {
      close: realClose,
      backdropClick: () => backdrop.asObservable(),
      keydownEvents: () => keydown.asObservable(),
      afterClosed: () => afterClosed.asObservable(),
      disableClose: false
    });
    const expOther: Expense = {
      id: 41, spentOn: '2026-11-01', label: 'Flight', category: 'TRAVEL', amount: 200, vat: null as unknown as number, vatRate: null,
      projectId: 99, projectRole: null, notes: null, receipt: null, rebillable: true, invoiceId: null,
      distanceKm: null, vehicleHorsepower: null, vehicleElectric: false
    };
    const expMatch: Expense = {
      id: 42, spentOn: '2026-11-02', label: 'Hotel', category: 'TRAVEL', amount: 120, vat: 10, vatRate: 10,
      projectId: 9, projectRole: null, notes: null, receipt: null, rebillable: true, invoiceId: null,
      distanceKm: null, vehicleHorsepower: null, vehicleElectric: false
    };
    TestBed.configureTestingModule({
      imports: [InvoiceDraftDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MAT_DIALOG_DATA, useValue: { clients, projects, vatRate: 20, rebillableExpenses: [expOther, expMatch] } },
        { provide: MatDialogRef, useValue: dialogRef }
      ]
    });
    const fixture = TestBed.createComponent(InvoiceDraftDialogComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    // Trigger askBeforeClosing predicate when clean -> closes directly, then when dirty
    keydown.next(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(realClose).toHaveBeenCalledTimes(1);
    realClose.calls.reset();

    // Sort matching projectId first in both original orderings
    component.form.patchValue({ clientId: 3, projectId: 9 });
    expect(component.availableRebillableExpenses.map(e => e.id)).toEqual([42, 41]);
    (component.data as { rebillableExpenses: Expense[] }).rebillableExpenses = [expMatch, expOther];
    expect(component.availableRebillableExpenses.map(e => e.id)).toEqual([42, 41]);

    // Attach expense with vat=null while vatRate=20
    component.attachExpense(expOther);
    expect(component.lines.at(1).value.unitPrice).toBe(200);

    // removeLine with out-of-bounds index
    component.removeLine(99);

    // Save invoice with null notes, null language, null currency
    component.lines.at(0).patchValue({ description: 'Dev', quantity: 1, unitPrice: 500, vatRate: 20 });
    component.form.patchValue({ notes: null, language: null, currency: null });
    component.save();
    expect(realClose).toHaveBeenCalledWith(jasmine.objectContaining({
      language: 'FR', currency: 'EUR', notes: null
    }));

    // askBeforeClosing with dirty form (non-empty predicate true path)
    component.form.markAsDirty();
    backdrop.next(new MouseEvent('click'));
    afterClosed.next(undefined);
    afterClosed.complete();
  });
});
