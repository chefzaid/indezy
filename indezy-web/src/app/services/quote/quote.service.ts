import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { Invoice, Quote, QuoteDraft } from '../../models';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';

/**
 * The workspace's quotes: drafts, sending, the client's answer, the invoice and the PDF. The quotes page says itself what
 * failed (a refusal's reason, the download, the deletion): no request is reported by the error interceptor too.
 */
@Injectable({
  providedIn: 'root'
})
export class QuoteService {
  private readonly http = inject(HttpClient);
  private readonly API_URL = `${environment.apiUrl}/quotes`;

  list(): Observable<Quote[]> {
    return this.http.get<Quote[]>(this.API_URL, { context: silent() });
  }

  create(draft: QuoteDraft): Observable<Quote> {
    return this.http.post<Quote>(this.API_URL, draft, { context: silent() });
  }

  update(id: number, draft: QuoteDraft): Observable<Quote> {
    return this.http.put<Quote>(`${this.API_URL}/${id}`, draft, { context: silent() });
  }

  delete(id: number, version?: number): Observable<void> {
    const options = version !== undefined
      ? { params: { version: String(version) }, context: silent() }
      : { context: silent() };
    return this.http.delete<void>(`${this.API_URL}/${id}`, options);
  }

  send(id: number, issueDate: string | null, version?: number): Observable<Quote> {
    const body = version !== undefined ? { issueDate, version } : { issueDate };
    return this.http.post<Quote>(`${this.API_URL}/${id}/send`, body, { context: silent() });
  }

  decide(id: number, accepted: boolean, version?: number): Observable<Quote> {
    const body = version !== undefined ? { accepted, version } : { accepted };
    return this.http.put<Quote>(`${this.API_URL}/${id}/decision`, body, { context: silent() });
  }

  /** Extends a sent or expired quote's validity from today. */
  extend(id: number, validityDays?: number, version?: number): Observable<Quote> {
    let params = new HttpParams();
    if (validityDays) {
      params = params.set('validityDays', validityDays);
    }
    if (version !== undefined) {
      params = params.set('version', version);
    }
    return this.http.post<Quote>(`${this.API_URL}/${id}/extend`, null, { context: silent(), params });
  }

  /** The draft deposit invoice of an accepted quote that asks one. */
  deposit(id: number, version?: number): Observable<Invoice> {
    const options = version !== undefined ? { context: silent(), params: { version: String(version) } } : { context: silent() };
    return this.http.post<Invoice>(`${this.API_URL}/${id}/deposit`, null, options);
  }

  /** A draft invoice of an accepted quote, less its issued deposit. */
  invoice(id: number, version?: number): Observable<Invoice> {
    const options = version !== undefined ? { context: silent(), params: { version: String(version) } } : { context: silent() };
    return this.http.post<Invoice>(`${this.API_URL}/${id}/invoice`, null, options);
  }

  downloadPdf(id: number): Observable<Blob> {
    return this.http.get(`${this.API_URL}/${id}/pdf`, { responseType: 'blob', context: silent() });
  }

  /** A Word copy laid out like the PDF, to read or archive. */
  downloadDocx(id: number): Observable<Blob> {
    return this.http.get(`${this.API_URL}/${id}/docx`, { responseType: 'blob', context: silent() });
  }

  /** Sends a finalized quote by email with its PDF (and attached terms) automatically attached. */
  sendByEmail(id: number, request: { contactId: number; subject: string; body: string; copy?: boolean }): Observable<unknown> {
    return this.http.post(`${this.API_URL}/${id}/email`, request);
  }
}

function silent(): HttpContext {
  return new HttpContext().set(SILENT_HTTP_ERRORS, true);
}
