import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe, DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCardModule } from '@angular/material/card';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatMenuModule } from '@angular/material/menu';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { HttpErrorResponse } from '@angular/common/http';
import { Observable, Subject, debounceTime, forkJoin, of } from 'rxjs';
import { TRANSLATED_PAGINATOR } from '../../shared/i18n/translated-paginator-intl';

import { BillingIdentity, CURRENCY_SYMBOLS, ClientDto, Expense, Invoice, InvoiceDraft, InvoiceableReport, ProjectDto } from '../../models';
import { AuthService } from '../../services/auth/auth.service';
import { ExpenseService } from '../../services/expense/expense.service';
import { BillingService } from '../../services/billing/billing.service';
import { ClientService } from '../../services/client/client.service';
import { AccountingExportFormat, InvoiceService } from '../../services/invoice/invoice.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ProjectService } from '../../services/project/project.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { copyExtension, saveBlob } from '../../shared/utils/download-file';
import { changedMeanwhile, invoiceErrorKey } from './invoice-errors';
import { ClientSharesComponent } from './client-shares/client-shares.component';
import { RevenueCeilingsComponent } from './revenue-ceilings/revenue-ceilings.component';
import { ContributionsComponent } from './contributions/contributions.component';
import { TaxCalendarComponent } from './tax-calendar/tax-calendar.component';
import { InvoiceBankDialogComponent, InvoiceBankDialogData } from './bank-dialog/invoice-bank-dialog.component';
import { InvoiceDateDialogComponent, InvoiceDateDialogData, InvoicePaymentDialogResult } from './date-dialog/invoice-date-dialog.component';
import { InvoiceDraftDialogComponent, InvoiceDraftDialogData } from './draft-dialog/invoice-draft-dialog.component';
import { ClientEmailDialogComponent, ClientEmailDialogData } from '../../shared/components/client-email-dialog/client-email-dialog.component';
import { paymentReminder } from './payment-reminder/payment-reminder';
import { InvoiceReportDialogComponent } from './report-dialog/invoice-report-dialog.component';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { countKey } from '../../shared/utils/count-key';

export type InvoiceFilter = 'ALL' | 'DRAFT' | 'ISSUED' | 'OVERDUE' | 'PAID' | 'CREDITED' | 'CREDIT_NOTE';

