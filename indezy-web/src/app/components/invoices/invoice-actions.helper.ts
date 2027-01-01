import { MatDialog } from '@angular/material/dialog';
import { TranslateService } from '@ngx-translate/core';
import { Observable } from 'rxjs';
import { BillingIdentity, ClientDto, Expense, Invoice, InvoiceDraft, InvoiceableReport, ProjectDto } from '../../models';
import { AccountingExportFormat, InvoiceService } from '../../services/invoice/invoice.service';
import { ClientEmailDialogComponent, ClientEmailDialogData } from '../../shared/components/client-email-dialog/client-email-dialog.component';
import { copyExtension } from '../../shared/utils/download-file';
import { InvoiceBankDialogComponent, InvoiceBankDialogData } from './bank-dialog/invoice-bank-dialog.component';
import { InvoiceDateDialogComponent, InvoiceDateDialogData, InvoicePaymentDialogResult } from './date-dialog/invoice-date-dialog.component';
import { InvoiceDraftDialogComponent, InvoiceDraftDialogData } from './draft-dialog/invoice-draft-dialog.component';
import { buildInvoiceEmailData, invoiceFileName } from './invoice-list.util';
import { paymentReminder } from './payment-reminder/payment-reminder';
import { InvoiceReportDialogComponent } from './report-dialog/invoice-report-dialog.component';

export function buildInvoiceDraftDialogData(
  clients: ClientDto[],
  projects: ProjectDto[],
  billing: BillingIdentity | null,
  rebillableExpenses: Expense[],
  invoice?: Invoice,
  draft?: InvoiceDraft
): InvoiceDraftDialogData {
  return {
    clients: [...clients].sort((a, b) => a.companyName.localeCompare(b.companyName)),
    projects,
    invoice,
    draft,
    vatRate: billing?.vatExempt === false ? billing.vatRate ?? 20 : 0,
    defaultNotes: !invoice && !draft ? billing?.invoiceNotes ?? null : null,
    rebillableExpenses: invoice?.kind === 'CREDIT_NOTE' ? [] : rebillableExpenses
  };
}

export function buildIssueDialogData(today: string): InvoiceDateDialogData {
  return {
    titleKey: 'invoices.issueTitle',
    messageKey: 'invoices.issueMessage',
    labelKey: 'invoices.issueDate',
    confirmKey: 'invoices.issue',
    date: today,
    max: today
  };
}

export function buildMarkPaidDialogData(invoice: Invoice, today: string, currencySymbol: string): InvoiceDateDialogData {
  const remaining = invoice.remainingAmount ?? invoice.total;
  return {
    titleKey: 'invoices.paidTitle',
    messageKey: 'invoices.paidMessage',
    messageParams: { number: invoice.number },
    labelKey: 'invoices.paidOn',
    confirmKey: 'invoices.markPaid',
    date: today,
    max: today,
    amountLabelKey: 'invoices.paidAmount',
    amountHintKey: 'invoices.paidAmountHint',
    amount: remaining,
    maxAmount: remaining,
    currencySymbol
  };
}

export function resolveIssueRequest(service: InvoiceService, invoice: Invoice, date: string): Observable<Invoice> {
  return invoice.version !== undefined
    ? service.issue(invoice.id, date, invoice.version)
    : service.issue(invoice.id, date);
}

export function resolveCreditNoteRequest(service: InvoiceService, invoice: Invoice): Observable<Invoice> {
  return invoice.version !== undefined
    ? service.creditNote(invoice.id, invoice.version)
    : service.creditNote(invoice.id);
}

export function resolveUnpaidRequest(service: InvoiceService, invoice: Invoice): Observable<Invoice> {
  return invoice.version !== undefined
    ? service.setPaid(invoice.id, null, undefined, invoice.version)
    : service.setPaid(invoice.id, null);
}

export function resolvePaidRequest(
  service: InvoiceService,
  invoice: Invoice,
  result: string | InvoicePaymentDialogResult
): Observable<Invoice> {
  if (typeof result === 'string') {
    return invoice.version !== undefined
      ? service.setPaid(invoice.id, result, undefined, invoice.version)
      : service.setPaid(invoice.id, result);
  }
  if (result.amount !== null && result.amount !== undefined) {
    return invoice.version !== undefined
      ? service.setPaid(invoice.id, result.date, result.amount, invoice.version)
      : service.setPaid(invoice.id, result.date, result.amount);
  }
  return invoice.version !== undefined
    ? service.setPaid(invoice.id, result.date, undefined, invoice.version)
    : service.setPaid(invoice.id, result.date);
}

