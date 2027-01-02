import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe, DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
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
import { Observable, Subject, Subscription, debounceTime, forkJoin } from 'rxjs';
import { TRANSLATED_PAGINATOR } from '../../shared/i18n/translated-paginator-intl';

import { BillingIdentity, CURRENCY_SYMBOLS, ClientDto, Invoice, Quote, QuoteDraft } from '../../models';
import { AuthService } from '../../services/auth/auth.service';
import { BillingService } from '../../services/billing/billing.service';
import { ClientService } from '../../services/client/client.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ProjectService } from '../../services/project/project.service';
import { QuoteService } from '../../services/quote/quote.service';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { documentLanguage } from '../../shared/locale/app-locale';
import { copyExtension, saveBlob } from '../../shared/utils/download-file';
import { InvoiceDateDialogComponent, InvoiceDateDialogData } from '../invoices/date-dialog/invoice-date-dialog.component';
import { InvoiceDraftDialogComponent, InvoiceDraftDialogData } from '../invoices/draft-dialog/invoice-draft-dialog.component';
import { changedMeanwhile } from '../invoices/invoice-errors';
import { quoteErrorKey } from './quote-errors';
import { ClientEmailDialogComponent, ClientEmailDialogData } from '../../shared/components/client-email-dialog/client-email-dialog.component';
import { quoteFollowUp } from './quote-follow-up';
import { countKey } from '../../shared/utils/count-key';

export type QuoteFilter = 'ALL' | 'DRAFT' | 'SENT' | 'EXPIRED' | 'ACCEPTED' | 'REFUSED';

