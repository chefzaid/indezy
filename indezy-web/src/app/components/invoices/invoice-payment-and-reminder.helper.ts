import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatDialog } from '@angular/material/dialog';
import { TranslateService } from '@ngx-translate/core';
import { Observable, finalize } from 'rxjs';
import { Invoice } from '../../models';
import { InvoiceService } from '../../services/invoice/invoice.service';
import { NotificationService } from '../../services/notification/notification.service';
import { countKey } from '../../shared/utils/count-key';
import { InvoicePaymentDialogResult } from './date-dialog/invoice-date-dialog.component';
import {
  buildIssueDialogData,
  buildMarkPaidDialogData,
  mergePaidInvoices,
  openInvoiceBankDialog,
  openInvoiceDateDialog,
  openInvoiceReminderDialog,
  resolveIssueRequest,
  resolvePaidRequest,
  resolveUnpaidRequest
} from './invoice-actions.helper';

export interface InvoiceApplyFn {
  (request: Observable<Invoice>, successKey: string, saved?: () => void, failed?: () => void): void;
}

export function runIssueInvoice(
  dialog: MatDialog,
  invoiceService: InvoiceService,
  destroyRef: DestroyRef,
  busyInvoiceIds: Set<number>,
  invoice: Invoice,
  onBusyChange: () => void,
  apply: InvoiceApplyFn
): void {
  if (busyInvoiceIds.has(invoice.id)) {
    return;
  }
  openInvoiceDateDialog<string>(dialog, buildIssueDialogData(new Date().toLocaleDateString('sv')))
    .pipe(takeUntilDestroyed(destroyRef))
    .subscribe(date => {
      if (!date || busyInvoiceIds.has(invoice.id)) {
        return;
      }
      busyInvoiceIds.add(invoice.id);
      onBusyChange();
      const clearBusy = (): void => {
        busyInvoiceIds.delete(invoice.id);
        onBusyChange();
      };
      apply(resolveIssueRequest(invoiceService, invoice, date), 'invoices.issued', clearBusy, clearBusy);
    });
}

export function runMatchStatement(
  dialog: MatDialog,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  getInvoices: () => Invoice[],
  onMerged: (merged: Invoice[]) => void
): void {
  openInvoiceBankDialog(dialog, getInvoices()).pipe(takeUntilDestroyed(destroyRef)).subscribe(paid => {
    if (paid?.length) {
      onMerged(mergePaidInvoices(getInvoices(), paid));
      notifications.success(countKey('invoices.bank.done', paid.length), 4000, { count: paid.length });
    }
  });
}

export function runRemindInvoice(
  dialog: MatDialog,
  translate: TranslateService,
  invoiceService: InvoiceService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  invoice: Invoice,
  callbacks: { onConflict: () => void; onUpdated: (reminded: Invoice) => void }
): void {
  openInvoiceReminderDialog(dialog, invoice, translate, invoiceService)
    .pipe(takeUntilDestroyed(destroyRef))
    .subscribe(result => {
      if (result === 'conflict') {
        notifications.error('errors.recordChangedMeanwhile');
        callbacks.onConflict();
        return;
      }
      if (result && typeof result === 'object') {
        callbacks.onUpdated(result as Invoice);
      }
    });
}

export function runMarkPaidInvoice(
  dialog: MatDialog,
  invoiceService: InvoiceService,
  destroyRef: DestroyRef,
  invoice: Invoice,
  currencySymbol: string,
  apply: InvoiceApplyFn
): void {
  openInvoiceDateDialog<string | InvoicePaymentDialogResult>(
    dialog,
    buildMarkPaidDialogData(invoice, new Date().toLocaleDateString('sv'), currencySymbol)
  ).pipe(takeUntilDestroyed(destroyRef)).subscribe(result => {
    if (result) {
      apply(resolvePaidRequest(invoiceService, invoice, result), 'invoices.paidDone');
    }
  });
}

export function runMarkUnpaidInvoice(
  invoiceService: InvoiceService,
  busyInvoiceIds: Set<number>,
  invoice: Invoice,
  onBusyChange: () => void,
  apply: InvoiceApplyFn
): void {
  if (busyInvoiceIds.has(invoice.id)) {
    return;
  }
  busyInvoiceIds.add(invoice.id);
  onBusyChange();
  apply(resolveUnpaidRequest(invoiceService, invoice).pipe(finalize(() => {
    busyInvoiceIds.delete(invoice.id);
    onBusyChange();
  })), 'invoices.unpaidDone');
}
