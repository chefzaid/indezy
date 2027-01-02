import { HttpErrorResponse } from '@angular/common/http';
import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { TranslateService } from '@ngx-translate/core';
import { Observable } from 'rxjs';
import { BillingIdentity, Invoice, InvoiceDraft } from '../../models';
import { AccountingExportFormat, InvoiceService } from '../../services/invoice/invoice.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../shared/utils/download-file';
import { invoiceErrorKey } from './invoice-errors';
import { formatInvoiceDownloadName, formatInvoiceExportName, resolveCreditNoteRequest } from './invoice-actions.helper';

/** Builds the create or versioned-update observable for saving an invoice draft. */
export function buildInvoiceDraftSaveRequest(
  invoiceService: InvoiceService,
  invoice: Invoice | undefined,
  draft: InvoiceDraft
): Observable<Invoice> {
  return invoice
    ? invoiceService.update(invoice.id, { ...draft, version: invoice.version })
    : invoiceService.create(draft);
}

/** Confirms and deletes a draft invoice while maintaining per-row busy guards. */
export function confirmAndDeleteInvoice(
  confirm: ConfirmDialogService,
  invoiceService: InvoiceService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  busyInvoiceIds: Set<number>,
  invoice: Invoice,
  callbacks: { onBusyChange: () => void; onDeleted: () => void; onConflict?: () => void }
): void {
  if (busyInvoiceIds.has(invoice.id)) {
    return;
  }
  confirm.confirm({ messageKey: 'invoices.deleteConfirm', confirmKey: 'common.delete', danger: true })
    .pipe(takeUntilDestroyed(destroyRef))
    .subscribe(confirmed => {
      if (!confirmed || busyInvoiceIds.has(invoice.id)) {
        return;
      }
      busyInvoiceIds.add(invoice.id);
      callbacks.onBusyChange();
      const del$ = invoice.version !== undefined
        ? invoiceService.delete(invoice.id, invoice.version)
        : invoiceService.delete(invoice.id);
      del$.pipe(takeUntilDestroyed(destroyRef)).subscribe({
        next: () => {
          busyInvoiceIds.delete(invoice.id);
          notifications.success('invoices.deleted');
          callbacks.onDeleted();
        },
        error: (error: unknown) => {
          busyInvoiceIds.delete(invoice.id);
          if (error instanceof HttpErrorResponse && error.status === 409) {
            notifications.error('errors.recordChangedMeanwhile');
            callbacks.onConflict?.();
          } else {
            notifications.error('common.deleteError');
          }
          callbacks.onBusyChange();
        }
      });
    });
}

/** Requests a credit note draft for an issued invoice, handling 409 conflicts cleanly. */
export function requestInvoiceCreditNote(
  invoiceService: InvoiceService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  invoice: Invoice,
  callbacks: { onCreated: (note: Invoice) => void; onError: (conflict: boolean) => void }
): void {
  resolveCreditNoteRequest(invoiceService, invoice).pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: note => {
      notifications.success('invoices.creditNoteCreated');
      callbacks.onCreated(note);
    },
    error: (error: HttpErrorResponse) => {
      notifications.error(invoiceErrorKey(error, 'invoices.saveError'));
      callbacks.onError(error.status === 409);
    }
  });
}

/** Downloads an invoice PDF or Word file and saves it to disk. */
export function downloadInvoiceFile(
  invoiceService: InvoiceService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  invoice: Invoice,
  word: boolean,
  busyIds?: Set<number>,
  onBusyChange?: () => void
): void {
  if (busyIds?.has(invoice.id)) {
    return;
  }
  busyIds?.add(invoice.id);
  onBusyChange?.();
  (word ? invoiceService.downloadDocx(invoice.id) : invoiceService.downloadPdf(invoice.id))
    .pipe(takeUntilDestroyed(destroyRef))
    .subscribe({
      next: blob => {
        busyIds?.delete(invoice.id);
        onBusyChange?.();
        saveBlob(blob, formatInvoiceDownloadName(invoice, word, blob));
      },
      error: () => {
        busyIds?.delete(invoice.id);
        onBusyChange?.();
        notifications.error(word ? 'invoices.wordError' : 'invoices.pdfError');
      }
    });
}

/** Downloads a yearly accounting export (register CSV, FEC, or ZIP archive). */
export function exportInvoicesForYear(
  invoiceService: InvoiceService,
  notifications: NotificationService,
  translate: TranslateService,
  destroyRef: DestroyRef,
  year: number,
  format: AccountingExportFormat,
  billing: BillingIdentity | null,
  onDone?: () => void
): void {
  const english = translate.getCurrentLang() === 'en';
  invoiceService.exportYear(year, format, english ? 'EN' : 'FR')
    .pipe(takeUntilDestroyed(destroyRef))
    .subscribe({
      next: blob => {
        onDone?.();
        saveBlob(blob, formatInvoiceExportName(format, year, english, billing?.siret));
      },
      error: () => {
        onDone?.();
        notifications.error('invoices.exportError');
      }
    });
}
