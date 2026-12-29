import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { Expense, ForwardedExpenseDraft, ForwardingAddress, RecurringExpense, RecurringExpenseWrite } from '../../models';

@Injectable({ providedIn: 'root' })
export class RecurringExpenseService {
  private readonly http = inject(HttpClient);
  private readonly api = `${environment.apiUrl}/expenses`;

  private static silent(): HttpContext {
    return new HttpContext().set(SILENT_HTTP_ERRORS, true);
  }

  listRecurring(): Observable<RecurringExpense[]> {
    return this.http.get<RecurringExpense[]>(`${this.api}/recurring`, { context: RecurringExpenseService.silent() });
  }

  createRecurring(payload: RecurringExpenseWrite): Observable<RecurringExpense> {
    return this.http.post<RecurringExpense>(`${this.api}/recurring`, payload);
  }

  updateRecurring(id: number, payload: RecurringExpenseWrite): Observable<RecurringExpense> {
    return this.http.put<RecurringExpense>(`${this.api}/recurring/${id}`, payload);
  }

  deleteRecurring(id: number): Observable<void> {
    return this.http.delete<void>(`${this.api}/recurring/${id}`);
  }

  confirmRecurring(id: number, month?: string): Observable<Expense> {
    return this.http.post<Expense>(`${this.api}/recurring/${id}/confirm`, month ? { month } : {});
  }

  forwardingAddress(): Observable<ForwardingAddress> {
    return this.http.get<ForwardingAddress>(`${this.api}/forwarding-address`, { context: RecurringExpenseService.silent() });
  }

  rotateForwardingAddress(): Observable<ForwardingAddress> {
    return this.http.post<ForwardingAddress>(`${this.api}/forwarding-address/rotate`, {});
  }

  listForwarded(): Observable<ForwardedExpenseDraft[]> {
    return this.http.get<ForwardedExpenseDraft[]>(`${this.api}/forwarded`, { context: RecurringExpenseService.silent() });
  }

  confirmForwarded(id: number, amountTtc?: number): Observable<Expense> {
    return this.http.post<Expense>(`${this.api}/forwarded/${id}/confirm`, amountTtc ? { amountTtc } : {});
  }

  dismissForwarded(id: number): Observable<void> {
    return this.http.post<void>(`${this.api}/forwarded/${id}/dismiss`, {});
  }
}