export function formatInvoiceDownloadName(invoice: Invoice, word: boolean, blob: Blob): string {
  return `${invoiceFileName(invoice)}-${invoice.number ?? 'draft-' + invoice.id}.${word ? copyExtension(blob) : 'pdf'}`;
}

export function formatInvoiceExportName(
  format: AccountingExportFormat,
  year: number,
  english: boolean,
  siret?: string | null
): string {
  const siren = (siret?.replace(/\D/g, '') ?? '').slice(0, 9);
  return format === 'FEC' ? `${siren}FEC${year}1231.txt` : `${english ? 'invoices' : 'factures'}-${year}.csv`;
}

export function summarizeInvoiceExpenses(expenses: Expense[]): {
  expenseYears: number[];
  rebillableExpenses: Expense[];
} {
  return {
    expenseYears: [...new Set(expenses.map(e => Number((e.spentOn ?? '').slice(0, 4))).filter(y => y > 0))],
    rebillableExpenses: expenses.filter(e => e.rebillable && !e.invoiceId)
  };
}

export function mergeUpdatedInvoice(invoices: Invoice[], updated: Invoice): Invoice[] {
  const known = invoices.some(item => item.id === updated.id);
  return known ? invoices.map(item => item.id === updated.id ? updated : item) : [updated, ...invoices];
}

export function mergePaidInvoices(invoices: Invoice[], paid: Invoice[]): Invoice[] {
  const byId = new Map(paid.map(invoice => [invoice.id, invoice]));
  return invoices.map(item => byId.get(item.id) ?? item);
}

export function openInvoiceDraftDialog(dialog: MatDialog, data: InvoiceDraftDialogData): Observable<InvoiceDraft | undefined> {
  return dialog.open(InvoiceDraftDialogComponent, { data, width: '760px', maxWidth: '95vw', autoFocus: false }).afterClosed();
}

export function openInvoiceReportDialog(dialog: MatDialog, reports: InvoiceableReport[]): Observable<InvoiceableReport | undefined> {
  return dialog.open(InvoiceReportDialogComponent, { data: reports, width: '640px', maxWidth: '95vw', autoFocus: false }).afterClosed();
}

export function openInvoiceDateDialog<R>(dialog: MatDialog, data: InvoiceDateDialogData): Observable<R | undefined> {
  return dialog.open(InvoiceDateDialogComponent, { data, width: '420px', maxWidth: '95vw' }).afterClosed();
}

export function openInvoiceBankDialog(dialog: MatDialog, invoices: Invoice[]): Observable<Invoice[] | undefined> {
  const data: InvoiceBankDialogData = {
    openInvoices: invoices.filter(inv => inv.status === 'ISSUED' && inv.kind !== 'CREDIT_NOTE' && !!inv.number)
  };
  return dialog.open(InvoiceBankDialogComponent, { data, width: '680px', maxWidth: '95vw', autoFocus: false }).afterClosed();
}

export function openInvoiceReminderDialog(
  dialog: MatDialog,
  invoice: Invoice,
  translate: TranslateService,
  invoiceService: InvoiceService
): Observable<unknown> {
  return dialog.open<ClientEmailDialogComponent, ClientEmailDialogData, unknown>(ClientEmailDialogComponent, {
    data: paymentReminder(invoice, translate, invoiceService),
    width: '640px',
    maxWidth: '95vw',
    autoFocus: 'first-tabbable'
  }).afterClosed();
}

export function openInvoiceEmailDialog(
  dialog: MatDialog,
  invoice: Invoice,
  translate: TranslateService,
  invoiceService: InvoiceService
): void {
  dialog.open<ClientEmailDialogComponent, ClientEmailDialogData, unknown>(ClientEmailDialogComponent, {
    data: buildInvoiceEmailData(invoice, translate, invoiceService),
    width: '640px',
    maxWidth: '95vw',
    autoFocus: 'first-tabbable'
  });
}
