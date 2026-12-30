import { TranslateService } from '@ngx-translate/core';
import { Invoice, InvoiceDraft } from '../../models';
import { InvoiceService } from '../../services/invoice/invoice.service';
import { ClientEmailDialogData } from '../../shared/components/client-email-dialog/client-email-dialog.component';

export type InvoiceFilter = 'ALL' | 'DRAFT' | 'ISSUED' | 'OVERDUE' | 'PAID' | 'CREDITED' | 'CREDIT_NOTE';

/** An invoice's total in euros: its own in euros, or at its rate (the total itself while it has none). */
export function invoiceEuros(invoice: Invoice): number {
  return invoice.totalInEuros ?? invoice.total;
}

export function isForeignInvoice(invoice: Invoice): boolean {
  return (invoice.currency ?? 'EUR') !== 'EUR';
}

/** What the owed invoices total in euros, less their issued credit notes and partial payments. */
export function computeInvoicesDue(allInvoices: readonly Invoice[], owed: readonly Invoice[]): number {
  const owedIds = new Set(owed.map(invoice => invoice.id));
  const credited = allInvoices
    .filter(note => note.kind === 'CREDIT_NOTE' && note.status === 'ISSUED' && owedIds.has(note.creditedInvoiceId!))
    .reduce((sum, note) => sum + invoiceEuros(note), 0);
  const partialPaid = owed.reduce((sum, invoice) => {
    if (!invoice.paidAmount) {
      return sum;
    }
    const rate = isForeignInvoice(invoice) && invoice.exchangeRate ? invoice.exchangeRate : 1;
    return sum + invoice.paidAmount * rate;
  }, 0);
  return Math.max(0, owed.reduce((sum, invoice) => sum + invoiceEuros(invoice), 0) - credited - partialPaid);
}

/** Distinct client names, filterable years, and FEC/CSV export years across invoices and expenses. */
export function collectInvoiceFacets(
  all: readonly Invoice[],
  expenseYears: readonly number[]
): { clientNames: string[]; filterYears: number[]; exportYears: number[] } {
  const clientNames = [...new Set(all.map(invoice => invoice.clientName).filter((name): name is string => !!name))]
    .sort((a, b) => a.localeCompare(b));
  const filterYears = [...new Set(all
    .map(invoice => Number((invoice.issueDate ?? invoice.periodStart ?? invoice.createdAt ?? '').slice(0, 4)))
    .filter(year => year > 0))].sort((a, b) => b - a);
  const years = new Set<number>(expenseYears);
  for (const invoice of all) {
    if (invoice.number && invoice.issueDate) {
      const issueYear = Number(invoice.issueDate.slice(0, 4));
      if (issueYear > 0) {
        years.add(issueYear);
      }
    }
    if (invoice.number && invoice.paidOn) {
      const paidYear = Number(invoice.paidOn.slice(0, 4));
      if (paidYear > 0) {
        years.add(paidYear);
      }
    }
  }
  return { clientNames, filterYears, exportYears: [...years].sort((a, b) => b - a) };
}

/** Filters invoices by status tab, year, client name, and free-text query. */
export function filterInvoices(
  invoices: readonly Invoice[],
  filter: InvoiceFilter,
  query: string,
  selectedYear: number | '',
  selectedClient: string
): Invoice[] {
  const q = query.trim().toLowerCase();
  return invoices.filter(invoice => {
    const statusOk = filter === 'ALL'
      || (filter === 'CREDIT_NOTE' ? invoice.kind === 'CREDIT_NOTE'
        : filter === 'OVERDUE' ? invoice.overdue
          : filter === 'ISSUED' ? invoice.status === 'ISSUED' && invoice.kind !== 'CREDIT_NOTE' && !invoice.overdue
            : invoice.status === filter);
    if (!statusOk) {
      return false;
    }
    if (selectedYear !== '' && Number((invoice.issueDate ?? invoice.periodStart ?? invoice.createdAt ?? '').slice(0, 4)) !== selectedYear) {
      return false;
    }
    if (selectedClient && invoice.clientName !== selectedClient) {
      return false;
    }
    if (!q) {
      return true;
    }
    return [invoice.number, invoice.clientName, invoice.projectRole, invoice.notes, invoice.quoteNumber, invoice.creditedNumber]
      .filter(Boolean).join(' ').toLowerCase().includes(q);
  });
}

/** Localized download filename prefix for an invoice, deposit invoice, or credit note. */
export function invoiceFileName(invoice: Invoice): string {
  const english = invoice.language === 'EN';
  if (invoice.kind === 'CREDIT_NOTE') {
    return english ? 'credit-note' : 'avoir';
  }
  if (invoice.kind === 'DEPOSIT') {
    return english ? 'deposit-invoice' : 'facture-acompte';
  }
  return english ? 'invoice' : 'facture';
}

