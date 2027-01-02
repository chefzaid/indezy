import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { MatDialog } from '@angular/material/dialog';
import { Observable, Subscription, forkJoin } from 'rxjs';
import { BillingIdentity, Expense, Invoice, InvoiceDraft, InvoiceableReport, ProjectDto } from '../../models';
import { BillingService } from '../../services/billing/billing.service';
import { ClientService } from '../../services/client/client.service';
import { InvoiceService } from '../../services/invoice/invoice.service';
import { NotificationService } from '../../services/notification/notification.service';
import { changedMeanwhile, invoiceErrorKey } from './invoice-errors';
import {
  buildInvoiceDraftDialogData,
  mergeUpdatedInvoice,
  openInvoiceDraftDialog,
  openInvoiceReportDialog
} from './invoice-actions.helper';
import { requestInvoiceCreditNote } from './invoice-dialogs.helper';

export interface InvoicesHost {
  invoices: Invoice[];
  billing: BillingIdentity | null;
  toInvoice: InvoiceableReport[];
  rebillableExpenses: Expense[];
  loading: boolean;
  loadFailed: boolean;
  openingDialog: boolean;
  creatingCreditNote: boolean;
  taxRefreshKey: number;
  markForCheck(): void;
  loadInvoiceable(): void;
  loadExpenseYears(): void;
  reload(): void;
  write(invoice?: Invoice, draft?: InvoiceDraft): void;
  saveDraft(invoice: Invoice | undefined, draft: InvoiceDraft): void;
  apply(request: Observable<Invoice>, successKey: string, saved?: () => void, failed?: (error: HttpErrorResponse) => void): void;
}

export function runLoadInvoicesPage(
  host: InvoicesHost,
  freelanceId: number | undefined,
  previousSub: Subscription | undefined,
  invoiceService: InvoiceService,
  billingService: BillingService,
  notifications: NotificationService,
  destroyRef: DestroyRef
): Subscription | undefined {
  if (!freelanceId) {
    host.loading = false;
    host.markForCheck();
    return previousSub;
  }
  host.loading = true;
  host.loadFailed = false;
  host.markForCheck();
  previousSub?.unsubscribe();
  return forkJoin({ invoices: invoiceService.list(freelanceId), billing: billingService.identity() })
    .pipe(takeUntilDestroyed(destroyRef))
    .subscribe({
      next: ({ invoices, billing }) => {
        host.billing = billing;
        host.loading = false;
        host.loadFailed = false;
        host.invoices = invoices;
        host.loadInvoiceable();
        host.loadExpenseYears();
      },
      error: () => {
        host.loading = false;
        host.loadFailed = true;
        notifications.error('invoices.loadError');
        host.markForCheck();
      }
    });
}

export function runOpenWriteInvoiceDialog(
  host: InvoicesHost,
  clientService: ClientService,
  projects$: Observable<ProjectDto[]>,
  dialog: MatDialog,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  invoice?: Invoice,
  draft?: InvoiceDraft
): void {
  if (host.openingDialog) {
    return;
  }
  host.openingDialog = true;
  host.markForCheck();
  forkJoin({ clients: clientService.getForCurrentFreelance(), projects: projects$ })
    .pipe(takeUntilDestroyed(destroyRef))
    .subscribe({
      next: ({ clients, projects }) => {
        host.openingDialog = false;
        host.markForCheck();
        const data = buildInvoiceDraftDialogData(clients, projects, host.billing, host.rebillableExpenses, invoice, draft);
        openInvoiceDraftDialog(dialog, data).pipe(takeUntilDestroyed(destroyRef)).subscribe(savedDraft => {
          if (savedDraft) {
            host.saveDraft(invoice, savedDraft);
          }
        });
      },
      error: () => {
        host.openingDialog = false;
        notifications.error('invoices.loadError');
        host.markForCheck();
      }
    });
}

export function runOpenInvoiceFromReportDialog(
  host: InvoicesHost,
  invoiceService: InvoiceService,
  dialog: MatDialog,
  notifications: NotificationService,
  destroyRef: DestroyRef
): void {
  if (host.openingDialog) {
    return;
  }
  host.openingDialog = true;
  host.markForCheck();
  invoiceService.invoiceableReports().pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: reports => {
      host.openingDialog = false;
      host.toInvoice = reports;
      host.markForCheck();
      openInvoiceReportDialog(dialog, reports).pipe(takeUntilDestroyed(destroyRef)).subscribe(report => {
        if (report) {
          host.apply(invoiceService.fromReport(report.projectId, report.year, report.month), 'invoices.fromReportCreated', () => {
            host.toInvoice = host.toInvoice.filter(item => item.reportId !== report.reportId);
            host.markForCheck();
          });
        }
      });
    },
    error: () => {
      host.openingDialog = false;
      notifications.error('invoices.loadError');
      host.markForCheck();
    }
  });
}

export function runCreateInvoiceCreditNote(
  host: InvoicesHost,
  invoiceService: InvoiceService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  invoice: Invoice
): void {
  if (host.creatingCreditNote) {
    return;
  }
  host.creatingCreditNote = true;
  host.markForCheck();
  requestInvoiceCreditNote(invoiceService, notifications, destroyRef, invoice, {
    onCreated: note => {
      host.creatingCreditNote = false;
      host.invoices = [note, ...host.invoices];
      host.markForCheck();
      host.write(note);
    },
    onError: conflict => {
      host.creatingCreditNote = false;
      if (conflict) {
        host.reload();
      }
      host.markForCheck();
    }
  });
}

export function runApplyInvoiceMutation(
  host: InvoicesHost,
  request: Observable<Invoice>,
  successKey: string,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  saved?: () => void,
  failed?: (error: HttpErrorResponse) => void
): void {
  request.pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: invoice => {
      host.invoices = mergeUpdatedInvoice(host.invoices, invoice);
      if (invoice.kind === 'CREDIT_NOTE' && invoice.creditedInvoiceId && invoice.status !== 'DRAFT') {
        host.reload();
      }
      host.taxRefreshKey++;
      host.loadExpenseYears();
      notifications.success(successKey);
      saved?.();
      host.markForCheck();
    },
    error: (error: HttpErrorResponse) => {
      notifications.error(invoiceErrorKey(error, 'invoices.saveError'));
      if (changedMeanwhile(error)) {
        host.reload();
      }
      failed?.(error);
      host.markForCheck();
    }
  });
}