/** The workspace's invoices: drafts to write and issue, issued ones to settle, and what is still owed. */
@Component({
  providers: [TRANSLATED_PAGINATOR],
  selector: 'app-invoices',
  imports: [PageHeaderComponent, LoadFailedComponent, ClientSharesComponent, RevenueCeilingsComponent, ContributionsComponent, TaxCalendarComponent, DatePipe, DecimalPipe, FormsModule, RouterLink, MatButtonModule, MatButtonToggleModule, MatCardModule, MatFormFieldModule, MatIconModule, MatInputModule, MatMenuModule,
    MatPaginatorModule, MatProgressSpinnerModule, MatSelectModule, TranslateModule],
  templateUrl: './invoices.component.html',
  styleUrls: ['./invoices.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class InvoicesComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  private readonly invoiceService = inject(InvoiceService);
  private readonly expenseService = inject(ExpenseService, { optional: true });
  private readonly billingService = inject(BillingService);
  private readonly clientService = inject(ClientService);
  private readonly projectService = inject(ProjectService);
  private readonly auth = inject(AuthService);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly notifications = inject(NotificationService);
  private readonly translate = inject(TranslateService);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  private readonly cdr = inject(ChangeDetectorRef);
  private readonly searchInput$ = new Subject<string>();
  private openingDialog = false;

  readonly filters: InvoiceFilter[] = ['ALL', 'DRAFT', 'ISSUED', 'OVERDUE', 'PAID', 'CREDITED', 'CREDIT_NOTE'];
  private _filter: InvoiceFilter = 'ALL';
  get filter(): InvoiceFilter { return this._filter; }
  set filter(value: InvoiceFilter) { this._filter = value; this.recomputeView(); }
  private _searchQuery = '';
  get searchQuery(): string { return this._searchQuery; }
  set searchQuery(value: string) { this._searchQuery = value; this.recomputeView(); }
  private _selectedYear: number | '' = '';
  get selectedYear(): number | '' { return this._selectedYear; }
  set selectedYear(value: number | '') { this._selectedYear = value; this.recomputeView(); }
  private _selectedClient = '';
  get selectedClient(): string { return this._selectedClient; }
  set selectedClient(value: string) { this._selectedClient = value; this.recomputeView(); }
  private _pageIndex = 0;
  get pageIndex(): number { return this._pageIndex; }
  set pageIndex(value: number) { this._pageIndex = value; this.recomputeView(); }
  private _pageSize = 20;
  get pageSize(): number { return this._pageSize; }
  set pageSize(value: number) { this._pageSize = value; this.recomputeView(); }
  readonly pageSizeOptions = [10, 20, 50];
  private _invoices: Invoice[] = [];
  get invoices(): Invoice[] { return this._invoices; }
  set invoices(value: Invoice[]) {
    this._invoices = value;
    this.recompute();
  }
  billing: BillingIdentity | null = null;
  /** The months of activity reports not invoiced yet, counted on the button that invoices them. */
  toInvoice: InvoiceableReport[] = [];
  loading = true;
  loadFailed = false;

  clientNames: string[] = [];
  shown: Invoice[] = [];
  pagedShown: Invoice[] = [];
  safePageIndex = 0;
  filterYears: number[] = [];
  exportYears: number[] = [];
  expenseYears: number[] = [];
  rebillableExpenses: Expense[] = [];
  /** Incremented when invoices change so Ceilings, URSSAF, and Tax Calendar reload automatically. */
  taxRefreshKey = 0;
  outstanding = 0;
  overdue = 0;
  hasActiveFilters = false;

  private recompute(): void {
    const all = this._invoices;
    this.clientNames = [...new Set(all.map(invoice => invoice.clientName).filter((name): name is string => !!name))]
      .sort((a, b) => a.localeCompare(b));
    this.filterYears = [...new Set(all
      .map(invoice => Number((invoice.issueDate ?? invoice.periodStart ?? invoice.createdAt ?? '').slice(0, 4)))
      .filter(year => year > 0))].sort((a, b) => b - a);
    const years = new Set<number>(this.expenseYears);
    for (const invoice of all) {
      if (invoice.number && invoice.issueDate) {
        const issueYear = Number(invoice.issueDate.slice(0, 4));
        if (issueYear > 0) {
          years.add(issueYear);
        }
      }
      if (invoice.number && invoice.paidOn) {
        const paidYear = Number(invoice.paidOn.slice(0, 4));
        if (paidYear > 0) {
          years.add(paidYear);
        }
      }
    }
    this.exportYears = [...years].sort((a, b) => b - a);
    this.outstanding = this.due(all.filter(invoice => invoice.kind !== 'CREDIT_NOTE' && invoice.status === 'ISSUED'));
    this.overdue = this.due(all.filter(invoice => invoice.overdue));
    this.recomputeView();
  }

  recomputeView(): void {
    const q = this.searchQuery.trim().toLowerCase();
    this.hasActiveFilters = this.filter !== 'ALL' || !!q || this.selectedYear !== '' || !!this.selectedClient;
    this.shown = this._invoices.filter(invoice => {
      const statusOk = this.filter === 'ALL'
        || (this.filter === 'CREDIT_NOTE' ? invoice.kind === 'CREDIT_NOTE'
          : this.filter === 'OVERDUE' ? invoice.overdue
            : this.filter === 'ISSUED' ? invoice.status === 'ISSUED' && invoice.kind !== 'CREDIT_NOTE' && !invoice.overdue
              : invoice.status === this.filter);
      if (!statusOk) {
        return false;
      }
      if (this.selectedYear !== '' && Number((invoice.issueDate ?? invoice.periodStart ?? invoice.createdAt ?? '').slice(0, 4)) !== this.selectedYear) {
        return false;
      }
      if (this.selectedClient && invoice.clientName !== this.selectedClient) {
        return false;
      }
      if (!q) {
        return true;
      }
      return [invoice.number, invoice.clientName, invoice.projectRole, invoice.notes, invoice.quoteNumber, invoice.creditedNumber]
        .filter(Boolean).join(' ').toLowerCase().includes(q);
    });
    const maxPage = Math.max(0, Math.ceil(this.shown.length / this.pageSize) - 1);
    this.safePageIndex = Math.min(this.pageIndex, maxPage);
    this.pagedShown = this.shown.slice(this.safePageIndex * this.pageSize, (this.safePageIndex + 1) * this.pageSize);
    this.cdr.markForCheck();
  }

  onSearchInput(value: string): void {
    this.searchQuery = value;
    this.searchInput$.next(value);
  }

  onPageChange(event: PageEvent): void {
    this.pageIndex = event.pageIndex;
    this.pageSize = event.pageSize;
    this.recomputeView();
  }

  resetPage(): void {
    this.pageIndex = 0;
    this.recomputeView();
  }

  clearFilters(): void {
    this.filter = 'ALL';
    this.searchQuery = '';
    this.selectedYear = '';
    this.selectedClient = '';
    this.pageIndex = 0;
    this.recomputeView();
  }

  ngOnInit(): void {
    this.searchInput$.pipe(debounceTime(200), takeUntilDestroyed(this.destroyRef)).subscribe(() => this.resetPage());
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      const q = params.get('q');
      if (q !== null) {
        this.searchQuery = q;
        this.resetPage();
      }
    });
    this.load();
  }

  load(): void {
    const freelanceId = this.auth.getUser()?.id;
    if (!freelanceId) {
      this.loading = false;
      this.cdr.markForCheck();
      return;
    }
    this.loading = true;
    this.loadFailed = false;
    this.cdr.markForCheck();
    forkJoin({ invoices: this.invoiceService.list(freelanceId), billing: this.billingService.identity() }).subscribe({
      next: ({ invoices, billing }) => {
        this.billing = billing;
        this.loading = false;
        this.loadFailed = false;
        this.invoices = invoices;
        this.loadInvoiceable();
        this.loadExpenseYears();
      },
      error: () => {
        this.loading = false;
        this.loadFailed = true;
        this.notifications.error('invoices.loadError');
        this.cdr.markForCheck();
      }
    });
  }

  /** Writes a new draft, or changes one, among the workspace's clients and missions. */
  write(invoice?: Invoice, draft?: InvoiceDraft): void {
    if (this.openingDialog) {
      return;
    }
    this.openingDialog = true;
    forkJoin({ clients: this.clientService.getForCurrentFreelance(), projects: this.projects() })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: ({ clients, projects }) => {
        this.openingDialog = false;
        const data: InvoiceDraftDialogData = { clients: this.sorted(clients), projects, invoice, draft,
          vatRate: this.billing?.vatExempt === false ? this.billing.vatRate ?? 20 : 0,
          defaultNotes: !invoice && !draft ? this.billing?.invoiceNotes ?? null : null,
          rebillableExpenses: invoice?.kind === 'CREDIT_NOTE' ? [] : this.rebillableExpenses };
        this.dialog.open(InvoiceDraftDialogComponent, { data, width: '760px', maxWidth: '95vw', autoFocus: false })
          .afterClosed().subscribe((draft?: InvoiceDraft) => {
            if (draft) {
              this.saveDraft(invoice, draft);
            }
          });
      },
      error: () => {
        this.openingDialog = false;
        this.notifications.error('invoices.loadError');
      }
    });
  }

  /** Lists the months of activity reports to invoice and drafts the one picked: its days worked at the mission's daily rate. */
  fromReport(): void {
    if (this.openingDialog) {
      return;
    }
    this.openingDialog = true;
    this.invoiceService.invoiceableReports().subscribe({
      next: reports => {
        this.openingDialog = false;
        this.toInvoice = reports;
        this.cdr.markForCheck();
        this.dialog.open(InvoiceReportDialogComponent, { data: reports, width: '640px', maxWidth: '95vw', autoFocus: false })
          .afterClosed().subscribe((report?: InvoiceableReport) => {
            if (report) {
              this.apply(this.invoiceService.fromReport(report.projectId, report.year, report.month), 'invoices.fromReportCreated',
                () => {
                  this.toInvoice = this.toInvoice.filter(item => item.reportId !== report.reportId);
                  this.cdr.markForCheck();
                });
            }
          });
      },
      error: () => {
        this.openingDialog = false;
        this.notifications.error('invoices.loadError');
      }
    });
  }

  issue(invoice: Invoice): void {
    const today = new Date().toLocaleDateString('sv');
    const data: InvoiceDateDialogData = { titleKey: 'invoices.issueTitle', messageKey: 'invoices.issueMessage', labelKey: 'invoices.issueDate',
      confirmKey: 'invoices.issue', date: today, max: today };
    this.dialog.open(InvoiceDateDialogComponent, { data, width: '420px', maxWidth: '95vw' }).afterClosed().subscribe((date?: string) => {
      if (date) {
        this.apply(this.invoiceService.issue(invoice.id, date), 'invoices.issued');
      }
    });
  }

  /** Matches a bank statement with the invoices awaiting payment, then shows those marked paid from it. */
  matchStatement(): void {
    const data: InvoiceBankDialogData = {
      openInvoices: this.invoices.filter(inv => inv.status === 'ISSUED' && inv.kind !== 'CREDIT_NOTE' && !!inv.number)
    };
    this.dialog.open(InvoiceBankDialogComponent, { data, width: '680px', maxWidth: '95vw', autoFocus: false })
      .afterClosed().subscribe((paid?: Invoice[]) => {
        if (paid?.length) {
          const byId = new Map(paid.map(invoice => [invoice.id, invoice]));
          this.invoices = this.invoices.map(item => byId.get(item.id) ?? item);
          this.taxRefreshKey++;
          this.notifications.success(countKey('invoices.bank.done', paid.length), 4000, { count: paid.length });
          this.cdr.markForCheck();
        }
      });
  }

  /** Opens the payment reminder of an overdue invoice, for one of its client's contacts. */
  remind(invoice: Invoice): void {
    this.dialog.open<ClientEmailDialogComponent, ClientEmailDialogData, unknown>(ClientEmailDialogComponent,
      { data: paymentReminder(invoice, this.translate, this.invoiceService), width: '640px', maxWidth: '95vw', autoFocus: 'first-tabbable' })
      .afterClosed().subscribe(result => {
        if (result && typeof result === 'object') {
          const reminded = result as Invoice;
          this.invoices = this.invoices.map(kept => kept.id === reminded.id ? reminded : kept);
        }
      });
  }

  /** Opens a prefilled email dialog to send an issued invoice, deposit invoice, or credit note to one of its client's contacts. */
  sendByEmail(invoice: Invoice): void {
    const number = invoice.number ?? '';
    const en = invoice.language === 'EN';
    const locale = en ? 'en-GB' : 'fr-FR';
    const amount = new Intl.NumberFormat(locale, { style: 'currency', currency: invoice.currency ?? 'EUR' }).format(invoice.total);
    const due = invoice.dueDate ? new Intl.DateTimeFormat(locale, { dateStyle: 'long' }).format(new Date(`${invoice.dueDate}T12:00:00`)) : '';
    const roleSuffix = invoice.projectRole ? ` — ${invoice.projectRole}` : '';
    const isCredit = invoice.kind === 'CREDIT_NOTE';
    const isDeposit = invoice.kind === 'DEPOSIT';
    const titleKey = isCredit ? 'invoices.sendCreditNoteTitle' : isDeposit ? 'invoices.sendDepositTitle' : 'invoices.sendEmailTitle';
    const data: ClientEmailDialogData = {
      title: this.translate.instant(titleKey, { number }),
      clientId: invoice.clientId,
      projectId: invoice.projectId ?? null,
      language: en ? 'EN' : 'FR',
      prefer: /compt|factur|billing|finance|admin/i,
      attachmentHintKey: 'invoices.pdfAttachedHint',
      deliver: (contactId, { subject, body }) => this.invoiceService.sendByEmail(invoice.id, { contactId, subject, body, copy: true }),
      write: (firstName, signature) => {
        const greeting = en ? `Hello${firstName ? ' ' + firstName : ''},` : `Bonjour${firstName ? ' ' + firstName : ''},`;
        const duePart = !isCredit && due ? (en ? ` (due on ${due})` : ` (échéance le ${due})`) : '';
        const subject = isCredit
          ? (en ? `Credit note ${number}${roleSuffix}` : `Avoir ${number}${roleSuffix}`)
          : isDeposit
            ? (en ? `Deposit invoice ${number}${roleSuffix}` : `Facture d'acompte ${number}${roleSuffix}`)
            : (en ? `Invoice ${number}${roleSuffix}` : `Facture ${number}${roleSuffix}`);
        const labelEn = isCredit ? `credit note ${number}` : isDeposit ? `deposit invoice ${number}` : `invoice ${number}`;
        const labelFr = isCredit ? `l'avoir ${number}` : isDeposit ? `la facture d'acompte ${number}` : `la facture ${number}`;
        const body = en
          ? `${greeting}\n\nPlease find attached ${labelEn} for ${amount}${duePart}.\n\nPlease do not hesitate to reach out if you have any questions.\n\nKind regards,\n${signature}`.trimEnd()
          : `${greeting}\n\nVeuillez trouver ci-joint ${labelFr} d'un montant de ${amount}${duePart}.\n\nN'hésitez pas à revenir vers moi pour toute question.\n\nBien cordialement,\n${signature}`.trimEnd();
        return { subject, body };
      }
    };
    this.dialog.open<ClientEmailDialogComponent, ClientEmailDialogData, unknown>(ClientEmailDialogComponent,
      { data, width: '640px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
  }

  /** Opens a new invoice draft prefilled from an existing invoice (preserving exchange rate, shifting period +1 month, stripping deposit deductions). */
  duplicate(invoice: Invoice): void {
    const shifted = this.shiftPeriodOneMonth(invoice.periodStart, invoice.periodEnd);
    const lines = invoice.lines
      .filter(line => !(invoice.quoteId && line.quantity < 0))
      .map(line => ({
        description: line.description,
        quantity: line.quantity,
        unitPrice: line.unitPrice,
        vatRate: line.vatRate,
        ...(line.unitCode ? { unitCode: line.unitCode } : {})
      }));
    const draft: InvoiceDraft = {
      clientId: invoice.clientId,
      projectId: invoice.projectId,
      periodStart: shifted.start,
      periodEnd: shifted.end,
      language: invoice.language,
      currency: invoice.currency,
      exchangeRate: invoice.exchangeRate ?? null,
      vatTreatment: invoice.vatTreatment,
      notes: invoice.notes,
      lines: lines.length ? lines : invoice.lines.map(line => ({
        description: line.description,
        quantity: line.quantity,
        unitPrice: line.unitPrice,
        vatRate: line.vatRate,
        ...(line.unitCode ? { unitCode: line.unitCode } : {})
      }))
    };
    this.write(undefined, draft);
  }

  private shiftPeriodOneMonth(start?: string | null, end?: string | null): { start: string | null; end: string | null } {
    if (!start || !end) {
      return { start: null, end: null };
    }
    const [sy, sm] = start.split('-').map(Number);
    const [ey, em] = end.split('-').map(Number);
    if (!sy || !sm || !ey || !em) {
      return { start: null, end: null };
    }
    const nextStart = new Date(Date.UTC(sy, sm, 1));
    const nextEnd = new Date(Date.UTC(ey, em + 1, 0));
    return {
      start: nextStart.toISOString().slice(0, 10),
      end: nextEnd.toISOString().slice(0, 10)
    };
  }

  markPaid(invoice: Invoice): void {
    const today = new Date().toLocaleDateString('sv');
    const remaining = invoice.remainingAmount ?? invoice.total;
    const data: InvoiceDateDialogData = { titleKey: 'invoices.paidTitle', messageKey: 'invoices.paidMessage',
      messageParams: { number: invoice.number }, labelKey: 'invoices.paidOn', confirmKey: 'invoices.markPaid', date: today, max: today,
      amountLabelKey: 'invoices.paidAmount', amountHintKey: 'invoices.paidAmountHint', amount: remaining, maxAmount: remaining,
      currencySymbol: this.symbol(invoice) };
    this.dialog.open(InvoiceDateDialogComponent, { data, width: '420px', maxWidth: '95vw' }).afterClosed()
      .subscribe((result?: string | InvoicePaymentDialogResult) => {
        if (!result) {
          return;
        }
        if (typeof result === 'string') {
          this.apply(this.invoiceService.setPaid(invoice.id, result), 'invoices.paidDone');
        } else if (result.amount !== null && result.amount !== undefined) {
          this.apply(this.invoiceService.setPaid(invoice.id, result.date, result.amount), 'invoices.paidDone');
        } else {
          this.apply(this.invoiceService.setPaid(invoice.id, result.date), 'invoices.paidDone');
        }
      });
  }

  private creatingCreditNote = false;

  /** Drafts a credit note of an issued invoice, then opens it to reduce for a partial credit. */
  creditNote(invoice: Invoice): void {
    if (this.creatingCreditNote) {
      return;
    }
    this.creatingCreditNote = true;
    this.invoiceService.creditNote(invoice.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: note => {
        this.creatingCreditNote = false;
        this.invoices = [note, ...this.invoices];
        this.notifications.success('invoices.creditNoteCreated');
        this.write(note);
      },
      error: (error: HttpErrorResponse) => {
        this.creatingCreditNote = false;
        this.notifications.error(invoiceErrorKey(error, 'invoices.saveError'));
      }
    });
  }

  markUnpaid(invoice: Invoice): void {
    this.apply(this.invoiceService.setPaid(invoice.id, null), 'invoices.unpaidDone');
  }

  remove(invoice: Invoice): void {
    this.confirm.confirm({ messageKey: 'invoices.deleteConfirm', confirmKey: 'common.delete', danger: true }).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.invoiceService.delete(invoice.id).subscribe({
        next: () => {
          this.invoices = this.invoices.filter(item => item.id !== invoice.id);
          this.notifications.success('invoices.deleted');
          if (invoice.activityReportId) {
            this.loadInvoiceable();
          }
        },
        error: () => this.notifications.error('common.deleteError')
      });
    });
  }

  download(invoice: Invoice, word = false): void {
    (word ? this.invoiceService.downloadDocx(invoice.id) : this.invoiceService.downloadPdf(invoice.id)).subscribe({
      next: blob => saveBlob(blob, `${this.fileName(invoice)}-${invoice.number ?? 'draft-' + invoice.id}.${word ? copyExtension(blob) : 'pdf'}`),
      error: () => this.notifications.error(word ? 'invoices.wordError' : 'invoices.pdfError')
    });
  }

  exportYear(year: number, format: AccountingExportFormat): void {
    const english = this.translate.getCurrentLang() === 'en';
    const siren = (this.billing?.siret?.replace(/\D/g, '') ?? '').slice(0, 9);
    this.invoiceService.exportYear(year, format, english ? 'EN' : 'FR').subscribe({
      next: blob => saveBlob(blob, format === 'FEC' ? `${siren}FEC${year}1231.txt` :
        `${english ? 'invoices' : 'factures'}-${year}.csv`),
      error: () => this.notifications.error('invoices.exportError')
    });
  }

  private fileName(invoice: Invoice): string {
    const english = invoice.language === 'EN';
    if (invoice.kind === 'CREDIT_NOTE') {
      return english ? 'credit-note' : 'avoir';
    }
    if (invoice.kind === 'DEPOSIT') {
      return english ? 'deposit-invoice' : 'facture-acompte';
    }
    return english ? 'invoice' : 'facture';
  }

  private saveDraft(invoice: Invoice | undefined, draft: InvoiceDraft): void {
    const request = invoice ? this.invoiceService.update(invoice.id, { ...draft, version: invoice.version }) : this.invoiceService.create(draft);
    // Refused or not saved, the dialog opens again with what was written; saved meanwhile elsewhere, the list is read again.
    this.apply(request, invoice ? 'invoices.saved' : 'invoices.created', undefined,
      error => changedMeanwhile(error) ? this.reload() : this.write(invoice, draft));
  }

  /** The invoices read again, as another tab left them; they stay as they were when they cannot be. */
  private reload(): void {
    const freelanceId = this.auth.getUser()?.id;
    if (freelanceId) {
      this.invoiceService.list(freelanceId).subscribe({ next: invoices => this.invoices = invoices, error: () => undefined });
    }
  }

  /** A deleted draft of a report frees the month, so the count is read again; it stays as it was when it cannot be. */
  private loadInvoiceable(): void {
    this.invoiceService.invoiceableReports(true).subscribe({
      next: reports => {
        this.toInvoice = reports;
        this.cdr.markForCheck();
      },
      error: () => undefined
    });
  }

  /** Includes expense-only (AC journal) years in FEC/accounting export options without failing if expenses are unavailable. */
  private loadExpenseYears(): void {
    if (!this.expenseService || typeof this.expenseService.list !== 'function') {
      return;
    }
    this.expenseService.list(undefined, true).subscribe({
      next: expenses => {
        this.expenseYears = [...new Set(expenses.map(e => Number((e.spentOn ?? '').slice(0, 4))).filter(y => y > 0))];
        this.rebillableExpenses = expenses.filter(e => e.rebillable && !e.invoiceId);
        this.recompute();
      },
      error: () => undefined
    });
  }

  /** Shows the invoice as the server answered, first in the list when new; a refusal says why when the server does. */
  private apply(request: Observable<Invoice>, successKey: string, saved?: () => void, failed?: (error: HttpErrorResponse) => void): void {
    request.subscribe({
      next: invoice => {
        const known = this.invoices.some(item => item.id === invoice.id);
        this.invoices = known ? this.invoices.map(item => item.id === invoice.id ? invoice : item) : [invoice, ...this.invoices];
        if (invoice.kind === 'CREDIT_NOTE' && invoice.creditedInvoiceId && invoice.status !== 'DRAFT') {
          this.reload();
        }
        this.taxRefreshKey++;
        this.loadExpenseYears();
        this.notifications.success(successKey);
        saved?.();
      },
      error: (error: HttpErrorResponse) => {
        this.notifications.error(invoiceErrorKey(error, 'invoices.saveError'));
        failed?.(error);
      }
    });
  }

  private projects(): Observable<ProjectDto[]> {
    const user = this.auth.getUser();
    return user?.id ? this.projectService.getByFreelanceId(user.id) : of([]);
  }

  private sorted(clients: ClientDto[]): ClientDto[] {
    return [...clients].sort((a, b) => a.companyName.localeCompare(b.companyName));
  }

  /** What the invoices total, less their issued credit notes and partial payments. */
  private due(owed: Invoice[]): number {
    const owedIds = new Set(owed.map(invoice => invoice.id));
    const credited = this.invoices.filter(note => note.kind === 'CREDIT_NOTE' && note.status === 'ISSUED' &&
      owedIds.has(note.creditedInvoiceId!)).reduce((sum, note) => sum + euros(note), 0);
    const partialPaid = owed.reduce((sum, invoice) => {
      if (!invoice.paidAmount) {
        return sum;
      }
      const rate = this.foreign(invoice) && invoice.exchangeRate ? invoice.exchangeRate : 1;
      return sum + invoice.paidAmount * rate;
    }, 0);
    return Math.max(0, owed.reduce((sum, invoice) => sum + euros(invoice), 0) - credited - partialPaid);
  }

  /** The symbol of the invoice's currency. */
  symbol(invoice: Invoice): string {
    return CURRENCY_SYMBOLS[invoice.currency ?? 'EUR'];
  }

  foreign(invoice: Invoice): boolean {
    return (invoice.currency ?? 'EUR') !== 'EUR';
  }
}

/** An invoice's total in euros: its own in euros, or at its rate (the total itself while it has none). */
function euros(invoice: Invoice): number {
  return invoice.totalInEuros ?? invoice.total;
}
