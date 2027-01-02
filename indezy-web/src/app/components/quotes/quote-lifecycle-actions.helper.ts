import { ChangeDetectorRef, DestroyRef } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import { Observable } from 'rxjs';
import { Invoice, Quote } from '../../models';
import { NotificationService } from '../../services/notification/notification.service';
import { QuoteService } from '../../services/quote/quote.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../shared/utils/download-file';
import { InvoiceDateDialogComponent, InvoiceDateDialogData } from '../invoices/date-dialog/invoice-date-dialog.component';
import { changedMeanwhile } from '../invoices/invoice-errors';
import { quoteErrorKey } from './quote-errors';
import { formatQuoteDownloadName } from './quote-list.util';

export interface QuoteLifecycleHost {
  readonly quoteService: QuoteService;
  readonly dialog: MatDialog;
  readonly confirm: ConfirmDialogService;
  readonly notifications: NotificationService;
  readonly router: Router;
  readonly cdr: ChangeDetectorRef;
  readonly destroyRef: DestroyRef;
  readonly busyQuoteIds: Set<number>;
  readonly downloadingQuoteIds?: Set<number>;
  billingInFlight: boolean;
  quotes: Quote[];
  reload(): void;
}

/**
 * Quote lifecycle mutation actions (send, accept/refuse, extend, invoice/deposit conversion,
 * delete, download, and optimistic-lock conflict reload) extracted from {@link QuotesComponent}.
 */
export class QuoteLifecycleActionsHelper {
  constructor(private readonly host: QuoteLifecycleHost) {}

  send(quote: Quote): void {
    if (this.host.busyQuoteIds.has(quote.id)) {
      return;
    }
    const today = new Date().toLocaleDateString('sv');
    const data: InvoiceDateDialogData = {
      titleKey: 'quotes.sendTitle',
      messageKey: 'quotes.sendMessage',
      labelKey: 'quotes.sendDate',
      confirmKey: 'quotes.send',
      date: today,
      max: today
    };
    this.host.dialog.open(InvoiceDateDialogComponent, { data, width: '420px', maxWidth: '95vw' }).afterClosed()
      .pipe(takeUntilDestroyed(this.host.destroyRef))
      .subscribe((date?: string) => {
        if (date) {
          const req = quote.version !== undefined
            ? this.host.quoteService.send(quote.id, date, quote.version)
            : this.host.quoteService.send(quote.id, date);
          this.applyForQuote(quote.id, req, 'quotes.sent');
        }
      });
  }

  decide(quote: Quote, accepted: boolean): void {
    if (this.host.busyQuoteIds.has(quote.id)) {
      return;
    }
    const callDecide = (value: boolean): Observable<Quote> => quote.version !== undefined
      ? this.host.quoteService.decide(quote.id, value, quote.version)
      : this.host.quoteService.decide(quote.id, value);
    if (accepted && quote.expired) {
      this.host.confirm.confirm({ messageKey: 'quotes.acceptExpiredConfirm', confirmKey: 'quotes.accept' })
        .pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(confirmed => {
          if (confirmed) {
            this.applyForQuote(quote.id, callDecide(true), 'quotes.acceptedDone');
          }
        });
      return;
    }
    if (!accepted) {
      this.host.confirm.confirm({ messageKey: 'quotes.refuseConfirm', confirmKey: 'quotes.refuse', danger: true })
        .pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(confirmed => {
          if (confirmed) {
            this.applyForQuote(quote.id, callDecide(false), 'quotes.refusedDone');
          }
        });
      return;
    }
    this.applyForQuote(quote.id, callDecide(true), 'quotes.acceptedDone');
  }

  extend(quote: Quote): void {
    if (this.host.busyQuoteIds.has(quote.id)) {
      return;
    }
    const req$ = quote.version !== undefined
      ? this.host.quoteService.extend(quote.id, undefined, quote.version)
      : this.host.quoteService.extend(quote.id);
    this.applyForQuote(quote.id, req$, 'quotes.extended');
  }

  invoice(quote: Quote): void {
    if (this.host.billingInFlight || this.host.busyQuoteIds.has(quote.id)) {
      return;
    }
    const req$ = quote.version !== undefined ? this.host.quoteService.invoice(quote.id, quote.version) : this.host.quoteService.invoice(quote.id);
    this.bill(req$, invoice => ({ ...quote, invoiceId: invoice.id }), 'quotes.invoiced');
  }

