import { Injectable } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { BankMatch, ContributionEstimate, DesSummary, ExchangeRateQuote, InvoiceCurrency, TaxDeadline, Invoice, InvoiceDraft, InvoiceableReport, PaymentDelay, RevenueCeilings } from '../../models';

/** An accountant's export: the FEC journal entries, or the register of invoices and credit notes as CSV. */
export type AccountingExportFormat = 'FEC' | 'REGISTER';

/** The workspace's invoices: drafts, issuing, payment and PDF. */
@Injectable({
  providedIn: 'root'
})
export class InvoiceService {
  private readonly API_URL = `${environment.apiUrl}/invoices`;

  constructor(private readonly http: HttpClient) {}

  list(freelanceId: number): Observable<Invoice[]> {
    return this.http.get<Invoice[]>(`${this.API_URL}/by-freelance/${freelanceId}`);
  }

  /** Records that the client was reminded of an overdue invoice today. */
  reminded(id: number, version?: number): Observable<Invoice> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<Invoice>(`${this.API_URL}/${id}/reminded`, null, options);
  }

  /** One of the workspace's invoices. */
  get(id: number): Observable<Invoice> {
    return this.http.get<Invoice>(`${this.API_URL}/${id}`);
  }

  create(draft: InvoiceDraft): Observable<Invoice> {
    return this.http.post<Invoice>(this.API_URL, draft);
  }

  /**
   * How each client pays: its paid invoices, average days to payment and past the due date; read beside a client or an
   * opportunity, a failure leaving the line empty, untold.
   */
  paymentDelays(): Observable<PaymentDelay[]> {
    return this.http.get<PaymentDelay[]>(`${this.API_URL}/payment-delays`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** The year's revenue received against the micro-entreprise ceiling and the VAT franchise thresholds. */
  ceilings(year?: number): Observable<RevenueCeilings> {
    return this.http.get<RevenueCeilings>(`${this.API_URL}/ceilings`, {
      ...(year !== undefined ? { params: { year } } : {}),
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
    });
  }

  /** The year's URSSAF contributions on the revenue received, with each declaration's deadline for a micro-entreprise. */
  contributions(year?: number): Observable<ContributionEstimate> {
    return this.http.get<ContributionEstimate>(`${this.API_URL}/contributions`, {
      ...(year !== undefined ? { params: { year } } : {}),
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
    });
  }

  /** The CFE and VAT deadlines of the next twelve months, the VAT estimated from the payments received. */
  taxCalendar(): Observable<TaxDeadline[]> {
    return this.http.get<TaxDeadline[]>(`${this.API_URL}/tax-calendar`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Fetches the daily ECB reference rate (1 foreign currency unit in EUR). */
  exchangeRate(currency: InvoiceCurrency, date?: string): Observable<ExchangeRateQuote> {
    return this.http.get<ExchangeRateQuote>(`${this.API_URL}/exchange-rate`, {
      params: date ? { currency, date } : { currency },
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
    });
  }

  /** Monthly Déclaration Européenne de Services (DES) summary for EU reverse-charge invoices. */
  desSummary(year: number, month: number): Observable<DesSummary> {
    return this.http.get<DesSummary>(`${this.API_URL}/des/${year}/${month}`, {
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
    });
  }

  /** The months of activity reports with days worked, not rejected and not invoiced yet, latest first; silent read again in the background. */
  invoiceableReports(silent = false): Observable<InvoiceableReport[]> {
    return this.http.get<InvoiceableReport[]>(`${this.API_URL}/invoiceable-reports`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  fromReport(projectId: number, year: number, month: number): Observable<Invoice> {
    return this.http.post<Invoice>(`${this.API_URL}/from-report`, { projectId, year, month });
  }

  creditNote(invoiceId: number, version?: number): Observable<Invoice> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<Invoice>(`${this.API_URL}/${invoiceId}/credit-note`, null, options);
  }

  update(id: number, draft: InvoiceDraft): Observable<Invoice> {
    return this.http.put<Invoice>(`${this.API_URL}/${id}`, draft);
  }

  delete(id: number, version?: number): Observable<void> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.delete<void>(`${this.API_URL}/${id}`, options);
  }

  issue(id: number, issueDate: string | null, version?: number): Observable<Invoice> {
    const body = version !== undefined ? { issueDate, version } : { issueDate };
    return this.http.post<Invoice>(`${this.API_URL}/${id}/issue`, body);
  }

  /** Matches a bank statement's credits (its CSV export) with the invoices awaiting payment; nothing is recorded. */
  reconcile(content: string): Observable<BankMatch[]> {
    return this.http.post<BankMatch[]>(`${this.API_URL}/reconciliation`, { content });
  }

  setPaid(id: number, paidOn: string | null, amount?: number | null, version?: number): Observable<Invoice> {
    const body: Record<string, unknown> = amount !== null && amount !== undefined ? { paidOn, amount } : { paidOn };
    if (version !== undefined) {
      body['version'] = version;
    }
    return this.http.put<Invoice>(`${this.API_URL}/${id}/payment`, body);
  }

  /** A year of issued invoices for the accountant; the register's headings and numbers follow the language. */
  exportYear(year: number, format: AccountingExportFormat, language: 'FR' | 'EN'): Observable<Blob> {
    return this.http.get(`${this.API_URL}/export/${year}`, { params: { format, language }, responseType: 'blob' });
  }

  downloadPdf(id: number): Observable<Blob> {
    return this.http.get(`${this.API_URL}/${id}/pdf`, { responseType: 'blob' });
  }

  /** A Word copy laid out like the PDF, to read or archive. */
  downloadDocx(id: number): Observable<Blob> {
    return this.http.get(`${this.API_URL}/${id}/docx`, { responseType: 'blob' });
  }

  /** Sends an issued invoice (or credit note) by email with its Factur-X PDF attached. */
  sendByEmail(id: number, request: { contactId: number; subject: string; body: string; copy?: boolean }): Observable<unknown> {
    return this.http.post(`${this.API_URL}/${id}/email`, request);
  }
}
