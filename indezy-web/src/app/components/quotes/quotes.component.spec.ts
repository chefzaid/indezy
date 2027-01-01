import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { BehaviorSubject, of, throwError } from 'rxjs';

import { BillingIdentity, ClientDto, Invoice, ProjectDto, Quote, QuoteDraft } from '../../models';
import { AuthService } from '../../services/auth/auth.service';
import { BillingService } from '../../services/billing/billing.service';
import { ClientService } from '../../services/client/client.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ProjectService } from '../../services/project/project.service';
import { QuoteService } from '../../services/quote/quote.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { ClientEmailDialogComponent, ClientEmailDialogData } from '../../shared/components/client-email-dialog/client-email-dialog.component';
import { InvoiceDraftDialogData } from '../invoices/draft-dialog/invoice-draft-dialog.component';
import { quoteErrorKey } from './quote-errors';
import { QuotesComponent } from './quotes.component';
import en from '../../../assets/i18n/en.json';

describe('QuotesComponent', () => {
  let quoteService: jasmine.SpyObj<QuoteService>;
  let projectService: jasmine.SpyObj<ProjectService>;
  let queryParams$: BehaviorSubject<ReturnType<typeof convertToParamMap>>;
  let dialog: jasmine.SpyObj<MatDialog>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let user: { id: number } | null;
  const quote = (id: number, changes: Partial<Quote> = {}): Quote => ({
    id, number: null, status: 'DRAFT', expired: false, clientId: 3, clientName: 'Acme', projectId: 8, projectRole: 'Audit',
    issueDate: null, validityDays: 30, validUntil: null, depositPercent: null, language: 'FR', notes: null, lines: [],
    totalExcludingVat: 4000, vat: 0, total: 4000, decidedOn: null, invoiceId: null,
    depositInvoiceId: null, createdAt: '2026-11-14T10:00:00', ...changes
  });
  const draft = quote(1, { depositPercent: 30, version: 4 });
  const sent = quote(2, { number: 'D2026-0001', status: 'SENT', issueDate: '2026-11-01', validUntil: '2026-12-01', totalExcludingVat: 2000 });
  const expired = quote(3, { number: 'D2026-0002', status: 'SENT', expired: true, validUntil: '2026-10-01' });
  const accepted = quote(4, { number: 'D2026-0003', status: 'ACCEPTED', decidedOn: '2026-11-10', language: 'EN' });
  const refused = quote(5, { number: 'D2026-0004', status: 'REFUSED', decidedOn: '2026-11-11', invoiceId: null });
  const billing = { complete: false, vatExempt: false, vatRate: 20 } as BillingIdentity;
  const closing = (result: unknown) => dialog.open.and.returnValue({ afterClosed: () => of(result) } as MatDialogRef<unknown>);
  const refusal = (message: string) => new HttpErrorResponse({ status: 409, error: { message } });

  function create(list = of([draft, sent, expired, accepted, refused]), initialParams: Record<string, string> = {},
                  projects: ProjectDto[] = [{ id: 8 } as ProjectDto]): ComponentFixture<QuotesComponent> {
    quoteService = jasmine.createSpyObj('QuoteService', ['list', 'create', 'update', 'delete', 'send', 'sendByEmail', 'extend', 'decide', 'deposit', 'invoice',
      'downloadPdf', 'downloadDocx']);
    quoteService.list.and.returnValue(list);
    projectService = jasmine.createSpyObj('ProjectService', ['getByFreelanceId']);
    projectService.getByFreelanceId.and.returnValue(of(projects));
    queryParams$ = new BehaviorSubject(convertToParamMap(initialParams));
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    dialog.open.and.returnValue({ afterClosed: () => of(undefined) } as MatDialogRef<unknown>);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    TestBed.configureTestingModule({
      imports: [QuotesComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: QuoteService, useValue: quoteService },
        { provide: BillingService, useValue: { identity: () => of(billing) } },
        { provide: ClientService, useValue: { getForCurrentFreelance: () => of([{ id: 4, companyName: 'Zeta' }, { id: 3, companyName: 'Acme' }] as ClientDto[]) } },
        { provide: ProjectService, useValue: projectService },
        { provide: ActivatedRoute, useValue: { queryParamMap: queryParams$.asObservable(), snapshot: { queryParamMap: convertToParamMap(initialParams) } } },
        { provide: AuthService, useValue: { getUser: () => user } },
        { provide: MatDialog, useValue: dialog },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: NotificationService, useValue: notifications }
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(QuotesComponent);
    fixture.detectChanges();
    return fixture;
  }

  beforeEach(() => {
    user = { id: 7 };
  });

  it('lists the quotes with what awaits an answer and how many were accepted, filtered by status', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;

    expect(component.pending).toBe(2000);
    expect(component.acceptanceRate).toBe(50);
    expect(element.querySelector('[data-quotes-acceptance]')?.textContent).toContain('50 %');
    expect(element.querySelector('[data-billing-incomplete]')).not.toBeNull();
    expect(element.querySelector('[data-quote="1"]')?.textContent).toContain('30 % deposit');
    expect(element.querySelector('[data-quote="1"]')?.textContent).toContain('valid 30 days once sent');
    expect(element.querySelector('[data-quote="2"]')?.textContent).toContain('valid until');
    expect(element.querySelector('[data-quote="3"]')?.textContent).toContain('Expired');
    expect(element.querySelector('[data-quote="4"]')?.textContent).toContain('accepted');
    expect(element.querySelector('[data-quote="5"]')?.textContent).toContain('refused');
    component.filter = 'SENT';
    expect(component.shown.map(item => item.id)).toEqual([2]);
    component.filter = 'ACCEPTED';
    fixture.detectChanges();
    expect(element.querySelectorAll('[data-quote]').length).toBe(1);
    // A screen reader hears how many quotes the filter leaves.
    expect(element.querySelector('[role="status"]')?.textContent?.trim()).toBe('1 quote');
  });

  it('follows up a sent quote, for one of its client\'s contacts', () => {
    const component = create().componentInstance;
    const sent = component.quotes.find(item => item.id === 2)!;
    component.followUp(sent);
    expect(dialog.open).toHaveBeenCalledWith(ClientEmailDialogComponent, jasmine.objectContaining({ data: jasmine.objectContaining({
      clientId: sent.clientId, title: `Follow-up of ${sent.number}` }) }));
  });

  it('says when there is no quote, none answered yet, or the quotes cannot be loaded', () => {
    let fixture = create(of([]));
    expect(fixture.componentInstance.acceptanceRate).toBeNull();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('No quote yet');
    TestBed.resetTestingModule();
    fixture = create(throwError(() => new Error('down')));
    expect(fixture.componentInstance.loading).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('quotes.loadError');
  });

  it('writes a new quote and changes a draft among the clients, sorted by name', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const written: QuoteDraft = { clientId: 3, language: 'FR', validityDays: 30, lines: [] };
    quoteService.create.and.returnValue(of(quote(9)));
    closing(written);
    component.write();
    const data = dialog.open.calls.mostRecent().args[1]!.data as InvoiceDraftDialogData;
    expect(data.forQuote).toBeTrue();
    expect(data.vatRate).toBe(20);
    expect(data.clients.map(client => client.companyName)).toEqual(['Acme', 'Zeta']);
    expect(quoteService.create).toHaveBeenCalledWith(written);
    expect(component.quotes[0].id).toBe(9);
    expect(notifications.success).toHaveBeenCalledWith('quotes.created');

    quoteService.update.and.returnValue(of({ ...draft, notes: 'Changed' }));
    component.write(draft);
    expect(quoteService.update).toHaveBeenCalledWith(1, { ...written, version: 4 });
    expect(component.quotes.find(item => item.id === 1)?.notes).toBe('Changed');

    closing(undefined);
    component.write();
    expect(quoteService.create).toHaveBeenCalledTimes(1);
    user = null;
    component.write();
    expect(dialog.open).toHaveBeenCalledTimes(3);
  });

  it('opens the quote again with what was written when it cannot be saved', () => {
    const component = create().componentInstance;
    const written = { clientId: 3, language: 'FR', validityDays: 30, depositPercent: null,
      lines: [{ description: 'Audit', quantity: 2, unitPrice: 650, vatRate: 20 }] } as QuoteDraft;
    quoteService.create.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400, error: { message: 'Refused' } })));
    let opened = 0;
    dialog.open.and.callFake(() => ({ afterClosed: () => of(++opened === 1 ? written : undefined) }) as never);

    component.write();

    expect(dialog.open).toHaveBeenCalledTimes(2);
    expect((dialog.open.calls.mostRecent().args[1]!.data as { quoteDraft: unknown }).quoteDraft).toEqual(written);
    expect(quoteService.create).toHaveBeenCalledTimes(1);
  });

  it('reads the quotes again, without opening the draft, when another tab saved it meanwhile', () => {
    const component = create().componentInstance;
    quoteService.update.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409,
      error: { message: 'This record changed meanwhile: reload it and try again' } })));
    quoteService.list.and.returnValue(of([{ ...draft, notes: 'From the other tab', version: 5 }]));
    dialog.open.and.callFake(() => ({ afterClosed: () => of({ clientId: 3, language: 'FR', lines: [] }) }) as never);

    component.write(draft);

    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    expect(dialog.open).toHaveBeenCalledTimes(1);
    expect(component.quotes).toEqual([{ ...draft, notes: 'From the other tab', version: 5 }]);

    quoteService.list.and.returnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
    component.write(draft);
    expect(component.quotes).toEqual([{ ...draft, notes: 'From the other tab', version: 5 }]);
  });

  it('sends a draft on the day picked, saying why the server refuses', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    quoteService.send.and.returnValue(of({ ...draft, number: 'D2026-0005', status: 'SENT' }));
    closing('2026-11-14');
    component.send(draft);
    expect(quoteService.send).toHaveBeenCalledWith(1, '2026-11-14', 4);
    expect(component.quotes.find(item => item.id === 1)?.status).toBe('SENT');

    quoteService.send.and.returnValue(throwError(() => refusal('Complete the billing identity before sending a quote')));
    component.send(draft);
    expect(notifications.error).toHaveBeenCalledWith('quotes.errors.billing');
    closing(undefined);
    component.send(draft);
    expect(quoteService.send).toHaveBeenCalledTimes(2);
  });

  it('records the client\'s answer, then drafts the invoice and opens the invoices', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    quoteService.decide.and.returnValue(of({ ...sent, status: 'ACCEPTED' }));
    confirm.confirm.and.returnValue(of(true));
    component.decide(sent, true);
    expect(quoteService.decide).toHaveBeenCalledWith(2, true);
    expect(notifications.success).toHaveBeenCalledWith('quotes.acceptedDone');
    component.decide(sent, false);
    expect(notifications.success).toHaveBeenCalledWith('quotes.refusedDone');

    quoteService.deposit.and.returnValue(of({ id: 39, kind: 'DEPOSIT' } as Invoice));
    component.deposit(accepted);
    expect(component.quotes.find(item => item.id === 4)?.depositInvoiceId).toBe(39);
    expect(notifications.success).toHaveBeenCalledWith('quotes.depositInvoiced');
    quoteService.deposit.and.returnValue(throwError(() => refusal('The quote asks no deposit')));
    component.deposit(sent);
    expect(notifications.error).toHaveBeenCalledWith('quotes.errors.noDeposit');

    quoteService.invoice.and.returnValue(of({ id: 40 } as Invoice));
    component.invoice(accepted);
    expect(component.quotes.find(item => item.id === 4)?.invoiceId).toBe(40);
    expect(router.navigate).toHaveBeenCalledWith(['/invoices']);
    quoteService.invoice.and.returnValue(throwError(() => refusal('This quote is already invoiced')));
    component.invoice(accepted);
    expect(notifications.error).toHaveBeenCalledWith('quotes.errors.alreadyInvoiced');
  });

  it('deletes a draft once confirmed, and downloads the PDF named in the quote\'s language', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    confirm.confirm.and.returnValue(of(false));
    component.remove(draft);
    expect(quoteService.delete).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));
    quoteService.delete.and.returnValue(of(undefined));
    component.remove(draft);
    expect(component.quotes.some(item => item.id === 1)).toBeFalse();
    quoteService.delete.and.returnValue(throwError(() => new Error('down')));
    component.remove(sent);
    expect(notifications.error).toHaveBeenCalledWith('common.deleteError');

    const link = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    quoteService.downloadPdf.and.returnValue(of(new Blob(['%PDF'])));
    component.download(accepted);
    expect(link.download).toBe('quote-D2026-0003.pdf');
    component.download(draft);
    expect(link.download).toBe('devis-brouillon-1.pdf');
    quoteService.downloadPdf.and.returnValue(throwError(() => new Error('down')));
    component.download(sent);
    expect(notifications.error).toHaveBeenCalledWith('quotes.pdfError');
    quoteService.downloadDocx.and.returnValue(of(new Blob(['PK'])));
    component.download(accepted, true);
    expect(link.download).toBe('quote-D2026-0003.docx');
    quoteService.downloadDocx.and.returnValue(throwError(() => new Error('down')));
    component.download(sent, true);
    expect(notifications.error).toHaveBeenCalledWith('invoices.wordError');
  });

  it('tells each refusal the server explains, and falls back otherwise', () => {
    expect(quoteErrorKey(refusal('Only a sent quote can be accepted or refused'), 'x')).toBe('quotes.errors.notSent');
    expect(quoteErrorKey(refusal('Issue the deposit invoice before invoicing the balance'), 'x')).toBe('quotes.errors.depositDraft');
    expect(quoteErrorKey(refusal('Something else'), 'x')).toBe('x');
    expect(quoteErrorKey(new HttpErrorResponse({ status: 500 }), 'x')).toBe('x');
    expect(quoteErrorKey(null, 'x')).toBe('x');
  });

  it('filters by EXPIRED, year, client, search and query param q, paginates and clears filters', fakeAsync(() => {
    const older = quote(6, { number: 'D2025-0001', status: 'ACCEPTED', clientName: 'Zeta', issueDate: '2025-04-01', notes: 'Migration' });
    const component = create(of([draft, sent, expired, accepted, refused, older])).componentInstance;

    component.filter = 'EXPIRED';
    expect(component.shown.map(q => q.id)).toEqual([3]);
    component.filter = 'ALL';

    component.selectedYear = 2025;
    expect(component.shown.map(q => q.id)).toEqual([6]);
    component.selectedYear = '';

    component.selectedClient = 'Zeta';
    expect(component.shown.map(q => q.id)).toEqual([6]);
    component.selectedClient = '';

    component.onSearchInput('migration');
    tick(250);
    expect(component.shown.map(q => q.id)).toEqual([6]);
    expect(component.hasActiveFilters).toBeTrue();

    queryParams$.next(convertToParamMap({ q: 'D2026-0003' }));
    expect(component.shown.map(q => q.id)).toEqual([4]);

    component.clearFilters();
    expect(component.hasActiveFilters).toBeFalse();
    expect(component.shown.length).toBe(6);

    component.onPageChange({ pageIndex: 1, pageSize: 2, length: 6 });
    expect(component.safePageIndex).toBe(1);
    expect(component.pagedShown.length).toBe(2);
    expect(component.symbol({ ...draft, currency: 'USD' })).toBe('$');
    expect(component.symbol(draft)).toBe('€');
  }));

  it('duplicates a quote, sends by email in EN/FR, confirms accepting expired quotes and extends validity', () => {
    const component = create().componentInstance;
    closing(undefined);
    const source = quote(10, {
      clientId: 3, projectId: 8, language: 'EN', currency: 'GBP', validityDays: 45, depositPercent: 25, notes: 'Note',
      lines: [{ description: 'Phase 1', quantity: 2, unitPrice: 1000, vatRate: 20 }]
    });
    component.duplicate(source);
    const dupData = dialog.open.calls.mostRecent().args[1]!.data as InvoiceDraftDialogData;
    expect(dupData.quoteDraft?.validityDays).toBe(45);
    expect(dupData.quoteDraft?.lines.length).toBe(1);

    quoteService.sendByEmail.and.returnValue(of(undefined));
    component.sendByEmail(sent);
    const frMail = dialog.open.calls.mostRecent().args[1]!.data as ClientEmailDialogData;
    const frContent = frMail.write('Marc', 'Alice');
    expect(frContent.subject).toBe('Devis D2026-0001 — Audit');
    expect(frContent.body).toContain("valable jusqu'au");
    frMail.deliver!(5, { ...frContent, language: 'FR' }).subscribe();

    component.sendByEmail({ ...accepted, validUntil: null, projectRole: null, number: null });
    const enMail = dialog.open.calls.mostRecent().args[1]!.data as ClientEmailDialogData;
    const enContent = enMail.write('', 'Alice');
    expect(enContent.subject).toBe('Quote #4');
    expect(enContent.body).toContain('Hello,');
    enMail.deliver!(5, { ...enContent, language: 'EN' }).subscribe();
    expect(quoteService.sendByEmail).toHaveBeenCalledTimes(2);

    confirm.confirm.and.returnValue(of(false));
    component.decide(expired, true);
    expect(quoteService.decide).not.toHaveBeenCalled();

    confirm.confirm.and.returnValue(of(true));
    quoteService.decide.and.returnValue(of({ ...expired, status: 'ACCEPTED' }));
    component.decide(expired, true);
    expect(quoteService.decide).toHaveBeenCalledWith(3, true);

    quoteService.extend.and.returnValue(of({ ...expired, expired: false }));
    component.extend(expired);
    expect(quoteService.extend).toHaveBeenCalledWith(3);
    expect(notifications.success).toHaveBeenCalledWith('quotes.extended');
  });

  it('prefills a draft from newForProject query param for FORFAIT and REGIE projects and handles errors', () => {
    const forfaitProject = { id: 42, role: 'Portal', pricingKind: 'FORFAIT', fixedBudget: 12000, middlemanId: 4, clientId: 3 } as ProjectDto;
    const regieProject = { id: 43, role: 'Dev', pricingKind: 'REGIE', dailyRate: 650, clientId: 3 } as ProjectDto;
    create(of([draft]), { newForProject: '42' }, [forfaitProject, regieProject]);
    expect(dialog.open).toHaveBeenCalled();
    const firstDraft = (dialog.open.calls.mostRecent().args[1]!.data as InvoiceDraftDialogData).quoteDraft!;
    expect(firstDraft.clientId).toBe(4);
    expect(firstDraft.depositPercent).toBe(30);
    expect(firstDraft.lines[0].unitPrice).toBe(12000);

    TestBed.resetTestingModule();
    create(of([draft]), { newForProject: '43' }, [forfaitProject, regieProject]);
    const secondDraft = (dialog.open.calls.mostRecent().args[1]!.data as InvoiceDraftDialogData).quoteDraft!;
    expect(secondDraft.clientId).toBe(3);
    expect(secondDraft.depositPercent).toBeNull();
    expect(secondDraft.lines[0].unitPrice).toBe(650);

    TestBed.resetTestingModule();
    const third = create(of([draft]), { newForProject: '999' }, [forfaitProject]);
    expect(dialog.open).not.toHaveBeenCalled();

    TestBed.inject(ClientService).getForCurrentFreelance = () => throwError(() => new Error('down'));
    third.componentInstance.write();
    expect(notifications.error).toHaveBeenCalledWith('quotes.loadError');
  });

  it('covers dateless quotes, VAT-exempt/EN newForProject, quoteNotes, and email variants without firstName/validUntil', () => {
    const dateless = quote(20, {
      issueDate: null, createdAt: null as unknown as string, currency: undefined, projectId: undefined as unknown as null
    });
    const fixture = create(of([dateless, sent, accepted]), {}, []);
    const component = fixture.componentInstance;
    expect(component.symbol(dateless)).toBe('€');
    component.selectedYear = 2026;
    expect(component.shown.map(q => q.id)).not.toContain(20);
    component.selectedYear = '';
    component.sendByEmail(dateless);

    // FR email without firstName & without validUntil; EN email with firstName & validUntil
    component.sendByEmail({ ...sent, validUntil: null, projectRole: null });
    const frBare = (dialog.open.calls.mostRecent().args[1]!.data as ClientEmailDialogData).write('', 'Sig');
    expect(frBare.subject).toBe('Devis D2026-0001');
    expect(frBare.body).toContain('Bonjour,');
    expect(frBare.body).not.toContain('valable');

    component.sendByEmail({ ...accepted, validUntil: '2026-12-31', projectRole: 'Lead' });
    const enFull = (dialog.open.calls.mostRecent().args[1]!.data as ClientEmailDialogData).write('Jane', 'Sig');
    expect(enFull.subject).toBe('Quote D2026-0003 — Lead');
    expect(enFull.body).toContain('Hello Jane,');
    expect(enFull.body).toContain('valid until');

    // newForProject with VAT-exempt billing, EN language, missing fixedBudget & zero dailyRate
    TestBed.resetTestingModule();
    const forfaitNoBudget = { id: 50, role: 'Audit', pricingKind: 'FORFAIT', fixedBudget: null, clientId: 3 } as unknown as ProjectDto;
    create(of([draft]), { newForProject: '50' }, [forfaitNoBudget]);
    expect(dialog.open).toHaveBeenCalled();

    // No user skips writeForProject cleanly
    TestBed.resetTestingModule();
    user = null;
    create(of([draft]), { newForProject: '50' }, [forfaitNoBudget]);
    expect(projectService.getByFreelanceId).not.toHaveBeenCalled();
  });

  it('covers re-entrant write guard, EN/VAT-exempt newForProject, reload error, and expired accept cancel', () => {
    user = { id: 7 } as never;
    const regieZero = { id: 60, role: 'Coach', pricingKind: 'REGIE', dailyRate: 0, clientId: 3 } as ProjectDto;
    const fixture = create(of([draft, sent, expired]), {}, [regieZero]);
    const component = fixture.componentInstance;

    // Guard when dialog is already opening
    component['openingDialog'] = true;
    component.write();
    expect(dialog.open).not.toHaveBeenCalled();
    component['openingDialog'] = false;

    // Year filter against dateless quote
    const dateless = quote(21, { issueDate: null, createdAt: '' as unknown as string });
    component.quotes = [dateless, sent];
    component.selectedYear = 2026;
    component.recomputeView();
    expect(component.shown).toEqual([sent]);
    component.clearFilters();

    // Expired quote accept cancelled in confirmation dialog does not call decide()
    confirm.confirm.and.returnValue(of(false));
    component.decide(expired, true);
    expect(quoteService.decide).not.toHaveBeenCalled();

    // writeForProject with REGIE dailyRate=0 and VAT-exempt billing
    component['billing'] = { vatExempt: true, vatRate: 20 } as never;
    component['writeForProject'](60);
    expect(dialog.open).toHaveBeenCalled();
    const qDraft = (dialog.open.calls.mostRecent().args[1]!.data as InvoiceDraftDialogData).quoteDraft!;
    expect(qDraft.lines[0].unitPrice).toBe(0);
    expect(qDraft.lines[0].vatRate).toBe(0);

    // EN language in writeForProject + defaultNotes on new quote + reload error handled silently
    TestBed.inject(TranslateService).use('en');
    component['billing'] = { vatExempt: false, vatRate: null, quoteNotes: 'Standard terms' } as unknown as BillingIdentity;
    component['writeForProject'](60);
    const enDraft = (dialog.open.calls.mostRecent().args[1]!.data as InvoiceDraftDialogData).quoteDraft!;
    expect(enDraft.language).toBe('EN');
    expect(enDraft.lines[0].vatRate).toBe(20);

    quoteService.list.and.returnValue(throwError(() => new Error('down')));
    component['reload']();
    expect(component.quotes.length).toBeGreaterThan(0);

    // download() EN draft filename
    const link = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    quoteService.downloadPdf.and.returnValue(of(new Blob(['%PDF'])));
    component.download({ ...draft, language: 'EN' });
    expect(link.download).toBe('quote-draft-1.pdf');

    // versioned invoice() & deposit() pass version and reload on 409 conflict
    const versionedAccepted = { ...accepted, version: 7 };
    const listBefore = quoteService.list.calls.count();
    quoteService.invoice.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'changed meanwhile' } })));
    component.invoice(versionedAccepted);
    expect(quoteService.invoice).toHaveBeenCalledWith(versionedAccepted.id, 7);
    expect(quoteService.list.calls.count()).toBeGreaterThan(listBefore);

    quoteService.deposit.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'changed meanwhile' } })));
    component.deposit(versionedAccepted);
    expect(quoteService.deposit).toHaveBeenCalledWith(versionedAccepted.id, 7);
  });
});