  deposit(quote: Quote): void {
    if (this.host.billingInFlight || this.host.busyQuoteIds.has(quote.id)) {
      return;
    }
    const req$ = quote.version !== undefined ? this.host.quoteService.deposit(quote.id, quote.version) : this.host.quoteService.deposit(quote.id);
    this.bill(req$, invoice => ({ ...quote, depositInvoiceId: invoice.id }), 'quotes.depositInvoiced');
  }

  remove(quote: Quote): void {
    if (this.host.busyQuoteIds.has(quote.id)) {
      return;
    }
    this.host.confirm.confirm({ messageKey: 'quotes.deleteConfirm', confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(confirmed => {
        if (!confirmed || this.host.busyQuoteIds.has(quote.id)) {
          return;
        }
        this.host.busyQuoteIds.add(quote.id);
        this.host.cdr.markForCheck();
        const del$ = quote.version !== undefined
          ? this.host.quoteService.delete(quote.id, quote.version)
          : this.host.quoteService.delete(quote.id);
        del$.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
          next: () => {
            this.host.busyQuoteIds.delete(quote.id);
            this.host.quotes = this.host.quotes.filter(item => item.id !== quote.id);
            this.host.notifications.success('quotes.deleted');
            this.host.cdr.markForCheck();
          },
          error: (error: unknown) => {
            this.host.busyQuoteIds.delete(quote.id);
            if (error instanceof HttpErrorResponse && error.status === 409) {
              this.host.notifications.error('errors.recordChangedMeanwhile');
              this.host.reload();
            } else {
              this.host.notifications.error('common.deleteError');
            }
            this.host.cdr.markForCheck();
          }
        });
      });
  }

  download(quote: Quote, word = false): void {
    if (this.host.downloadingQuoteIds?.has(quote.id)) {
      return;
    }
    this.host.downloadingQuoteIds?.add(quote.id);
    this.host.cdr.markForCheck();
    (word ? this.host.quoteService.downloadDocx(quote.id) : this.host.quoteService.downloadPdf(quote.id))
      .pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
        next: blob => {
          this.host.downloadingQuoteIds?.delete(quote.id);
          saveBlob(blob, formatQuoteDownloadName(quote, word, blob));
          this.host.cdr.markForCheck();
        },
        error: () => {
          this.host.downloadingQuoteIds?.delete(quote.id);
          this.host.notifications.error(word ? 'invoices.wordError' : 'quotes.pdfError');
          this.host.cdr.markForCheck();
        }
      });
  }

  apply(request: Observable<Quote>, successKey: string, failed?: (error: HttpErrorResponse) => void): void {
    request.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: quote => {
        const known = this.host.quotes.some(item => item.id === quote.id);
        this.host.quotes = known ? this.host.quotes.map(item => item.id === quote.id ? quote : item) : [quote, ...this.host.quotes];
        this.host.notifications.success(successKey);
        this.host.cdr.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.host.notifications.error(quoteErrorKey(error, 'quotes.saveError'));
        failed?.(error);
        this.host.cdr.markForCheck();
      }
    });
  }

  private bill(request: Observable<Invoice>, billed: (invoice: Invoice) => Quote, successKey: string): void {
    if (this.host.billingInFlight) {
      return;
    }
    this.host.billingInFlight = true;
    this.host.cdr.markForCheck();
    request.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: invoice => {
        this.host.billingInFlight = false;
        const changed = billed(invoice);
        this.host.quotes = this.host.quotes.map(item => item.id === changed.id ? changed : item);
        this.host.notifications.success(successKey);
        this.host.cdr.markForCheck();
        void this.host.router.navigate(['/invoices']);
      },
      error: (error: HttpErrorResponse) => {
        this.host.billingInFlight = false;
        this.host.notifications.error(quoteErrorKey(error, 'quotes.saveError'));
        if (error.status === 409) {
          this.host.reload();
        }
        this.host.cdr.markForCheck();
      }
    });
  }

  private applyForQuote(quoteId: number, request: Observable<Quote>, successKey: string): void {
    if (this.host.busyQuoteIds.has(quoteId)) {
      return;
    }
    this.host.busyQuoteIds.add(quoteId);
    this.host.cdr.markForCheck();
    request.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: quote => {
        this.host.busyQuoteIds.delete(quoteId);
        const known = this.host.quotes.some(item => item.id === quote.id);
        this.host.quotes = known ? this.host.quotes.map(item => item.id === quote.id ? quote : item) : [quote, ...this.host.quotes];
        this.host.notifications.success(successKey);
        this.host.cdr.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.host.busyQuoteIds.delete(quoteId);
        this.host.notifications.error(quoteErrorKey(error, 'quotes.saveError'));
        if (changedMeanwhile(error)) {
          this.host.reload();
        }
        this.host.cdr.markForCheck();
      }
    });
  }
}
