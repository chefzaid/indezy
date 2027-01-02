import { HttpErrorResponse } from '@angular/common/http';
import { Observable } from 'rxjs';
import { BillingIdentity, Expense, Invoice, InvoiceDraft, InvoiceableReport } from '../../models';
import { InvoicesHost } from './invoice-lifecycle-and-exports.helper';
import { InvoiceFilter, collectInvoiceFacets, computeInvoicesDue, filterInvoices } from './invoice-list.util';

export interface InvoicesHostOwner {
  invoices: Invoice[];
  billing: BillingIdentity | null;
  toInvoice: InvoiceableReport[];
  readonly rebillableExpenses: Expense[];
  loading: boolean;
  loadFailed: boolean;
  openingDialog: boolean;
  creatingCreditNote: boolean;
  taxRefreshKey: number;
  write(invoice?: Invoice, draft?: InvoiceDraft): void;
}

export interface InvoicesHostCallbacks {
  markForCheck(): void;
  loadInvoiceable(): void;
  loadExpenseYears(): void;
  reload(): void;
  saveDraft(invoice: Invoice | undefined, draft: InvoiceDraft): void;
  apply(request: Observable<Invoice>, successKey: string, saved?: () => void, failed?: (error: HttpErrorResponse) => void): void;
}

export function buildInvoicesHost(owner: InvoicesHostOwner, callbacks: InvoicesHostCallbacks): InvoicesHost {
  return {
    get invoices(): Invoice[] { return owner.invoices; },
    set invoices(v: Invoice[]) { owner.invoices = v; },
    get billing(): BillingIdentity | null { return owner.billing; },
    set billing(v: BillingIdentity | null) { owner.billing = v; },
    get toInvoice(): InvoiceableReport[] { return owner.toInvoice; },
    set toInvoice(v: InvoiceableReport[]) { owner.toInvoice = v; },
    get rebillableExpenses(): Expense[] { return owner.rebillableExpenses; },
    get loading(): boolean { return owner.loading; },
    set loading(v: boolean) { owner.loading = v; },
    get loadFailed(): boolean { return owner.loadFailed; },
    set loadFailed(v: boolean) { owner.loadFailed = v; },
    get openingDialog(): boolean { return owner.openingDialog; },
    set openingDialog(v: boolean) { owner.openingDialog = v; },
    get creatingCreditNote(): boolean { return owner.creatingCreditNote; },
    set creatingCreditNote(v: boolean) { owner.creatingCreditNote = v; },
    get taxRefreshKey(): number { return owner.taxRefreshKey; },
    set taxRefreshKey(v: number) { owner.taxRefreshKey = v; },
    markForCheck: callbacks.markForCheck,
    loadInvoiceable: callbacks.loadInvoiceable,
    loadExpenseYears: callbacks.loadExpenseYears,
    reload: callbacks.reload,
    write: (inv, draft) => owner.write(inv, draft),
    saveDraft: callbacks.saveDraft,
    apply: callbacks.apply
  };
}

export interface InvoiceViewSlice {
  hasActiveFilters: boolean;
  shown: Invoice[];
  safePageIndex: number;
  pagedShown: Invoice[];
}

export function computeInvoiceViewSlice(
  invoices: Invoice[],
  filter: InvoiceFilter,
  searchQuery: string,
  selectedYear: number | '',
  selectedClient: string,
  pageIndex: number,
  pageSize: number
): InvoiceViewSlice {
  const q = searchQuery.trim().toLowerCase();
  const hasActiveFilters = filter !== 'ALL' || !!q || selectedYear !== '' || !!selectedClient;
  const shown = filterInvoices(invoices, filter, searchQuery, selectedYear, selectedClient);
  const maxPage = Math.max(0, Math.ceil(shown.length / pageSize) - 1);
  const safePageIndex = Math.min(pageIndex, maxPage);
  const pagedShown = shown.slice(safePageIndex * pageSize, (safePageIndex + 1) * pageSize);
  return { hasActiveFilters, shown, safePageIndex, pagedShown };
}

export interface InvoiceMetricsSummary {
  clientNames: string[];
  filterYears: number[];
  exportYears: number[];
  outstanding: number;
  overdue: number;
}

export function computeInvoiceMetricsSummary(all: Invoice[], expenseYears: number[]): InvoiceMetricsSummary {
  const facets = collectInvoiceFacets(all, expenseYears);
  return {
    clientNames: facets.clientNames,
    filterYears: facets.filterYears,
    exportYears: facets.exportYears,
    outstanding: computeInvoicesDue(all, all.filter(invoice => invoice.kind !== 'CREDIT_NOTE' && invoice.status === 'ISSUED')),
    overdue: computeInvoicesDue(all, all.filter(invoice => invoice.overdue))
  };
}
