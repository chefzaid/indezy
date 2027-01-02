import { TranslateService } from '@ngx-translate/core';
import { BillingIdentity, ProjectDto, Quote, QuoteDraft, QuoteStatus } from '../../models';
import { QuoteService } from '../../services/quote/quote.service';
import { ClientEmailDialogData } from '../../shared/components/client-email-dialog/client-email-dialog.component';
import { documentLanguage } from '../../shared/locale/app-locale';
import { copyExtension } from '../../shared/utils/download-file';

export type QuoteListFilter = 'ALL' | QuoteStatus | 'EXPIRED';

export interface QuoteListFacets {
  years: number[];
  clientNames: string[];
  pending: number;
  acceptanceRate: number | null;
}

/** Computes distinct years, client names, pending EUR amount, and acceptance rate across quotes. */
export function computeQuoteFacets(all: Quote[]): QuoteListFacets {
  const years = [...new Set(all
    .map(quote => Number((quote.issueDate ?? quote.createdAt ?? '').slice(0, 4)))
    .filter(y => Number.isFinite(y) && y > 0))].sort((a, b) => b - a);
  const clientNames = [...new Set(all.map(quote => quote.clientName).filter((name): name is string => !!name))]
    .sort((a, b) => a.localeCompare(b));
  const pending = all
    .filter(quote => quote.status === 'SENT' && !quote.expired && (!quote.currency || quote.currency === 'EUR'))
    .reduce((sum, quote) => sum + quote.totalExcludingVat, 0);
  const answered = all.filter(quote => quote.status === 'ACCEPTED' || quote.status === 'REFUSED');
  const acceptanceRate = answered.length === 0 ? null :
    Math.round(100 * answered.filter(quote => quote.status === 'ACCEPTED').length / answered.length);
  return { years, clientNames, pending, acceptanceRate };
}

/** Filters quotes by status, year, client name, and free-text query. */
export function filterQuotes(
  all: Quote[],
  filter: QuoteListFilter,
  searchQuery: string,
  selectedYear: number | '',
  selectedClient: string
): Quote[] {
  const q = searchQuery.trim().toLowerCase();
  return all.filter(quote => {
    const statusOk = filter === 'ALL'
      || (filter === 'EXPIRED' ? quote.expired : filter === 'SENT' ? quote.status === 'SENT' && !quote.expired : quote.status === filter);
    if (!statusOk) {
      return false;
    }
    if (selectedYear !== '' && Number((quote.issueDate ?? quote.createdAt ?? '').slice(0, 4)) !== selectedYear) {
      return false;
    }
    if (selectedClient && quote.clientName !== selectedClient) {
      return false;
    }
    if (!q) {
      return true;
    }
    return [quote.number, quote.clientName, quote.projectRole, quote.notes]
      .filter(Boolean).join(' ').toLowerCase().includes(q);
  });
}

/** Clones an existing quote into a fresh editable draft. */
export function buildDuplicateQuoteDraft(quote: Quote): QuoteDraft {
  return {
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
}

/** Builds a new quote draft prefilled from an opportunity (TJM or forfait). */
export function buildProjectQuoteDraft(
  project: ProjectDto,
  billing: BillingIdentity | null,
  translate: TranslateService
): QuoteDraft | null {
  const clientId = project.middlemanId ?? project.clientId;
  if (!clientId) {
    return null;
  }
  const unitPrice = project.pricingKind === 'FORFAIT'
    ? (project.fixedBudget ?? 0)
    : (project.dailyRate || 0);
  const language = documentLanguage(translate);
  const vatRate = billing?.vatExempt === false ? billing.vatRate ?? 20 : 0;
  return {
    clientId,
    projectId: project.id,
    language,
    validityDays: 30,
    depositPercent: project.pricingKind === 'FORFAIT' ? 30 : null,
    lines: [{ description: project.role, quantity: 1, unitPrice, vatRate }]
  };
}

/** Builds the prefilled email dialog data for sending a finalized quote with its PDF attached. */
export function buildQuoteEmailDialogData(
  quote: Quote,
  translate: TranslateService,
  quoteService: QuoteService
): ClientEmailDialogData {
  const number = quote.number ?? `#${quote.id}`;
  const en = quote.language === 'EN';
  const locale = en ? 'en-GB' : 'fr-FR';
  const amount = new Intl.NumberFormat(locale, { style: 'currency', currency: quote.currency ?? 'EUR' }).format(quote.total);
  const validUntil = quote.validUntil ?
    new Intl.DateTimeFormat(locale, { dateStyle: 'long' }).format(new Date(`${quote.validUntil}T12:00:00`)) : '';
  const roleSuffix = quote.projectRole ? ` — ${quote.projectRole}` : '';
  return {
    title: translate.instant('quotes.sendEmailTitle', { number }),
    clientId: quote.clientId,
    projectId: quote.projectId ?? null,
    language: en ? 'EN' : 'FR',
    attachmentHintKey: 'quotes.pdfAttachedHint',
    deliver: (contactId, { subject, body }) => quoteService.sendByEmail(quote.id, { contactId, subject, body, copy: true }),
    write: (firstName, signature): { subject: string; body: string } => {
      const greeting = en ? `Hello${firstName ? ' ' + firstName : ''},` : `Bonjour${firstName ? ' ' + firstName : ''},`;
      const validPart = validUntil ? (en ? ` (valid until ${validUntil})` : ` (valable jusqu'au ${validUntil})`) : '';
      const subject = en ? `Quote ${number}${roleSuffix}` : `Devis ${number}${roleSuffix}`;
      const body = en
        ? `${greeting}\n\nPlease find attached quote ${number} for ${amount}${validPart}.\n\nPlease do not hesitate to reach out if you have any questions.\n\nKind regards,\n${signature}`.trimEnd()
        : `${greeting}\n\nVeuillez trouver ci-joint le devis ${number} d'un montant de ${amount}${validPart}.\n\nN'hésitez pas à revenir vers moi pour toute question.\n\nBien cordialement,\n${signature}`.trimEnd();
      return { subject, body };
    }
  };
}

/** Formats the download filename for a quote PDF or Word document. */
export function formatQuoteDownloadName(quote: Quote, word: boolean, blob: Blob): string {
  const english = quote.language === 'EN';
  const num = quote.number ?? (english ? 'draft-' : 'brouillon-') + quote.id;
  return `${english ? 'quote' : 'devis'}-${num}.${word ? copyExtension(blob) : 'pdf'}`;
}
