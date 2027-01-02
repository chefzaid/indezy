import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe, DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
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
import { Subject, Subscription, debounceTime, forkJoin } from 'rxjs';
import { TRANSLATED_PAGINATOR } from '../../shared/i18n/translated-paginator-intl';

import { BillingIdentity, CURRENCY_SYMBOLS, ClientDto, Quote, QuoteDraft } from '../../models';
import { AuthService } from '../../services/auth/auth.service';
import { BillingService } from '../../services/billing/billing.service';
import { ClientService } from '../../services/client/client.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ProjectService } from '../../services/project/project.service';
import { QuoteService } from '../../services/quote/quote.service';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { InvoiceDraftDialogComponent, InvoiceDraftDialogData } from '../invoices/draft-dialog/invoice-draft-dialog.component';
import { changedMeanwhile } from '../invoices/invoice-errors';
import { ClientEmailDialogComponent, ClientEmailDialogData } from '../../shared/components/client-email-dialog/client-email-dialog.component';
import { quoteFollowUp } from './quote-follow-up';
import {
  buildDuplicateQuoteDraft,
  buildProjectQuoteDraft,
  buildQuoteEmailDialogData,
  computeQuoteFacets,
  filterQuotes
} from './quote-list.util';
import { QuoteLifecycleActionsHelper } from './quote-lifecycle-actions.helper';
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

  readonly quoteService = inject(QuoteService);
  private readonly billingService = inject(BillingService);
  private readonly clientService = inject(ClientService);
  private readonly projectService = inject(ProjectService);
  private readonly auth = inject(AuthService);
  readonly dialog = inject(MatDialog);
  private readonly translate = inject(TranslateService);
  readonly confirm = inject(ConfirmDialogService);
  readonly notifications = inject(NotificationService);
  readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  readonly destroyRef = inject(DestroyRef);
  readonly cdr = inject(ChangeDetectorRef);
  private readonly lifecycle = new QuoteLifecycleActionsHelper(this);
  private readonly searchInput$ = new Subject<string>();
  openingDialog = false;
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
    const facets = computeQuoteFacets(this._quotes);
    this.years = facets.years;
    this.clientNames = facets.clientNames;
    this.pending = facets.pending;
    this.acceptanceRate = facets.acceptanceRate;
    this.recomputeView();
  }

  recomputeView(): void {
    const q = this.searchQuery.trim().toLowerCase();
    this.hasActiveFilters = this.filter !== 'ALL' || !!q || this.selectedYear !== '' || !!this.selectedClient;
    this.shown = filterQuotes(this._quotes, this.filter, this.searchQuery, this.selectedYear, this.selectedClient);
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
    this.write(undefined, buildDuplicateQuoteDraft(quote));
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
        this.cdr.markForCheck();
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
        const draft = project ? buildProjectQuoteDraft(project, this.billing, this.translate) : null;
        if (!draft) {
          return;
        }
        void this.router.navigate([], { relativeTo: this.route, queryParams: { newForProject: null }, queryParamsHandling: 'merge', replaceUrl: true });
        this.cdr.markForCheck();
        this.write(undefined, draft);
      },
      error: () => this.cdr.markForCheck()
    });
  }

  /** Writes a new draft, or changes one, among the workspace's clients and missions. */
  write(quote?: Quote, written?: QuoteDraft): void {
    const freelanceId = this.auth.getUser()?.id;
    if (!freelanceId || this.openingDialog) {
      return;
    }
    this.openingDialog = true;
    this.cdr.markForCheck();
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
              this.lifecycle.apply(quote ? this.quoteService.update(quote.id, { ...draft, version: quote.version }) : this.quoteService.create(draft),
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

  send(quote: Quote): void { this.lifecycle.send(quote); }

  /** Opens an email dialog that sends the finalized quote with its PDF (and terms) automatically attached. */
  sendByEmail(quote: Quote): void {
    const data = buildQuoteEmailDialogData(quote, this.translate, this.quoteService);
    this.dialog.open<ClientEmailDialogComponent, ClientEmailDialogData, unknown>(ClientEmailDialogComponent,
      { data, width: '640px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
  }

  /** Opens the follow-up of a sent quote awaiting an answer, for one of its client's contacts. */
  followUp(quote: Quote): void {
    this.dialog.open(ClientEmailDialogComponent, { data: quoteFollowUp(quote, this.translate), width: '640px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
  }

  readonly busyQuoteIds = new Set<number>();
  readonly downloadingQuoteIds = new Set<number>();
  billingInFlight = false;

  decide(quote: Quote, accepted: boolean): void { this.lifecycle.decide(quote, accepted); }

  /** Extends an expired or sent quote's validity from today. */
  extend(quote: Quote): void { this.lifecycle.extend(quote); }

  /** Drafts the final invoice of an accepted quote, less its issued deposit, then opens the invoices to review and issue it. */
  invoice(quote: Quote): void { this.lifecycle.invoice(quote); }

  /** Drafts the deposit invoice of an accepted quote, then opens the invoices to issue it. */
  deposit(quote: Quote): void { this.lifecycle.deposit(quote); }

  remove(quote: Quote): void { this.lifecycle.remove(quote); }

  download(quote: Quote, word = false): void { this.lifecycle.download(quote, word); }

  /** The quotes read again, as another tab left them; they stay as they were when they cannot be. */
  reload(): void {
    this.reloadSub?.unsubscribe();
    this.reloadSub = this.quoteService.list().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: quotes => {
        this.quotes = quotes;
        this.cdr.markForCheck();
      },
      error: () => undefined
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
