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
import { Observable, Subject, Subscription, debounceTime, finalize, forkJoin, of } from 'rxjs';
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
import {
  InvoiceFilter,
  buildInvoiceEmailData,
  collectInvoiceFacets,
  computeInvoicesDue,
  duplicateInvoiceDraft,
  filterInvoices,
  invoiceFileName,
  isForeignInvoice
} from './invoice-list.util';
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

export type { InvoiceFilter } from './invoice-list.util';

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
    const facets = collectInvoiceFacets(all, this.expenseYears);
    this.clientNames = facets.clientNames;
    this.filterYears = facets.filterYears;
    this.exportYears = facets.exportYears;
    this.outstanding = computeInvoicesDue(all, all.filter(invoice => invoice.kind !== 'CREDIT_NOTE' && invoice.status === 'ISSUED'));
    this.overdue = computeInvoicesDue(all, all.filter(invoice => invoice.overdue));
    this.recomputeView();
  }

  recomputeView(): void {
    const q = this.searchQuery.trim().toLowerCase();
    this.hasActiveFilters = this.filter !== 'ALL' || !!q || this.selectedYear !== '' || !!this.selectedClient;
    this.shown = filterInvoices(this._invoices, this.filter, this.searchQuery, this.selectedYear, this.selectedClient);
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
    forkJoin({ invoices: this.invoiceService.list(freelanceId), billing: this.billingService.identity() })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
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
        this.cdr.markForCheck();
        const data: InvoiceDraftDialogData = { clients: this.sorted(clients), projects, invoice, draft,
          vatRate: this.billing?.vatExempt === false ? this.billing.vatRate ?? 20 : 0,
          defaultNotes: !invoice && !draft ? this.billing?.invoiceNotes ?? null : null,
          rebillableExpenses: invoice?.kind === 'CREDIT_NOTE' ? [] : this.rebillableExpenses };
        this.dialog.open(InvoiceDraftDialogComponent, { data, width: '760px', maxWidth: '95vw', autoFocus: false })
          .afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe((draft?: InvoiceDraft) => {
            if (draft) {
              this.saveDraft(invoice, draft);
            }
          });
      },
      error: () => {
        this.openingDialog = false;
        this.notifications.error('invoices.loadError');
        this.cdr.markForCheck();
      }
    });
  }

  /** Lists the months of activity reports to invoice and drafts the one picked: its days worked at the mission's daily rate. */
  fromReport(): void {
    if (this.openingDialog) {
      return;
    }
    this.openingDialog = true;
    this.invoiceService.invoiceableReports().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: reports => {
        this.openingDialog = false;
        this.toInvoice = reports;
        this.cdr.markForCheck();
        this.dialog.open(InvoiceReportDialogComponent, { data: reports, width: '640px', maxWidth: '95vw', autoFocus: false })
          .afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe((report?: InvoiceableReport) => {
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
        this.cdr.markForCheck();
      }
    });
  }

  issue(invoice: Invoice): void {
    if (this.busyInvoiceIds.has(invoice.id)) {
      return;
    }
    const today = new Date().toLocaleDateString('sv');
    const data: InvoiceDateDialogData = { titleKey: 'invoices.issueTitle', messageKey: 'invoices.issueMessage', labelKey: 'invoices.issueDate',
      confirmKey: 'invoices.issue', date: today, max: today };
    this.dialog.open(InvoiceDateDialogComponent, { data, width: '420px', maxWidth: '95vw' }).afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((date?: string) => {
        if (!date || this.busyInvoiceIds.has(invoice.id)) {
          return;
        }
        this.busyInvoiceIds.add(invoice.id);
        this.cdr.markForCheck();
        const req = invoice.version !== undefined
          ? this.invoiceService.issue(invoice.id, date, invoice.version)
          : this.invoiceService.issue(invoice.id, date);
        this.apply(req, 'invoices.issued',
          () => {
            this.busyInvoiceIds.delete(invoice.id);
            this.cdr.markForCheck();
          },
          () => {
            this.busyInvoiceIds.delete(invoice.id);
            this.cdr.markForCheck();
          });
      });
  }

  /** Matches a bank statement with the invoices awaiting payment, then shows those marked paid from it. */
  matchStatement(): void {
    const data: InvoiceBankDialogData = {
      openInvoices: this.invoices.filter(inv => inv.status === 'ISSUED' && inv.kind !== 'CREDIT_NOTE' && !!inv.number)
    };
    this.dialog.open(InvoiceBankDialogComponent, { data, width: '680px', maxWidth: '95vw', autoFocus: false })
      .afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe((paid?: Invoice[]) => {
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
      .afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe(result => {
        if (result === 'conflict') {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.reload();
          return;
        }
        if (result && typeof result === 'object') {
          const reminded = result as Invoice;
          this.invoices = this.invoices.map(kept => kept.id === reminded.id ? reminded : kept);
          this.cdr.markForCheck();
        }
      });
  }

  /** Opens a prefilled email dialog to send an issued invoice, deposit invoice, or credit note to one of its client's contacts. */
  sendByEmail(invoice: Invoice): void {
    const data = buildInvoiceEmailData(invoice, this.translate, this.invoiceService);
    this.dialog.open<ClientEmailDialogComponent, ClientEmailDialogData, unknown>(ClientEmailDialogComponent,
      { data, width: '640px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
  }

  /** Opens a new invoice draft prefilled from an existing invoice (preserving exchange rate, shifting period +1 month, stripping deposit deductions). */
  duplicate(invoice: Invoice): void {
    this.write(undefined, duplicateInvoiceDraft(invoice));
  }

  markPaid(invoice: Invoice): void {
    const today = new Date().toLocaleDateString('sv');
    const remaining = invoice.remainingAmount ?? invoice.total;
    const data: InvoiceDateDialogData = { titleKey: 'invoices.paidTitle', messageKey: 'invoices.paidMessage',
      messageParams: { number: invoice.number }, labelKey: 'invoices.paidOn', confirmKey: 'invoices.markPaid', date: today, max: today,
      amountLabelKey: 'invoices.paidAmount', amountHintKey: 'invoices.paidAmountHint', amount: remaining, maxAmount: remaining,
      currencySymbol: this.symbol(invoice) };
    this.dialog.open(InvoiceDateDialogComponent, { data, width: '420px', maxWidth: '95vw' }).afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((result?: string | InvoicePaymentDialogResult) => {
        if (!result) {
          return;
        }
        if (typeof result === 'string') {
          const req$ = invoice.version !== undefined
            ? this.invoiceService.setPaid(invoice.id, result, undefined, invoice.version)
            : this.invoiceService.setPaid(invoice.id, result);
          this.apply(req$, 'invoices.paidDone');
        } else if (result.amount !== null && result.amount !== undefined) {
          const req$ = invoice.version !== undefined
            ? this.invoiceService.setPaid(invoice.id, result.date, result.amount, invoice.version)
            : this.invoiceService.setPaid(invoice.id, result.date, result.amount);
          this.apply(req$, 'invoices.paidDone');
        } else {
          const req$ = invoice.version !== undefined
            ? this.invoiceService.setPaid(invoice.id, result.date, undefined, invoice.version)
            : this.invoiceService.setPaid(invoice.id, result.date);
          this.apply(req$, 'invoices.paidDone');
        }
      });
  }

  creatingCreditNote = false;

  /** Drafts a credit note of an issued invoice, then opens it to reduce for a partial credit. */
  creditNote(invoice: Invoice): void {
    if (this.creatingCreditNote) {
      return;
    }
    this.creatingCreditNote = true;
    const req$ = invoice.version !== undefined
      ? this.invoiceService.creditNote(invoice.id, invoice.version)
      : this.invoiceService.creditNote(invoice.id);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: note => {
        this.creatingCreditNote = false;
        this.invoices = [note, ...this.invoices];
        this.notifications.success('invoices.creditNoteCreated');
        this.cdr.markForCheck();
        this.write(note);
      },
      error: (error: HttpErrorResponse) => {
        this.creatingCreditNote = false;
        this.notifications.error(invoiceErrorKey(error, 'invoices.saveError'));
        if (error.status === 409) {
          this.reload();
        }
        this.cdr.markForCheck();
      }
    });
  }

  readonly busyInvoiceIds = new Set<number>();

  markUnpaid(invoice: Invoice): void {
    if (this.busyInvoiceIds.has(invoice.id)) {
      return;
    }
    this.busyInvoiceIds.add(invoice.id);
    this.cdr.markForCheck();
    const unpaid$ = invoice.version !== undefined
      ? this.invoiceService.setPaid(invoice.id, null, undefined, invoice.version)
      : this.invoiceService.setPaid(invoice.id, null);
    this.apply(unpaid$.pipe(finalize(() => {
      this.busyInvoiceIds.delete(invoice.id);
      this.cdr.markForCheck();
    })), 'invoices.unpaidDone');
  }

  remove(invoice: Invoice): void {
    if (this.busyInvoiceIds.has(invoice.id)) {
      return;
    }
    this.confirm.confirm({ messageKey: 'invoices.deleteConfirm', confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(confirmed => {
      if (!confirmed || this.busyInvoiceIds.has(invoice.id)) {
        return;
      }
      this.busyInvoiceIds.add(invoice.id);
      this.cdr.markForCheck();
      this.invoiceService.delete(invoice.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busyInvoiceIds.delete(invoice.id);
          this.invoices = this.invoices.filter(item => item.id !== invoice.id);
          this.notifications.success('invoices.deleted');
          if (invoice.activityReportId) {
            this.loadInvoiceable();
          }
          this.cdr.markForCheck();
        },
        error: () => {
          this.busyInvoiceIds.delete(invoice.id);
          this.notifications.error('common.deleteError');
          this.cdr.markForCheck();
        }
      });
    });
  }

  download(invoice: Invoice, word = false): void {
    (word ? this.invoiceService.downloadDocx(invoice.id) : this.invoiceService.downloadPdf(invoice.id))
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: blob => saveBlob(blob, `${invoiceFileName(invoice)}-${invoice.number ?? 'draft-' + invoice.id}.${word ? copyExtension(blob) : 'pdf'}`),
      error: () => this.notifications.error(word ? 'invoices.wordError' : 'invoices.pdfError')
    });
  }

  exportYear(year: number, format: AccountingExportFormat): void {
    const english = this.translate.getCurrentLang() === 'en';
    const siren = (this.billing?.siret?.replace(/\D/g, '') ?? '').slice(0, 9);
    this.invoiceService.exportYear(year, format, english ? 'EN' : 'FR')
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: blob => saveBlob(blob, format === 'FEC' ? `${siren}FEC${year}1231.txt` :
        `${english ? 'invoices' : 'factures'}-${year}.csv`),
      error: () => this.notifications.error('invoices.exportError')
    });
  }

  private reloadSub?: Subscription;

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
      this.reloadSub?.unsubscribe();
      this.reloadSub = this.invoiceService.list(freelanceId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: invoices => {
          this.invoices = invoices;
          this.cdr.markForCheck();
        },
        error: () => undefined
      });
    }
  }

  /** A deleted draft of a report frees the month, so the count is read again; it stays as it was when it cannot be. */
  private loadInvoiceable(): void {
    this.invoiceService.invoiceableReports(true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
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
    this.expenseService.list(undefined, true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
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
    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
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
        if (changedMeanwhile(error)) {
          this.reload();
        }
        failed?.(error);
        this.cdr.markForCheck();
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

  /** The symbol of the invoice's currency. */
  symbol(invoice: Invoice): string {
    return CURRENCY_SYMBOLS[invoice.currency ?? 'EUR'];
  }

  foreign(invoice: Invoice): boolean {
    return isForeignInvoice(invoice);
  }
}
