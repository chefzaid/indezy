import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject } from '@angular/core';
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
import { Observable, forkJoin } from 'rxjs';
import { TRANSLATED_PAGINATOR } from '../../shared/i18n/translated-paginator-intl';

import { BillingIdentity, ClientDto, Invoice, Quote, QuoteDraft } from '../../models';
import { AuthService } from '../../services/auth/auth.service';
import { BillingService } from '../../services/billing/billing.service';
import { ClientService } from '../../services/client/client.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ProjectService } from '../../services/project/project.service';
import { QuoteService } from '../../services/quote/quote.service';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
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
  imports: [PageHeaderComponent, DatePipe, DecimalPipe, FormsModule, RouterLink, MatButtonModule, MatButtonToggleModule, MatCardModule, MatFormFieldModule, MatIconModule,
    MatInputModule, MatMenuModule, MatPaginatorModule, MatProgressSpinnerModule, MatSelectModule, TranslateModule],
  templateUrl: './quotes.component.html',
  styleUrls: ['./quotes.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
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

  readonly filters: QuoteFilter[] = ['ALL', 'DRAFT', 'SENT', 'EXPIRED', 'ACCEPTED', 'REFUSED'];
  filter: QuoteFilter = 'ALL';
  searchQuery = '';
  selectedYear: number | '' = '';
  selectedClient = '';
  pageIndex = 0;
  pageSize = 20;
  readonly pageSizeOptions = [10, 20, 50];
  quotes: Quote[] = [];
  billing: BillingIdentity | null = null;
  loading = true;

  get years(): number[] {
    const years = this.quotes.map(quote => Number((quote.issueDate ?? quote.createdAt ?? '').slice(0, 4))).filter(y => Number.isFinite(y) && y > 0);
    return [...new Set(years)].sort((a, b) => b - a);
  }

  get clientNames(): string[] {
    return [...new Set(this.quotes.map(quote => quote.clientName).filter((name): name is string => !!name))]
      .sort((a, b) => a.localeCompare(b));
  }

  get shown(): Quote[] {
    const q = this.searchQuery.trim().toLowerCase();
    return this.quotes.filter(quote => {
      const statusOk = this.filter === 'ALL' || (this.filter === 'EXPIRED' ? quote.expired : quote.status === this.filter);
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
  }

  get pagedShown(): Quote[] {
    const all = this.shown;
    const maxPage = Math.max(0, Math.ceil(all.length / this.pageSize) - 1);
    const index = Math.min(this.pageIndex, maxPage);
    return all.slice(index * this.pageSize, (index + 1) * this.pageSize);
  }

  get safePageIndex(): number {
    const maxPage = Math.max(0, Math.ceil(this.shown.length / this.pageSize) - 1);
    return Math.min(this.pageIndex, maxPage);
  }

  onPageChange(event: PageEvent): void {
    this.pageIndex = event.pageIndex;
    this.pageSize = event.pageSize;
  }

  resetPage(): void {
    this.pageIndex = 0;
  }

  /** Opens a new quote draft prefilled from an existing quote so recurring proposals take one click. */
  duplicate(quote: Quote): void {
    const draft: QuoteDraft = {
      clientId: quote.clientId,
      projectId: quote.projectId,
      language: quote.language,
      validityDays: quote.validityDays,
      depositPercent: quote.depositPercent,
      notes: quote.notes,
      lines: quote.lines.map(line => ({
        description: line.description,
        quantity: line.quantity,
        unitPrice: line.unitPrice,
        vatRate: line.vatRate
      }))
    };
    this.write(undefined, draft);
  }

  /** Sent quotes still waiting for the client's answer, before VAT: the work in the balance. */
  get pending(): number {
    return this.quotes.filter(quote => quote.status === 'SENT' && !quote.expired).reduce((sum, quote) => sum + quote.totalExcludingVat, 0);
  }

  /** The share of answered quotes the clients accepted, in percent; null before any answer. */
  get acceptanceRate(): number | null {
    const answered = this.quotes.filter(quote => quote.status === 'ACCEPTED' || quote.status === 'REFUSED');
    return answered.length === 0 ? null : Math.round(100 * answered.filter(quote => quote.status === 'ACCEPTED').length / answered.length);
  }

  ngOnInit(): void {
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      const q = params.get('q');
      if (q !== null) {
        this.searchQuery = q;
        this.resetPage();
      }
    });
    forkJoin({ quotes: this.quoteService.list(), billing: this.billingService.identity() }).subscribe({
      next: ({ quotes, billing }) => {
        this.quotes = quotes;
        this.billing = billing;
        this.loading = false;
        const forProject = Number(this.route.snapshot.queryParamMap.get('newForProject'));
        if (Number.isInteger(forProject) && forProject > 0) {
          this.writeForProject(forProject);
        }
      },
      error: () => {
        this.loading = false;
        this.notifications.error('quotes.loadError');
      }
    });
  }

  /** Opens a new quote draft prefilled from an opportunity (notably a fixed-price forfait project). */
  private writeForProject(projectId: number): void {
    const freelanceId = this.auth.getUser()?.id;
    if (!freelanceId) {
      return;
    }
    this.projectService.getByFreelanceId(freelanceId).subscribe({
      next: projects => {
        const project = projects.find(item => item.id === projectId);
        const clientId = project?.middlemanId ?? project?.clientId;
        if (!project || !clientId) {
          return;
        }
        const unitPrice = project.pricingKind === 'FORFAIT'
          ? (project.fixedBudget ?? 0)
          : (project.dailyRate || 0);
        const language = this.translate.getCurrentLang() === 'en' ? 'EN' : 'FR';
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
    if (!freelanceId) {
      return;
    }
    forkJoin({ clients: this.clientService.getForCurrentFreelance(), projects: this.projectService.getByFreelanceId(freelanceId) }).subscribe({
      next: ({ clients, projects }) => {
        const data: InvoiceDraftDialogData = { clients: this.sorted(clients), projects, quote, quoteDraft: written, forQuote: true,
          vatRate: this.billing?.vatExempt === false ? this.billing.vatRate ?? 20 : 0 };
        this.dialog.open(InvoiceDraftDialogComponent, { data, width: '760px', maxWidth: '96vw', autoFocus: false })
          .afterClosed().subscribe((draft?: QuoteDraft) => {
            if (draft) {
              // Refused or not saved, the dialog opens again with what was written; saved meanwhile elsewhere, the list is read again.
              this.apply(quote ? this.quoteService.update(quote.id, { ...draft, version: quote.version }) : this.quoteService.create(draft),
                quote ? 'quotes.saved' : 'quotes.created', error => changedMeanwhile(error) ? this.reload() : this.write(quote, draft));
            }
          });
      },
      error: () => this.notifications.error('quotes.loadError')
    });
  }

  send(quote: Quote): void {
    const today = new Date().toLocaleDateString('sv');
    const data: InvoiceDateDialogData = { titleKey: 'quotes.sendTitle', messageKey: 'quotes.sendMessage', labelKey: 'quotes.sendDate',
      confirmKey: 'quotes.send', date: today, max: today };
    this.dialog.open(InvoiceDateDialogComponent, { data, width: '420px' }).afterClosed().subscribe((date?: string) => {
      if (date) {
        this.apply(this.quoteService.send(quote.id, date), 'quotes.sent');
      }
    });
  }

  /** Opens an email dialog that sends the finalized quote with its PDF (and terms) automatically attached. */
  sendByEmail(quote: Quote): void {
    const number = quote.number ?? `#${quote.id}`;
    const en = quote.language === 'EN';
    const locale = en ? 'en-US' : 'fr-FR';
    const amount = new Intl.NumberFormat(locale, { style: 'currency', currency: 'EUR' }).format(quote.total);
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

  decide(quote: Quote, accepted: boolean): void {
    this.apply(this.quoteService.decide(quote.id, accepted), accepted ? 'quotes.acceptedDone' : 'quotes.refusedDone');
  }

  /** Drafts the final invoice of an accepted quote, less its issued deposit, then opens the invoices to review and issue it. */
  invoice(quote: Quote): void {
    this.bill(this.quoteService.invoice(quote.id), invoice => ({ ...quote, invoiceId: invoice.id }), 'quotes.invoiced');
  }

  /** Drafts the deposit invoice of an accepted quote, then opens the invoices to issue it. */
  deposit(quote: Quote): void {
    this.bill(this.quoteService.deposit(quote.id), invoice => ({ ...quote, depositInvoiceId: invoice.id }), 'quotes.depositInvoiced');
  }

  private bill(request: Observable<Invoice>, billed: (invoice: Invoice) => Quote, successKey: string): void {
    request.subscribe({
      next: invoice => {
        const changed = billed(invoice);
        this.quotes = this.quotes.map(item => item.id === changed.id ? changed : item);
        this.notifications.success(successKey);
        void this.router.navigate(['/invoices']);
      },
      error: (error: HttpErrorResponse) => this.notifications.error(quoteErrorKey(error, 'quotes.saveError'))
    });
  }

  remove(quote: Quote): void {
    this.confirm.confirm({ messageKey: 'quotes.deleteConfirm', confirmKey: 'common.delete', danger: true }).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.quoteService.delete(quote.id).subscribe({
        next: () => {
          this.quotes = this.quotes.filter(item => item.id !== quote.id);
          this.notifications.success('quotes.deleted');
        },
        error: () => this.notifications.error('common.deleteError')
      });
    });
  }

  download(quote: Quote, word = false): void {
    const english = quote.language === 'EN';
    (word ? this.quoteService.downloadDocx(quote.id) : this.quoteService.downloadPdf(quote.id)).subscribe({
      next: blob => saveBlob(blob, `${english ? 'quote' : 'devis'}-${quote.number ?? (english ? 'draft-' : 'brouillon-') + quote.id}.${word ? copyExtension(blob) : 'pdf'}`),
      error: () => this.notifications.error(word ? 'invoices.wordError' : 'quotes.pdfError')
    });
  }

  /** Shows the quote as the server answered, first in the list when new; a refusal says why when the server does. */
  /** The quotes read again, as another tab left them; they stay as they were when they cannot be. */
  private reload(): void {
    this.quoteService.list().subscribe({ next: quotes => this.quotes = quotes, error: () => undefined });
  }

  private apply(request: Observable<Quote>, successKey: string, failed?: (error: HttpErrorResponse) => void): void {
    request.subscribe({
      next: quote => {
        const known = this.quotes.some(item => item.id === quote.id);
        this.quotes = known ? this.quotes.map(item => item.id === quote.id ? quote : item) : [quote, ...this.quotes];
        this.notifications.success(successKey);
      },
      error: (error: HttpErrorResponse) => {
        this.notifications.error(quoteErrorKey(error, 'quotes.saveError'));
        failed?.(error);
      }
    });
  }

  private sorted(clients: ClientDto[]): ClientDto[] {
    return [...clients].sort((a, b) => a.companyName.localeCompare(b.companyName));
  }
}