/** Shifts a YYYY-MM-DD period by one calendar month, returning full month bounds. */
export function shiftPeriodOneMonth(start?: string | null, end?: string | null): { start: string | null; end: string | null } {
  if (!start || !end) {
    return { start: null, end: null };
  }
  const [sy, sm] = start.split('-').map(Number);
  const [ey, em] = end.split('-').map(Number);
  if (!sy || !sm || !ey || !em) {
    return { start: null, end: null };
  }
  const nextStart = new Date(Date.UTC(sy, sm, 1));
  const nextEnd = new Date(Date.UTC(ey, em + 1, 0));
  return {
    start: nextStart.toISOString().slice(0, 10),
    end: nextEnd.toISOString().slice(0, 10)
  };
}

/** Builds a new invoice draft from an existing invoice (+1 month period shift, stripping quote deposit deductions). */
export function duplicateInvoiceDraft(invoice: Invoice): InvoiceDraft {
  const shifted = shiftPeriodOneMonth(invoice.periodStart, invoice.periodEnd);
  const mapLine = (line: Invoice['lines'][number]): InvoiceDraft['lines'][number] => ({
    description: line.description,
    quantity: line.quantity,
    unitPrice: line.unitPrice,
    vatRate: line.vatRate,
    ...(line.unitCode ? { unitCode: line.unitCode } : {})
  });
  const lines = invoice.lines.filter(line => !(invoice.quoteId && line.quantity < 0)).map(mapLine);
  return {
    clientId: invoice.clientId,
    projectId: invoice.projectId,
    periodStart: shifted.start,
    periodEnd: shifted.end,
    language: invoice.language,
    currency: invoice.currency,
    exchangeRate: invoice.exchangeRate ?? null,
    vatTreatment: invoice.vatTreatment,
    notes: invoice.notes,
    lines: lines.length ? lines : invoice.lines.map(mapLine)
  };
}

/** Builds prefilled ClientEmailDialogData to send an issued invoice, deposit invoice, or credit note by email. */
export function buildInvoiceEmailData(
  invoice: Invoice,
  translate: TranslateService,
  invoiceService: InvoiceService
): ClientEmailDialogData {
  const number = invoice.number ?? '';
  const en = invoice.language === 'EN';
  const locale = en ? 'en-GB' : 'fr-FR';
  const amount = new Intl.NumberFormat(locale, { style: 'currency', currency: invoice.currency ?? 'EUR' }).format(invoice.total);
  const due = invoice.dueDate ? new Intl.DateTimeFormat(locale, { dateStyle: 'long' }).format(new Date(`${invoice.dueDate}T12:00:00`)) : '';
  const roleSuffix = invoice.projectRole ? ` — ${invoice.projectRole}` : '';
  const isCredit = invoice.kind === 'CREDIT_NOTE';
  const isDeposit = invoice.kind === 'DEPOSIT';
  const titleKey = isCredit ? 'invoices.sendCreditNoteTitle' : isDeposit ? 'invoices.sendDepositTitle' : 'invoices.sendEmailTitle';
  return {
    title: translate.instant(titleKey, { number }),
    clientId: invoice.clientId,
    projectId: invoice.projectId ?? null,
    language: en ? 'EN' : 'FR',
    prefer: /compt|factur|billing|finance|admin/i,
    attachmentHintKey: 'invoices.pdfAttachedHint',
    deliver: (contactId, { subject, body }) => invoiceService.sendByEmail(invoice.id, { contactId, subject, body, copy: true }),
    write: (firstName, signature): { subject: string; body: string } => {
      const greeting = en ? `Hello${firstName ? ' ' + firstName : ''},` : `Bonjour${firstName ? ' ' + firstName : ''},`;
      const duePart = !isCredit && due ? (en ? ` (due on ${due})` : ` (échéance le ${due})`) : '';
      const subject = isCredit
        ? (en ? `Credit note ${number}${roleSuffix}` : `Avoir ${number}${roleSuffix}`)
        : isDeposit
          ? (en ? `Deposit invoice ${number}${roleSuffix}` : `Facture d'acompte ${number}${roleSuffix}`)
          : (en ? `Invoice ${number}${roleSuffix}` : `Facture ${number}${roleSuffix}`);
      const labelEn = isCredit ? `credit note ${number}` : isDeposit ? `deposit invoice ${number}` : `invoice ${number}`;
      const labelFr = isCredit ? `l'avoir ${number}` : isDeposit ? `la facture d'acompte ${number}` : `la facture ${number}`;
      const body = en
        ? `${greeting}\n\nPlease find attached ${labelEn} for ${amount}${duePart}.\n\nPlease do not hesitate to reach out if you have any questions.\n\nKind regards,\n${signature}`.trimEnd()
        : `${greeting}\n\nVeuillez trouver ci-joint ${labelFr} d'un montant de ${amount}${duePart}.\n\nN'hésitez pas à revenir vers moi pour toute question.\n\nBien cordialement,\n${signature}`.trimEnd();
      return { subject, body };
    }
  };
}
