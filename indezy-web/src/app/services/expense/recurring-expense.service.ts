import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { Expense, ForwardedExpenseDraft, ForwardingAddress, RecurringExpense, RecurringExpenseWrite } from '../../models';
import { UserManagementService } from '../user-management/user-management.service';

@Injectable({ providedIn: 'root' })
export class RecurringExpenseService {
  private readonly http = inject(HttpClient);
  private readonly userManagement = inject(UserManagementService, { optional: true });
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

  confirmRecurring(id: number, month?: string, version?: number): Observable<Expense> {
    const body = { ...(month ? { month } : {}), ...(version !== undefined ? { version } : {}) };
    return this.http.post<Expense>(`${this.api}/recurring/${id}/confirm`, body);
  }

  forwardingAddress(): Observable<ForwardingAddress> {
    return this.http.get<ForwardingAddress>(`${this.api}/forwarding-address`, { context: RecurringExpenseService.silent() })
      .pipe(tap(() => this.userManagement?.syncUserVersion(null)));
  }

  rotateForwardingAddress(version?: number): Observable<ForwardingAddress> {
    const resolved = this.userManagement?.resolveUserVersion ? this.userManagement.resolveUserVersion(version) : version;
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.post<ForwardingAddress>(`${this.api}/forwarding-address/rotate`, {}, options)
      .pipe(tap({
        next: () => this.userManagement?.syncUserVersion(null),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.userManagement?.syncUserVersion(null); } }
      }));
  }

  listForwarded(): Observable<ForwardedExpenseDraft[]> {
    return this.http.get<ForwardedExpenseDraft[]>(`${this.api}/forwarded`, { context: RecurringExpenseService.silent() });
  }

  confirmForwarded(id: number, amountTtc?: number, version?: number): Observable<Expense> {
    const body = { ...(amountTtc ? { amountTtc } : {}), ...(version !== undefined ? { version } : {}) };
    return this.http.post<Expense>(`${this.api}/forwarded/${id}/confirm`, body);
  }

  dismissForwarded(id: number, version?: number): Observable<void> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<void>(`${this.api}/forwarded/${id}/dismiss`, {}, options);
  }
}
