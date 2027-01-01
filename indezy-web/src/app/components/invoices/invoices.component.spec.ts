import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { BehaviorSubject, of, throwError } from 'rxjs';

import { BillingIdentity, ClientDto, Expense, Invoice, InvoiceDraft, InvoiceableReport, ProjectDto } from '../../models';
import { AuthService } from '../../services/auth/auth.service';
import { BillingService } from '../../services/billing/billing.service';
import { ClientService } from '../../services/client/client.service';
import { ExpenseService } from '../../services/expense/expense.service';
import { InvoiceService } from '../../services/invoice/invoice.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ProjectService } from '../../services/project/project.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { InvoicesComponent } from './invoices.component';
import { InvoiceBankDialogComponent } from './bank-dialog/invoice-bank-dialog.component';
import { ClientEmailDialogComponent, ClientEmailDialogData } from '../../shared/components/client-email-dialog/client-email-dialog.component';
import { InvoiceReportDialogComponent } from './report-dialog/invoice-report-dialog.component';
import en from '../../../assets/i18n/en.json';

describe('InvoicesComponent', () => {
  let invoiceService: jasmine.SpyObj<InvoiceService>;
  let expenseService: jasmine.SpyObj<ExpenseService>;
  let queryParams$: BehaviorSubject<ReturnType<typeof convertToParamMap>>;
  let dialog: jasmine.SpyObj<MatDialog>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let user: { id: number } | null;
  const invoice = (id: number, changes: Partial<Invoice> = {}): Invoice => ({
    id, kind: 'INVOICE', creditedInvoiceId: null, creditedNumber: null, number: null, status: 'DRAFT', overdue: false, clientId: 3, clientName: 'Acme', projectId: 8, projectRole: 'Java lead',
    activityReportId: null, issueDate: null, dueDate: null, periodStart: '2026-10-01', periodEnd: '2026-10-31', language: 'FR',
    notes: null, lines: [], totalExcludingVat: 1000, vat: 0, total: 1000, paidOn: null, createdAt: '2026-10-27T10:00:00', ...changes
  });
  const draft = invoice(1, { version: 2 });
  const issued = invoice(2, { number: 'F2026-0001', status: 'ISSUED', dueDate: '2026-11-30', total: 2000 });
  const late = invoice(3, { number: 'F2026-0002', status: 'ISSUED', overdue: true, total: 500,
    lateFees: { daysLate: 12, amountDue: 500, rate: 12.15, interest: 2, indemnity: 40 } });
  const paid = invoice(4, { number: 'F2026-0003', status: 'PAID', paidOn: '2026-10-20', language: 'EN' });
  const billing = { complete: false, vatExempt: false, vatRate: 20 } as BillingIdentity;
  const november: InvoiceableReport = { reportId: 31, projectId: 8, projectRole: 'Java lead', clientName: 'Acme', year: 2026, month: 11,
    status: 'DRAFT', workedDays: 2.5, dailyRate: 600, amount: 1500 };
  let reports: InvoiceableReport[] = [];
  const closing = (result: unknown) => dialog.open.and.returnValue({ afterClosed: () => of(result) } as MatDialogRef<unknown>);

  function create(list = of([draft, issued, late, paid]), expenses: Expense[] = []): ComponentFixture<InvoicesComponent> {
    invoiceService = jasmine.createSpyObj('InvoiceService', ['list', 'create', 'update', 'delete', 'issue', 'setPaid', 'downloadPdf', 'downloadDocx',
      'creditNote', 'exportYear', 'invoiceableReports', 'fromReport', 'ceilings', 'contributions', 'taxCalendar', 'sendByEmail']);
    expenseService = jasmine.createSpyObj('ExpenseService', ['list']);
    expenseService.list.and.returnValue(of(expenses));
    queryParams$ = new BehaviorSubject(convertToParamMap({}));
    invoiceService.taxCalendar.and.returnValue(of([]));
    invoiceService.contributions.and.returnValue(of({ year: 2026, figuresYear: 2026, legalForm: null, activity: 'BNC_SSI',
      incomeTaxDischarge: false, frequency: 'MONTHLY', rate: null, officialRate: false, revenue: 0, contributions: null, periods: [] }));
    invoiceService.list.and.returnValue(list);
    invoiceService.ceilings.and.returnValue(of({ year: 2026, figuresYear: 2026, legalForm: null, vatExempt: false, received: 0,
      receivedLastYear: 0, outstanding: 0, micro: null, vat: null }));
    invoiceService.invoiceableReports.and.returnValue(of(reports));
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    TestBed.configureTestingModule({
      imports: [InvoicesComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: InvoiceService, useValue: invoiceService },
        { provide: ExpenseService, useValue: expenseService },
        { provide: ActivatedRoute, useValue: { queryParamMap: queryParams$.asObservable() } },
        { provide: BillingService, useValue: { identity: () => of(billing) } },
        { provide: ClientService, useValue: { getForCurrentFreelance: () => of([{ id: 4, companyName: 'Zeta' }, { id: 3, companyName: 'Acme' }] as ClientDto[]) } },
        { provide: ProjectService, useValue: { getByFreelanceId: () => of([{ id: 8 }] as ProjectDto[]) } },
        { provide: AuthService, useValue: { getUser: () => user } },
        { provide: MatDialog, useValue: dialog },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: NotificationService, useValue: notifications }
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(InvoicesComponent);
    fixture.detectChanges();
    return fixture;
  }

  beforeEach(() => {
    user = { id: 7 };
    reports = [];
  });

  it('writes an invoice in another currency with its symbol, its euros beside, and counts it in euros', () => {
    const dollars = invoice(7, { number: 'F2026-0007', status: 'ISSUED', overdue: true, total: 1000, currency: 'USD', exchangeRate: 0.92,
      totalInEuros: 920, lateFees: { daysLate: 3, amountDue: 1000, rate: 10, interest: 0.82, indemnity: 40 } });
    const fixture = create(of([dollars, issued]));
    const row: HTMLElement = fixture.nativeElement.querySelector('[data-invoice="7"]');
    expect(row.querySelector('.amount')?.textContent?.replace(/\s+/g, ' ')).toContain('1,000.00 $');
    expect(row.querySelector('[data-in-euros]')?.textContent?.trim()).toBe('≈ 920.00 €');
    expect(row.querySelector('[data-late-fees]')?.textContent?.replace(/\s+/g, ' ').trim())
      .toBe('3 days late: interest 0.82 $ and recovery indemnity 40.00 €');
    expect(fixture.nativeElement.querySelector('[data-invoice="2"] [data-in-euros]')).toBeNull();
    expect(fixture.componentInstance.outstanding).toBe(2920);
    expect(fixture.componentInstance.overdue).toBe(920);
  });

  it('marks a quote\'s deposit invoice and names the quote an invoice bills', () => {
    const fixture = create(of([invoice(6, { kind: 'DEPOSIT', quoteNumber: 'D2026-0001', number: 'F2026-0006', status: 'ISSUED' })]));
    const row: HTMLElement = fixture.nativeElement.querySelector('[data-invoice="6"]');
    expect(row.querySelector('.kind.deposit')?.textContent).toContain('Deposit invoice');
    expect(row.textContent).toContain('quote D2026-0001');
    expect(fixture.componentInstance.outstanding).toBe(1000);
  });

  it('lists the invoices with what is owed and overdue, filtered by status', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;

    expect(component.outstanding).toBe(2500);
    expect(component.overdue).toBe(500);
    expect(element.querySelector('[data-billing-incomplete]')).not.toBeNull();
    expect(element.querySelector('[data-invoice="1"]')?.textContent).toContain('Draft');
    expect(element.querySelector('[data-invoice="3"]')?.textContent).toContain('Overdue');
    // What the overdue invoice is owed on top: the interest at its rate and the indemnity.
    expect(element.querySelector('[data-invoice="3"] [data-late-fees]')?.textContent?.replace(/\s+/g, ' ').trim())
      .toBe('12 days late: interest 2.00 € and recovery indemnity 40.00 €');
    expect(element.querySelector('[data-invoice="1"] [data-late-fees]')).toBeNull();
    const shown = (filter: string) => {
      component.filter = filter as never;
      return component.shown.map(item => item.id);
    };
    expect(shown('DRAFT')).toEqual([1]);
    expect(shown('ISSUED')).toEqual([2]);
    expect(shown('OVERDUE')).toEqual([3]);
    expect(shown('PAID')).toEqual([4]);
    expect(shown('PAID')).toEqual([4]);
    fixture.detectChanges();
    // A screen reader hears how many invoices the filter leaves.
    expect(element.querySelector('[role="status"]')?.textContent?.trim()).toBe('1 invoice');
    expect(shown('ALL')).toEqual([1, 2, 3, 4]);
    fixture.detectChanges();
    // An overdue invoice's payment reminder, for one of its client's contacts.
    const overdue = component.invoices.find(item => item.id === 3)!;
    dialog.open.and.returnValue({ afterClosed: () => of({ ...overdue, remindedOn: '2026-11-25' }) } as never);
    component.remind(overdue);
    expect(dialog.open).toHaveBeenCalledWith(ClientEmailDialogComponent, jasmine.objectContaining({ data: jasmine.objectContaining({ clientId: overdue.clientId }) }));
    // Reminded: the list says so.
    fixture.detectChanges();
    expect(element.querySelector('[data-invoice="3"] [data-reminded-on]')?.textContent).toContain('reminded on Nov 25, 2026');
    dialog.open.and.returnValue({ afterClosed: () => of(undefined) } as never);
    component.remind(overdue);
    expect(component.invoices.find(item => item.id === 3)!.remindedOn).toBe('2026-11-25');
  });

  it('writes a new draft among the clients by name, at the workspace\'s VAT rate', () => {
    const component = create().componentInstance;
    const written = { clientId: 3, language: 'FR', lines: [] };
    closing(written);
    invoiceService.create.and.returnValue(of(invoice(9)));

    component.write();

    const data = dialog.open.calls.mostRecent().args[1]!.data as { clients: ClientDto[]; vatRate: number };
    expect(data.clients.map(client => client.companyName)).toEqual(['Acme', 'Zeta']);
    expect(data.vatRate).toBe(20);
    expect(invoiceService.create).toHaveBeenCalledWith(written as never);
    expect(component.invoices[0].id).toBe(9);
    expect(notifications.success).toHaveBeenCalledWith('invoices.created');
  });

  it('opens the draft again with what was written when it cannot be saved', () => {
    const component = create().componentInstance;
    const written = { clientId: 3, language: 'FR', lines: [{ description: 'Audit', quantity: 1, unitPrice: 600, vatRate: 20 }] };
    closing(written);
    invoiceService.create.and.returnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
    let opened = 0;
    dialog.open.and.callFake(() => ({ afterClosed: () => of(++opened === 1 ? written : undefined) }) as never);

    component.write();

    expect(notifications.error).toHaveBeenCalledWith('invoices.saveError');
    expect(dialog.open).toHaveBeenCalledTimes(2);
    expect((dialog.open.calls.mostRecent().args[1]!.data as { draft: unknown }).draft).toEqual(written);
    expect(invoiceService.create).toHaveBeenCalledTimes(1);
  });

  it('changes a draft, and leaves it when the dialog is cancelled', () => {
    const component = create().componentInstance;
    closing(undefined);
    component.write(draft);
    expect(invoiceService.update).not.toHaveBeenCalled();

    closing({ clientId: 3 });
    invoiceService.update.and.returnValue(of({ ...draft, total: 1500 }));
    component.write(draft);
    expect(invoiceService.update).toHaveBeenCalledWith(1, jasmine.objectContaining({ clientId: 3, version: 2 }));
    expect(component.invoices.find(item => item.id === 1)?.total).toBe(1500);
    expect(notifications.success).toHaveBeenCalledWith('invoices.saved');
  });

  it('reads the invoices again, without opening the draft, when another tab saved it meanwhile', () => {
    const component = create().componentInstance;
    invoiceService.update.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409,
      error: { message: 'This record changed meanwhile: reload it and try again' } })));
    invoiceService.list.and.returnValue(of([{ ...draft, notes: 'From the other tab', version: 3 }]));
    dialog.open.and.callFake(() => ({ afterClosed: () => of({ clientId: 3, language: 'FR', lines: [] }) }) as never);

    component.write(draft);

    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    expect(dialog.open).toHaveBeenCalledTimes(1);
    expect(component.invoices).toEqual([{ ...draft, notes: 'From the other tab', version: 3 }]);

    invoiceService.list.and.returnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
    component.write(draft);
    expect(component.invoices).toEqual([{ ...draft, notes: 'From the other tab', version: 3 }]);
  });

  it('shows the invoices marked paid from a bank statement', () => {
    const component = create().componentInstance;
    closing(undefined);
    component.matchStatement();
    expect(dialog.open).toHaveBeenCalledWith(InvoiceBankDialogComponent, jasmine.any(Object));
    expect(notifications.success).not.toHaveBeenCalled();
    closing([{ ...issued, status: 'PAID', paidOn: '2026-11-20' }]);
    component.matchStatement();
    expect(component.invoices.find(item => item.id === issued.id)?.status).toBe('PAID');
    expect(notifications.success).toHaveBeenCalledWith('invoices.bank.doneOne', 4000, { count: 1 });
  });

  it('counts the months of activity reports to invoice and drafts the one picked', () => {
    reports = [november, { ...november, reportId: 32, month: 10, status: 'VALIDATED' }];
    const fixture = create();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-invoice-from-report] .to-invoice')!.textContent!.trim()).toBe('2');

    const created = invoice(9, { activityReportId: 31, totalExcludingVat: 1500, total: 1500 });
    invoiceService.fromReport.and.returnValue(of(created));
    closing(november);
    fixture.componentInstance.fromReport();
    fixture.detectChanges();
    expect(dialog.open).toHaveBeenCalledWith(InvoiceReportDialogComponent, jasmine.objectContaining({ data: reports }));
    expect(invoiceService.fromReport).toHaveBeenCalledWith(8, 2026, 11);
    expect(notifications.success).toHaveBeenCalledWith('invoices.fromReportCreated');
    expect(fixture.componentInstance.invoices[0]).toBe(created);
    expect(fixture.componentInstance.toInvoice.map(report => report.reportId)).toEqual([32]);
    expect(element.querySelector('[data-invoice-from-report] .to-invoice')!.textContent!.trim()).toBe('1');
  });

  it('drafts nothing when no month is picked, and tells why the server refuses one', () => {
    reports = [november];
    const fixture = create();
    closing(undefined);
    fixture.componentInstance.fromReport();
    expect(invoiceService.fromReport).not.toHaveBeenCalled();

    invoiceService.fromReport.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409,
      error: { message: 'The mission has no daily rate to invoice' } })));
    closing(november);
    fixture.componentInstance.fromReport();
    expect(notifications.error).toHaveBeenCalledWith('invoices.errors.noDailyRate');
    expect(fixture.componentInstance.toInvoice).toEqual([november]);

    invoiceService.invoiceableReports.and.returnValue(throwError(() => new Error('down')));
    fixture.componentInstance.fromReport();
    expect(notifications.error).toHaveBeenCalledWith('invoices.loadError');
  });

  it('issues a draft on the chosen date, and tells why the server refuses', () => {
    const component = create().componentInstance;
    closing('2026-10-27');
    invoiceService.issue.and.returnValue(of({ ...draft, status: 'ISSUED', number: 'F2026-0004' }));
    component.issue(draft);
    expect(invoiceService.issue).toHaveBeenCalledWith(1, '2026-10-27', 2);
    expect(component.invoices.find(item => item.id === 1)?.number).toBe('F2026-0004');

    invoiceService.issue.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409,
      error: { message: 'Complete the billing identity before issuing an invoice' } })));
    component.issue(draft);
    expect(notifications.error).toHaveBeenCalledWith('invoices.errors.billing');

    closing(undefined);
    invoiceService.issue.calls.reset();
    component.issue(draft);
    expect(invoiceService.issue).not.toHaveBeenCalled();
  });

  it('records a payment and takes it back', () => {
    const component = create().componentInstance;
    closing('2026-10-26');
    invoiceService.setPaid.and.returnValue(of({ ...issued, status: 'PAID', paidOn: '2026-10-26' }));
    component.markPaid(issued);
    expect(invoiceService.setPaid).toHaveBeenCalledWith(2, '2026-10-26');
    expect(notifications.success).toHaveBeenCalledWith('invoices.paidDone');

    closing(undefined);
    component.markPaid(issued);
    expect(invoiceService.setPaid).toHaveBeenCalledTimes(1);

    invoiceService.setPaid.and.returnValue(of({ ...paid, status: 'ISSUED', paidOn: null }));
    component.markUnpaid(paid);
    expect(invoiceService.setPaid).toHaveBeenCalledWith(4, null);
  });

  it('drafts a credit note of an issued invoice and opens it, then counts it off what is owed', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const note = invoice(5, { kind: 'CREDIT_NOTE', creditedInvoiceId: 2, creditedNumber: 'F2026-0001', total: 300 });
    invoiceService.creditNote.and.returnValue(of(note));
    closing(undefined);

    component.creditNote(issued);

    expect(component.invoices[0]).toEqual(note);
    expect(notifications.success).toHaveBeenCalledWith('invoices.creditNoteCreated');
    expect(dialog.open).toHaveBeenCalled();
    expect(component.outstanding).toBe(2500);
    component.invoices = [{ ...note, status: 'ISSUED', number: 'F2026-0004' }, ...component.invoices.slice(1)];
    expect(component.outstanding).toBe(2200);
    component.invoices = [...component.invoices, invoice(9, { kind: 'CREDIT_NOTE', status: 'ISSUED', creditedInvoiceId: 3, total: 200 })];
    expect(component.overdue).toBe(300);
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-invoice="5"]')?.textContent).toContain('-300.00');

    invoiceService.creditNote.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409,
      error: { message: 'A credit note cannot credit more than what is left of its invoice: 0.00' } })));
    component.creditNote(issued);
    expect(notifications.error).toHaveBeenCalledWith('invoices.errors.creditTooHigh');
  });

  it('exports a year with an issued invoice for the accountant, in the interface language', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const link = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    const blob = new Blob(['x']);
    invoiceService.exportYear.and.returnValue(of(blob));
    component.invoices = [...component.invoices, invoice(8, { number: 'F2025-0009', status: 'PAID', issueDate: '2025-12-30' }),
      { ...issued, id: 10, issueDate: '2026-01-05' }, invoice(11, { issueDate: '2024-03-01' })];
    expect(component.exportYears).toEqual([2026, 2025]);

    component.billing = { siret: '55210055400012' } as BillingIdentity;
    component.exportYear(2026, 'FEC');
    expect(invoiceService.exportYear).toHaveBeenCalledWith(2026, 'FEC', 'EN');
    expect(link.download).toBe('552100554FEC20261231.txt');
    component.billing = null;
    component.exportYear(2025, 'FEC');
    expect(link.download).toBe('FEC20251231.txt');
    component.exportYear(2025, 'REGISTER');
    expect(link.download).toBe('invoices-2025.csv');
    TestBed.inject(TranslateService).use('fr');
    component.exportYear(2025, 'REGISTER');
    expect(invoiceService.exportYear).toHaveBeenCalledWith(2025, 'REGISTER', 'FR');
    expect(link.download).toBe('factures-2025.csv');

    invoiceService.exportYear.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.exportYear(2025, 'FEC');
    expect(notifications.error).toHaveBeenCalledWith('invoices.exportError');
  });

  it('offers the export once an invoice is issued', () => {
    const fixture = create(of([draft]));
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-export-invoices]')).toBeNull();
    fixture.componentInstance.invoices = [draft, { ...issued, issueDate: '2026-10-02' }];
    fixture.detectChanges();
    expect(element.querySelector('[data-export-invoices]')).not.toBeNull();
  });

  it('deletes a draft once confirmed', () => {
    const component = create().componentInstance;
    confirm.confirm.and.returnValue(of(false));
    component.remove(draft);
    expect(invoiceService.delete).not.toHaveBeenCalled();

    confirm.confirm.and.returnValue(of(true));
    invoiceService.delete.and.returnValue(of(undefined));
    component.remove(draft);
    expect(component.invoices.map(item => item.id)).toEqual([2, 3, 4]);
    expect(invoiceService.invoiceableReports).toHaveBeenCalledTimes(1);

    // A deleted draft of an activity report frees its month.
    invoiceService.invoiceableReports.and.returnValue(of([november]));
    component.remove(invoice(5, { activityReportId: 31 }));
    expect(component.toInvoice).toEqual([november]);

    invoiceService.delete.and.returnValue(throwError(() => new Error('500')));
    component.remove(issued);
    expect(notifications.error).toHaveBeenCalledWith('common.deleteError');
  });

  it('downloads the PDF under its number in its language', () => {
    const component = create().componentInstance;
    const link = jasmine.createSpyObj('a', ['click']);
    spyOn(document, 'createElement').and.callFake(() => link as never);
    invoiceService.downloadPdf.and.returnValue(of(new Blob(['%PDF'])));

    component.download(paid);
    expect(link.download).toBe('invoice-F2026-0003.pdf');
    component.download(draft);
    expect(link.download).toBe('facture-draft-1.pdf');
    component.download(invoice(6, { kind: 'CREDIT_NOTE', number: 'F2026-0005' }));
    expect(link.download).toBe('avoir-F2026-0005.pdf');
    component.download(invoice(7, { kind: 'CREDIT_NOTE', language: 'EN' }));
    expect(link.download).toBe('credit-note-draft-7.pdf');

    invoiceService.downloadPdf.and.returnValue(throwError(() => new Error('500')));
    component.download(paid);
    expect(notifications.error).toHaveBeenCalledWith('invoices.pdfError');

    // The Word copy under the same name.
    invoiceService.downloadDocx.and.returnValue(of(new Blob(['PK'])));
    component.download(paid, true);
    expect(invoiceService.downloadDocx).toHaveBeenCalledWith(paid.id);
    expect(link.download).toBe('invoice-F2026-0003.docx');
    invoiceService.downloadDocx.and.returnValue(throwError(() => new Error('500')));
    component.download(paid, true);
    expect(notifications.error).toHaveBeenCalledWith('invoices.wordError');
  });

  it('says when the clients cannot be read for a draft', () => {
    const component = create().componentInstance;
    TestBed.inject(ClientService).getForCurrentFreelance = () => throwError(() => new Error('500'));
    component.write();
    expect(dialog.open).not.toHaveBeenCalled();
    expect(notifications.error).toHaveBeenCalledWith('invoices.loadError');
  });

  it('says when the invoices cannot be read, and waits for a workspace', () => {
    create(throwError(() => new Error('500')));
    expect(notifications.error).toHaveBeenCalledWith('invoices.loadError');

    TestBed.resetTestingModule();
    user = null;
    const component = create().componentInstance;
    expect(component.loading).toBeFalse();
    expect(invoiceService.list).not.toHaveBeenCalled();
  });

  it('filters by search, year, client, credit notes, query param q, paginates and clears filters', fakeAsync(() => {
    const credit = invoice(5, { kind: 'CREDIT_NOTE', status: 'ISSUED', number: 'A2025-0001', creditedNumber: 'F2025-0001',
      clientName: 'Zeta', issueDate: '2025-05-10', paidOn: '2026-01-04', notes: 'Refund' });
    const fixture = create(of([draft, issued, late, paid, credit]), [
      { id: 1, spentOn: '2024-06-01', rebillable: true, invoiceId: null } as Expense,
      { id: 2, spentOn: '2024-07-01', rebillable: true, invoiceId: 99 } as Expense
    ]);
    const component = fixture.componentInstance;

    expect(component.exportYears).toEqual([2026, 2025, 2024]);
    expect(component.rebillableExpenses.map(e => e.id)).toEqual([1]);

    component.filter = 'CREDIT_NOTE';
    expect(component.shown.map(i => i.id)).toEqual([5]);
    component.filter = 'ALL';

    component.selectedYear = 2025;
    expect(component.shown.map(i => i.id)).toEqual([5]);
    component.selectedYear = '';

    component.selectedClient = 'Zeta';
    expect(component.shown.map(i => i.id)).toEqual([5]);
    component.selectedClient = '';

    component.onSearchInput('F2025-0001');
    tick(250);
    expect(component.shown.map(i => i.id)).toEqual([5]);
    expect(component.hasActiveFilters).toBeTrue();

    queryParams$.next(convertToParamMap({ q: 'F2026-0003' }));
    expect(component.shown.map(i => i.id)).toEqual([4]);

    component.clearFilters();
    expect(component.hasActiveFilters).toBeFalse();
    expect(component.shown.length).toBe(5);

    component.onPageChange({ pageIndex: 1, pageSize: 2, length: 5 });
    expect(component.safePageIndex).toBe(1);
    expect(component.pagedShown.length).toBe(2);
  }));

  it('sends invoices, deposit invoices and credit notes by email in EN and FR', () => {
    const component = create().componentInstance;
    invoiceService.sendByEmail.and.returnValue(of(undefined));

    const openAndCheck = (inv: Invoice, firstName: string) => {
      component.sendByEmail(inv);
      const data = dialog.open.calls.mostRecent().args[1]!.data as ClientEmailDialogData;
      const msg = data.write(firstName, 'Alice');
      data.deliver!(11, { ...msg, language: data.language ?? 'FR' }).subscribe();
      return { data, msg };
    };

    const frInv = openAndCheck(issued, 'Paul');
    expect(frInv.msg.subject).toBe('Facture F2026-0001 — Java lead');
    expect(frInv.msg.body).toContain('Bonjour Paul,');
    expect(frInv.msg.body).toContain('échéance le');

    const enDeposit = openAndCheck(invoice(6, { kind: 'DEPOSIT', number: 'F2026-0006', language: 'EN', dueDate: '2026-12-01', projectRole: null }), '');
    expect(enDeposit.msg.subject).toBe('Deposit invoice F2026-0006');
    expect(enDeposit.msg.body).toContain('Hello,');
    expect(enDeposit.msg.body).toContain('due on');

    const enCredit = openAndCheck(invoice(7, { kind: 'CREDIT_NOTE', number: 'A2026-0007', language: 'EN', dueDate: null }), 'Sam');
    expect(enCredit.msg.subject).toContain('Credit note A2026-0007');
    expect(enCredit.msg.body).not.toContain('due on');

    const frCredit = openAndCheck(invoice(8, { kind: 'CREDIT_NOTE', number: 'A2026-0008', language: 'FR', dueDate: null }), '');
    expect(frCredit.msg.subject).toContain('Avoir A2026-0008');
    expect(frCredit.msg.body).toContain("l'avoir A2026-0008");

    const frDeposit = openAndCheck(invoice(9, { kind: 'DEPOSIT', number: 'F2026-0009', language: 'FR', dueDate: null }), '');
    expect(frDeposit.msg.subject).toContain("Facture d'acompte F2026-0009");

    const enInv = openAndCheck(invoice(10, { kind: 'INVOICE', number: 'F2026-0010', language: 'EN', dueDate: null }), 'Jane');
    expect(enInv.msg.subject).toContain('Invoice F2026-0010');
    expect(invoiceService.sendByEmail).toHaveBeenCalledTimes(6);
  });

  it('duplicates an invoice shifting the period +1 month, stripping quote deposit deductions, and handles missing periods', () => {
    const component = create().componentInstance;
    closing(undefined);

    const withDeposit = invoice(12, {
      quoteId: 5, periodStart: '2026-10-01', periodEnd: '2026-10-31', currency: 'USD', exchangeRate: 0.92,
      lines: [
        { description: 'Build', quantity: 1, unitPrice: 5000, vatRate: 20 },
        { description: 'Deposit', quantity: -1, unitPrice: 1500, vatRate: 20 }
      ]
    });
    component.duplicate(withDeposit);
    let data = dialog.open.calls.mostRecent().args[1]!.data as { draft: InvoiceDraft };
    expect(data.draft.periodStart).toBe('2026-11-01');
    expect(data.draft.periodEnd).toBe('2026-11-30');
    expect(data.draft.exchangeRate).toBe(0.92);
    expect(data.draft.lines.length).toBe(1);

    const onlyNegative = invoice(13, {
      quoteId: 5, periodStart: 'bad', periodEnd: 'bad',
      lines: [{ description: 'Deposit', quantity: -1, unitPrice: 1500, vatRate: 20 }]
    });
    component.duplicate(onlyNegative);
    data = dialog.open.calls.mostRecent().args[1]!.data as { draft: InvoiceDraft };
    expect(data.draft.periodStart).toBeNull();
    expect(data.draft.lines.length).toBe(1);

    component.duplicate(invoice(14, { periodStart: null, periodEnd: null, lines: [] }));
    data = dialog.open.calls.mostRecent().args[1]!.data as { draft: InvoiceDraft };
    expect(data.draft.periodStart).toBeNull();
  });

  it('records partial payments, deducts them from due amounts, and downloads deposit filenames', () => {
    const partialUsd = invoice(20, { status: 'ISSUED', currency: 'USD', exchangeRate: 0.9, total: 1000, totalInEuros: 900, paidAmount: 500, remainingAmount: 500 });
    const partialEur = invoice(21, { status: 'ISSUED', total: 1000, paidAmount: 400 });
    const component = create(of([partialUsd, partialEur])).componentInstance;
    expect(component.outstanding).toBe(1050);

    closing({ date: '2026-10-28', amount: 250 });
    invoiceService.setPaid.and.returnValue(of({ ...partialUsd, paidAmount: 750 }));
    component.markPaid(partialUsd);
    expect(invoiceService.setPaid).toHaveBeenCalledWith(20, '2026-10-28', 250);

    closing({ date: '2026-10-29', amount: null });
    invoiceService.setPaid.and.returnValue(of({ ...partialEur, status: 'PAID' }));
    component.markPaid(partialEur);
    expect(invoiceService.setPaid).toHaveBeenCalledWith(21, '2026-10-29');

    const link = jasmine.createSpyObj('a', ['click']);
    spyOn(document, 'createElement').and.callFake(() => link as never);
    invoiceService.downloadPdf.and.returnValue(of(new Blob(['%PDF'])));
    component.download(invoice(22, { kind: 'DEPOSIT', number: 'F2026-0022', language: 'FR' }));
    expect(link.download).toBe('facture-acompte-F2026-0022.pdf');
    component.download(invoice(23, { kind: 'DEPOSIT', number: 'F2026-0023', language: 'EN' }));
    expect(link.download).toBe('deposit-invoice-F2026-0023.pdf');
  });

  it('strips spaces from SIRET in FEC export filename and covers dialog/filter/expense guards', () => {
    const dateless = invoice(30, { issueDate: null, periodStart: null, createdAt: undefined as unknown as string });
    const component = create(of([dateless])).componentInstance;
    component.billing = { ...(component.billing ?? {}), siret: '123 456 789 00012' } as never;

    // FEC filename must contain the 9 pure SIREN digits without spaces
    const link = jasmine.createSpyObj('a', ['click']);
    spyOn(document, 'createElement').and.callFake(() => link as never);
    invoiceService.exportYear.and.returnValue(of(new Blob(['fec'])));
    component.exportYear(2026, 'FEC');
    expect(link.download).toBe('123456789FEC20261231.txt');

    // Re-entrant dialog open guards
    component['openingDialog'] = true;
    component.write();
    component.fromReport();
    expect(dialog.open).not.toHaveBeenCalled();
    component['openingDialog'] = false;

    // fromReport error resets openingDialog and notifies
    invoiceService.invoiceableReports.and.returnValue(throwError(() => new Error('fail')));
    component.fromReport();
    expect(component['openingDialog']).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('invoices.loadError');

    // matchStatement with empty/cancelled dialog result does not notify
    closing(undefined);
    component.matchStatement();
    expect(notifications.success).not.toHaveBeenCalled();

    // remind with non-object dialog result leaves list unchanged
    closing(undefined);
    component.remind(dateless);
    expect(component.invoices.length).toBe(1);

    // selectedYear filter against dateless invoice excludes it
    component.selectedYear = 2026;
    component.recomputeView();
    expect(component.shown.length).toBe(0);
    component.clearFilters();
    expect(component.shown.length).toBe(1);
  });

  it('covers billing default vatRate/notes fallbacks, credit-note rebillable exclusion, sendByEmail defaults, and reload/expense errors', () => {
    const component = create().componentInstance;

    // billing with vatExempt=false & undefined vatRate/invoiceNotes + null billing + credit note write()
    component.billing = { vatExempt: false } as unknown as BillingIdentity;
    closing(undefined);
    component.write();
    expect(dialog.open.calls.mostRecent().args[1]).toEqual(jasmine.objectContaining({
      data: jasmine.objectContaining({ vatRate: 20, defaultNotes: null })
    }));

    component.billing = null;
    component.write();
    expect(dialog.open.calls.mostRecent().args[1]).toEqual(jasmine.objectContaining({
      data: jasmine.objectContaining({ vatRate: 0, defaultNotes: null })
    }));

    const creditNote = { ...draft, id: 99, kind: 'CREDIT_NOTE' as const, number: null, currency: undefined as unknown as 'EUR', projectId: undefined as unknown as null };
    component.write(creditNote);
    expect(dialog.open.calls.mostRecent().args[1]).toEqual(jasmine.objectContaining({
      data: jasmine.objectContaining({ rebillableExpenses: [] })
    }));

    // sendByEmail with null number, undefined currency, undefined projectId
    closing(undefined);
    component.sendByEmail(creditNote);
    expect(dialog.open).toHaveBeenCalled();

    // reload() when user is present & fails vs absent
    invoiceService.list.and.returnValue(throwError(() => new Error('down')));
    component['reload']();
    user = null;
    invoiceService.list.calls.reset();
    component['reload']();
    expect(invoiceService.list).not.toHaveBeenCalled();

    // loadInvoiceable() error handled silently
    invoiceService.invoiceableReports.and.returnValue(throwError(() => new Error('down')));
    component['loadInvoiceable']();

    // loadExpenseYears() with missing spentOn, error, and null expenseService
    expenseService.list.and.returnValues(
      of([{ id: 1, spentOn: undefined, rebillable: true, invoiceId: null } as unknown as Expense]),
      throwError(() => new Error('down'))
    );
    component['loadExpenseYears']();
    expect(component.expenseYears).toEqual([]);
    component['loadExpenseYears']();

    (component as unknown as { expenseService: unknown }).expenseService = null;
    component['loadExpenseYears']();
  });

  it('handles remind 409 conflict reload, forwards versions on issue/pay/unpay, and respects busy guards', () => {
    const component = create().componentInstance;
    const versionedIssued = { ...issued, version: 5 };
    const versionedPaid = { ...paid, version: 6 };

    // remind() conflict reloads list and shows error
    closing('conflict');
    invoiceService.list.calls.reset();
    component.remind({ ...issued, overdue: true });
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    expect(invoiceService.list).toHaveBeenCalled();

    // busy guards on issue, markUnpaid, remove, creditNote
    component.busyInvoiceIds.add(draft.id);
    dialog.open.calls.reset();
    component.issue(draft);
    component.remove(draft);
    expect(dialog.open).not.toHaveBeenCalled();
    component.busyInvoiceIds.delete(draft.id);

    component.busyInvoiceIds.add(paid.id);
    invoiceService.setPaid.calls.reset();
    component.markUnpaid(paid);
    expect(invoiceService.setPaid).not.toHaveBeenCalled();
    component.busyInvoiceIds.delete(paid.id);

    component.creatingCreditNote = true;
    invoiceService.creditNote.calls.reset();
    component.creditNote(issued);
    expect(invoiceService.creditNote).not.toHaveBeenCalled();
    component.creatingCreditNote = false;

    // versioned markPaid (string, object with amount, object without amount) & versioned markUnpaid
    invoiceService.setPaid.and.returnValue(of(versionedPaid));
    closing('2026-10-26');
    component.markPaid(versionedIssued);
    expect(invoiceService.setPaid).toHaveBeenCalledWith(2, '2026-10-26', undefined, 5);

    closing({ date: '2026-10-26', amount: 500 });
    component.markPaid(versionedIssued);
    expect(invoiceService.setPaid).toHaveBeenCalledWith(2, '2026-10-26', 500, 5);

    closing({ date: '2026-10-26', amount: null });
    component.markPaid(versionedIssued);
    expect(invoiceService.setPaid).toHaveBeenCalledWith(2, '2026-10-26', undefined, 5);

    invoiceService.setPaid.and.returnValue(of(versionedIssued));
    component.markUnpaid(versionedPaid);
    expect(invoiceService.setPaid).toHaveBeenCalledWith(4, null, undefined, 6);

    // issue without version
    const unversionedDraft = { ...draft, version: undefined };
    closing('2026-10-27');
    invoiceService.issue.and.returnValue(of({ ...unversionedDraft, status: 'ISSUED' as const }));
    component.issue(unversionedDraft);
    expect(invoiceService.issue).toHaveBeenCalledWith(1, '2026-10-27');

    // versioned creditNote passes version and reloads on 409 conflict
    const listBefore = invoiceService.list.calls.count();
    invoiceService.creditNote.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'changed meanwhile' } })));
    component.creditNote(versionedIssued);
    expect(invoiceService.creditNote).toHaveBeenCalledWith(2, 5);
    expect(invoiceService.list.calls.count()).toBeGreaterThan(listBefore);
  });
});
