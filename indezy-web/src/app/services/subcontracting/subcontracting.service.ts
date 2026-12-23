import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ProjectSubcontractor, SubcontractingSummary, SubcontractorEntry } from '../../models';

@Injectable({ providedIn: 'root' })
export class SubcontractingService {
  private readonly http = inject(HttpClient);
  private readonly api = environment.apiUrl;

  private static silent(): HttpContext {
    return new HttpContext().set(SILENT_HTTP_ERRORS, true);
  }

  summary(projectId: number): Observable<SubcontractingSummary> {
    return this.http.get<SubcontractingSummary>(`${this.api}/projects/${projectId}/subcontractors`, { context: SubcontractingService.silent() });
  }

  create(projectId: number, payload: { partnerName: string; dailyCostHt?: number | null; role?: string | null }): Observable<ProjectSubcontractor> {
    return this.http.post<ProjectSubcontractor>(`${this.api}/projects/${projectId}/subcontractors`, payload);
  }

  delete(projectId: number, subId: number): Observable<void> {
    return this.http.delete<void>(`${this.api}/projects/${projectId}/subcontractors/${subId}`);
  }

  addEntry(projectId: number, subId: number, payload: {
    month: string; days?: number | null; costHt?: number | null; supplierInvoiceRef?: string | null; linkToExpense?: boolean;
  }): Observable<SubcontractorEntry> {
    return this.http.post<SubcontractorEntry>(`${this.api}/projects/${projectId}/subcontractors/${subId}/entries`, payload);
  }

  deleteEntry(projectId: number, subId: number, entryId: number): Observable<void> {
    return this.http.delete<void>(`${this.api}/projects/${projectId}/subcontractors/${subId}/entries/${entryId}`);
  }
}
