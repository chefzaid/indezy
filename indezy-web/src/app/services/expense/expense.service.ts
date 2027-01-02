import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { Expense, ExpenseDraft, ExpenseReceipt, ExpenseReceiptReading, ExpenseSummary } from '../../models';

/** The workspace's business expenses and what they change in its net income. */
@Injectable({
  providedIn: 'root'
})
export class ExpenseService {
  private readonly http = inject(HttpClient);
  private readonly API_URL = `${environment.apiUrl}/expenses`;

  list(year?: number, silent = false): Observable<Expense[]> {
    return this.http.get<Expense[]>(this.API_URL, {
      ...(year !== undefined ? { params: { year } } : {}),
      ...(silent ? { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) } : {})
    });
  }

  summary(year: number): Observable<ExpenseSummary> {
    return this.http.get<ExpenseSummary>(`${this.API_URL}/summary/${year}`);
  }

  create(draft: ExpenseDraft): Observable<Expense> {
    return this.http.post<Expense>(this.API_URL, draft);
  }

  update(id: number, draft: ExpenseDraft): Observable<Expense> {
    return this.http.put<Expense>(`${this.API_URL}/${id}`, draft);
  }

  /** Keeps a receipt for an expense about to be saved with it; a refusal is told in the dialog, not as a notice. */
  uploadReceipt(file: File): Observable<ExpenseReceipt> {
    const form = new FormData();
    form.append('file', file, file.name);
    return this.http.post<ExpenseReceipt>(`${this.API_URL}/receipts`, form,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** What the AI reads on a receipt just added; without AI, or when it cannot read it, the expense is simply typed. */
  readReceipt(id: number): Observable<ExpenseReceiptReading> {
    return this.http.post<ExpenseReceiptReading>(`${this.API_URL}/receipts/${id}/reading`, null,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** A receipt's content, read with the session's credentials so it can be shown. */
  receiptContent(id: number): Observable<Blob> {
    return this.http.get(`${this.API_URL}/receipts/${id}/content`, { responseType: 'blob' });
  }

  /**
   * A month's expense report as a PDF (1 for January), its receipts appended, one mission's expenses alone when it is
   * named; a failure is told by the page.
   */
  report(year: number, month: number, language: 'FR' | 'EN', projectId?: number): Observable<Blob> {
    const params: Record<string, string | number> = projectId ? { language, projectId } : { language };
    return this.http.get(`${this.API_URL}/report/${year}/${month}`, { params, responseType: 'blob',
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Exports a year's (or single month's) expenses as a spreadsheet-safe CSV register. */
  exportCsv(year: number, month?: number | null, language: 'FR' | 'EN' = 'FR'): Observable<Blob> {
    const params: Record<string, string | number> = month ? { year, month, language } : { year, language };
    return this.http.get(`${this.API_URL}/export/csv`, { params, responseType: 'blob',
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  delete(id: number, version?: number): Observable<void> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.delete<void>(`${this.API_URL}/${id}`, options);
  }
}