/** The workspace's quotes: drafts to write and send, sent ones the client accepts or refuses, accepted ones to invoice. */
@Component({
  providers: [TRANSLATED_PAGINATOR],
  selector: 'app-quotes',
  imports: [PageHeaderComponent, LoadFailedComponent, DatePipe, DecimalPipe, FormsModule, RouterLink, MatButtonModule, MatButtonToggleModule, MatCardModule, MatFormFieldModule, MatIconModule,
    MatInputModule, MatMenuModule, MatPaginatorModule, MatProgressSpinnerModule, MatSelectModule, TranslateModule],
  templateUrl: './quotes.component.html',
  styleUrls: ['./quotes.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class QuotesComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  private readonly quoteService = inject(QuoteService);
  private readonly billingService = inject(BillingService);
  private readonly clientService = inject(ClientService);
  private readonly projectService = inject(ProjectService);
  private readonly auth = inject(AuthService);
  private readonly dialog = inject(MatDialog);
  private readonly translate = inject(TranslateService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly notifications = inject(NotificationService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  private readonly cdr = inject(ChangeDetectorRef);
  private readonly searchInput$ = new Subject<string>();
  private openingDialog = false;
  private loadSub?: Subscription;
  private reloadSub?: Subscription;

  readonly filters: QuoteFilter[] = ['ALL', 'DRAFT', 'SENT', 'EXPIRED', 'ACCEPTED', 'REFUSED'];
  private _filter: QuoteFilter = 'ALL';
  get filter(): QuoteFilter { return this._filter; }
  set filter(value: QuoteFilter) { this._filter = value; this.recomputeView(); }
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
  private _quotes: Quote[] = [];
  get quotes(): Quote[] { return this._quotes; }
  set quotes(value: Quote[]) {
    this._quotes = value;
    this.recompute();
  }
  billing: BillingIdentity | null = null;
  loading = true;
  loadFailed = false;

  years: number[] = [];
  clientNames: string[] = [];
  shown: Quote[] = [];
  pagedShown: Quote[] = [];
  safePageIndex = 0;
  pending = 0;
  acceptanceRate: number | null = null;
  hasActiveFilters = false;

  private recompute(): void {
    const all = this._quotes;
    this.years = [...new Set(all
      .map(quote => Number((quote.issueDate ?? quote.createdAt ?? '').slice(0, 4)))
      .filter(y => Number.isFinite(y) && y > 0))].sort((a, b) => b - a);
    this.clientNames = [...new Set(all.map(quote => quote.clientName).filter((name): name is string => !!name))]
      .sort((a, b) => a.localeCompare(b));
    this.pending = all
      .filter(quote => quote.status === 'SENT' && !quote.expired && (!quote.currency || quote.currency === 'EUR'))
      .reduce((sum, quote) => sum + quote.totalExcludingVat, 0);
    const answered = all.filter(quote => quote.status === 'ACCEPTED' || quote.status === 'REFUSED');
    this.acceptanceRate = answered.length === 0 ? null :
      Math.round(100 * answered.filter(quote => quote.status === 'ACCEPTED').length / answered.length);
    this.recomputeView();
  }

  recomputeView(): void {
    const q = this.searchQuery.trim().toLowerCase();
    this.hasActiveFilters = this.filter !== 'ALL' || !!q || this.selectedYear !== '' || !!this.selectedClient;
    this.shown = this._quotes.filter(quote => {
      const statusOk = this.filter === 'ALL'
        || (this.filter === 'EXPIRED' ? quote.expired : this.filter === 'SENT' ? quote.status === 'SENT' && !quote.expired : quote.status === this.filter);
      if (!statusOk) {
        return false;
      }
      if (this.selectedYear !== '' && Number((quote.issueDate ?? quote.createdAt ?? '').slice(0, 4)) !== this.selectedYear) {
        return false;
      }
      if (this.selectedClient && quote.clientName !== this.selectedClient) {
        return false;
      }
      if (!q) {
        return true;
      }
      return [quote.number, quote.clientName, quote.projectRole, quote.notes]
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

  /** Opens a new quote draft prefilled from an existing quote so recurring proposals take one click. */
  duplicate(quote: Quote): void {
    const draft: QuoteDraft = {
      clientId: quote.clientId,
      projectId: quote.projectId,
      language: quote.language,
      currency: quote.currency,
      validityDays: quote.validityDays,
      depositPercent: quote.depositPercent,
      notes: quote.notes,
      lines: quote.lines.map(line => ({
        description: line.description,
        quantity: line.quantity,
        unitPrice: line.unitPrice,
        vatRate: line.vatRate,
        ...(line.unitCode ? { unitCode: line.unitCode } : {})
      }))
    };
    this.write(undefined, draft);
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
    this.loadSub?.unsubscribe();
    this.loading = true;
    this.loadFailed = false;
    this.cdr.markForCheck();
    this.loadSub = forkJoin({ quotes: this.quoteService.list(), billing: this.billingService.identity() })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: ({ quotes, billing }) => {
        this.billing = billing;
        this.loading = false;
        this.loadFailed = false;
        this.quotes = quotes;
        const forProject = Number(this.route.snapshot.queryParamMap.get('newForProject'));
        if (Number.isInteger(forProject) && forProject > 0) {
          this.writeForProject(forProject);
        }
      },
      error: () => {
        this.loading = false;
        this.loadFailed = true;
        this.notifications.error('quotes.loadError');
        this.cdr.markForCheck();
      }
    });
  }

  /** Opens a new quote draft prefilled from an opportunity (notably a fixed-price forfait project). */
  private writeForProject(projectId: number): void {
    const freelanceId = this.auth.getUser()?.id;
    if (!freelanceId) {
      return;
    }
    this.projectService.getByFreelanceId(freelanceId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: projects => {
        const project = projects.find(item => item.id === projectId);
        const clientId = project?.middlemanId ?? project?.clientId;
        if (!project || !clientId) {
          return;
        }
        const unitPrice = project.pricingKind === 'FORFAIT'
          ? (project.fixedBudget ?? 0)
          : (project.dailyRate || 0);
        const language = documentLanguage(this.translate);
        const vatRate = this.billing?.vatExempt === false ? this.billing.vatRate ?? 20 : 0;
        const draft: QuoteDraft = {
          clientId,
          projectId: project.id,
          language,
          validityDays: 30,
          depositPercent: project.pricingKind === 'FORFAIT' ? 30 : null,
          lines: [{ description: project.role, quantity: 1, unitPrice, vatRate }]
        };
        void this.router.navigate([], { relativeTo: this.route, queryParams: { newForProject: null }, queryParamsHandling: 'merge', replaceUrl: true });
        this.write(undefined, draft);
      }
    });
  }

  /** Writes a new draft, or changes one, among the workspace's clients and missions. */
  write(quote?: Quote, written?: QuoteDraft): void {
    const freelanceId = this.auth.getUser()?.id;
    if (!freelanceId || this.openingDialog) {
      return;
    }
    this.openingDialog = true;
    forkJoin({ clients: this.clientService.getForCurrentFreelance(), projects: this.projectService.getByFreelanceId(freelanceId) })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: ({ clients, projects }) => {
        this.openingDialog = false;
        this.cdr.markForCheck();
        const data: InvoiceDraftDialogData = { clients: this.sorted(clients), projects, quote, quoteDraft: written, forQuote: true,
          vatRate: this.billing?.vatExempt === false ? this.billing.vatRate ?? 20 : 0,
          defaultNotes: !quote && !written ? this.billing?.quoteNotes ?? null : null };
        this.dialog.open(InvoiceDraftDialogComponent, { data, width: '760px', maxWidth: '95vw', autoFocus: false })
          .afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe((draft?: QuoteDraft) => {
            if (draft) {
              // Refused or not saved, the dialog opens again with what was written; saved meanwhile elsewhere, the list is read again.
              this.apply(quote ? this.quoteService.update(quote.id, { ...draft, version: quote.version }) : this.quoteService.create(draft),
                quote ? 'quotes.saved' : 'quotes.created', error => changedMeanwhile(error) ? this.reload() : this.write(quote, draft));
            }
          });
      },
      error: () => {
        this.openingDialog = false;
        this.notifications.error('quotes.loadError');
        this.cdr.markForCheck();
      }
    });
  }

  send(quote: Quote): void {
    if (this.busyQuoteIds.has(quote.id)) {
      return;
    }
    const today = new Date().toLocaleDateString('sv');
    const data: InvoiceDateDialogData = { titleKey: 'quotes.sendTitle', messageKey: 'quotes.sendMessage', labelKey: 'quotes.sendDate',
      confirmKey: 'quotes.send', date: today, max: today };
    this.dialog.open(InvoiceDateDialogComponent, { data, width: '420px', maxWidth: '95vw' }).afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((date?: string) => {
        if (date) {
          const req = quote.version !== undefined
            ? this.quoteService.send(quote.id, date, quote.version)
            : this.quoteService.send(quote.id, date);
          this.applyForQuote(quote.id, req, 'quotes.sent');
        }
      });
  }

  /** Opens an email dialog that sends the finalized quote with its PDF (and terms) automatically attached. */
  sendByEmail(quote: Quote): void {
    const number = quote.number ?? `#${quote.id}`;
    const en = quote.language === 'EN';
    const locale = en ? 'en-GB' : 'fr-FR';
    const amount = new Intl.NumberFormat(locale, { style: 'currency', currency: quote.currency ?? 'EUR' }).format(quote.total);
    const validUntil = quote.validUntil ?
      new Intl.DateTimeFormat(locale, { dateStyle: 'long' }).format(new Date(`${quote.validUntil}T12:00:00`)) : '';
    const roleSuffix = quote.projectRole ? ` — ${quote.projectRole}` : '';
    const data: ClientEmailDialogData = {
      title: this.translate.instant('quotes.sendEmailTitle', { number }),
      clientId: quote.clientId,
      projectId: quote.projectId ?? null,
      language: en ? 'EN' : 'FR',
      attachmentHintKey: 'quotes.pdfAttachedHint',
      deliver: (contactId, { subject, body }) => this.quoteService.sendByEmail(quote.id, { contactId, subject, body, copy: true }),
      write: (firstName, signature) => {
        const greeting = en ? `Hello${firstName ? ' ' + firstName : ''},` : `Bonjour${firstName ? ' ' + firstName : ''},`;
        const validPart = validUntil ? (en ? ` (valid until ${validUntil})` : ` (valable jusqu'au ${validUntil})`) : '';
        const subject = en ? `Quote ${number}${roleSuffix}` : `Devis ${number}${roleSuffix}`;
        const body = en
          ? `${greeting}\n\nPlease find attached quote ${number} for ${amount}${validPart}.\n\nPlease do not hesitate to reach out if you have any questions.\n\nKind regards,\n${signature}`.trimEnd()
          : `${greeting}\n\nVeuillez trouver ci-joint le devis ${number} d'un montant de ${amount}${validPart}.\n\nN'hésitez pas à revenir vers moi pour toute question.\n\nBien cordialement,\n${signature}`.trimEnd();
        return { subject, body };
      }
    };
    this.dialog.open<ClientEmailDialogComponent, ClientEmailDialogData, unknown>(ClientEmailDialogComponent,
      { data, width: '640px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
  }

  /** Opens the follow-up of a sent quote awaiting an answer, for one of its client's contacts. */
  followUp(quote: Quote): void {
    this.dialog.open(ClientEmailDialogComponent, { data: quoteFollowUp(quote, this.translate), width: '640px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
  }

  readonly busyQuoteIds = new Set<number>();

  decide(quote: Quote, accepted: boolean): void {
    if (this.busyQuoteIds.has(quote.id)) {
      return;
    }
    const callDecide = (value: boolean): Observable<Quote> => quote.version !== undefined
      ? this.quoteService.decide(quote.id, value, quote.version)
      : this.quoteService.decide(quote.id, value);
    if (accepted && quote.expired) {
      this.confirm.confirm({ messageKey: 'quotes.acceptExpiredConfirm', confirmKey: 'quotes.accept' })
        .pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
          if (confirmed) {
            this.applyForQuote(quote.id, callDecide(true), 'quotes.acceptedDone');
          }
        });
      return;
    }
    if (!accepted) {
      this.confirm.confirm({ messageKey: 'quotes.refuseConfirm', confirmKey: 'quotes.refuse', danger: true })
        .pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
          if (confirmed) {
            this.applyForQuote(quote.id, callDecide(false), 'quotes.refusedDone');
          }
        });
      return;
    }
    this.applyForQuote(quote.id, callDecide(true), 'quotes.acceptedDone');
  }

  /** Extends an expired or sent quote's validity from today. */
  extend(quote: Quote): void {
    const req$ = quote.version !== undefined
      ? this.quoteService.extend(quote.id, undefined, quote.version)
      : this.quoteService.extend(quote.id);
    this.applyForQuote(quote.id, req$, 'quotes.extended');
  }

  billingInFlight = false;

  /** Drafts the final invoice of an accepted quote, less its issued deposit, then opens the invoices to review and issue it. */
  invoice(quote: Quote): void {
    const req$ = quote.version !== undefined ? this.quoteService.invoice(quote.id, quote.version) : this.quoteService.invoice(quote.id);
    this.bill(req$, invoice => ({ ...quote, invoiceId: invoice.id }), 'quotes.invoiced');
  }

  /** Drafts the deposit invoice of an accepted quote, then opens the invoices to issue it. */
  deposit(quote: Quote): void {
    const req$ = quote.version !== undefined ? this.quoteService.deposit(quote.id, quote.version) : this.quoteService.deposit(quote.id);
    this.bill(req$, invoice => ({ ...quote, depositInvoiceId: invoice.id }), 'quotes.depositInvoiced');
  }

  private bill(request: Observable<Invoice>, billed: (invoice: Invoice) => Quote, successKey: string): void {
    if (this.billingInFlight) {
      return;
    }
    this.billingInFlight = true;
    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: invoice => {
        this.billingInFlight = false;
        const changed = billed(invoice);
        this.quotes = this.quotes.map(item => item.id === changed.id ? changed : item);
        this.notifications.success(successKey);
        this.cdr.markForCheck();
        void this.router.navigate(['/invoices']);
      },
      error: (error: HttpErrorResponse) => {
        this.billingInFlight = false;
        this.notifications.error(quoteErrorKey(error, 'quotes.saveError'));
        if (error.status === 409) {
          this.reload();
        }
        this.cdr.markForCheck();
      }
    });
  }

  remove(quote: Quote): void {
    if (this.busyQuoteIds.has(quote.id)) {
      return;
    }
    this.confirm.confirm({ messageKey: 'quotes.deleteConfirm', confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
        if (!confirmed || this.busyQuoteIds.has(quote.id)) {
          return;
        }
        this.busyQuoteIds.add(quote.id);
        this.cdr.markForCheck();
        this.quoteService.delete(quote.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: () => {
            this.busyQuoteIds.delete(quote.id);
            this.quotes = this.quotes.filter(item => item.id !== quote.id);
            this.notifications.success('quotes.deleted');
            this.cdr.markForCheck();
          },
          error: () => {
            this.busyQuoteIds.delete(quote.id);
            this.notifications.error('common.deleteError');
            this.cdr.markForCheck();
          }
        });
      });
  }

  download(quote: Quote, word = false): void {
    const english = quote.language === 'EN';
    (word ? this.quoteService.downloadDocx(quote.id) : this.quoteService.downloadPdf(quote.id))
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: blob => saveBlob(blob, `${english ? 'quote' : 'devis'}-${quote.number ?? (english ? 'draft-' : 'brouillon-') + quote.id}.${word ? copyExtension(blob) : 'pdf'}`),
        error: () => this.notifications.error(word ? 'invoices.wordError' : 'quotes.pdfError')
      });
  }

  /** Shows the quote as the server answered, first in the list when new; a refusal says why when the server does. */
  /** The quotes read again, as another tab left them; they stay as they were when they cannot be. */
  private reload(): void {
    this.reloadSub?.unsubscribe();
    this.reloadSub = this.quoteService.list().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ next: quotes => this.quotes = quotes, error: () => undefined });
  }

  private applyForQuote(quoteId: number, request: Observable<Quote>, successKey: string): void {
    if (this.busyQuoteIds.has(quoteId)) {
      return;
    }
    this.busyQuoteIds.add(quoteId);
    this.cdr.markForCheck();
    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: quote => {
        this.busyQuoteIds.delete(quoteId);
        const known = this.quotes.some(item => item.id === quote.id);
        this.quotes = known ? this.quotes.map(item => item.id === quote.id ? quote : item) : [quote, ...this.quotes];
        this.notifications.success(successKey);
        this.cdr.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.busyQuoteIds.delete(quoteId);
        this.notifications.error(quoteErrorKey(error, 'quotes.saveError'));
        if (changedMeanwhile(error)) {
          this.reload();
        }
        this.cdr.markForCheck();
      }
    });
  }

  private apply(request: Observable<Quote>, successKey: string, failed?: (error: HttpErrorResponse) => void): void {
    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: quote => {
        const known = this.quotes.some(item => item.id === quote.id);
        this.quotes = known ? this.quotes.map(item => item.id === quote.id ? quote : item) : [quote, ...this.quotes];
        this.notifications.success(successKey);
      },
      error: (error: HttpErrorResponse) => {
        this.notifications.error(quoteErrorKey(error, 'quotes.saveError'));
        failed?.(error);
        this.cdr.markForCheck();
      }
    });
  }

  private sorted(clients: ClientDto[]): ClientDto[] {
    return [...clients].sort((a, b) => a.companyName.localeCompare(b.companyName));
  }

  /** The symbol of the quote's currency. */
  symbol(quote: Quote): string {
    return CURRENCY_SYMBOLS[quote.currency ?? 'EUR'];
  }
}
