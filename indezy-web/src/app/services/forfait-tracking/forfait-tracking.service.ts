import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { MilestoneSummary, MilestoneWrite, ProjectMilestone, ProjectTimeEntry, TimeTrackingSummary } from '../../models';

@Injectable({ providedIn: 'root' })
export class ForfaitTrackingService {
  private readonly http = inject(HttpClient);
  private readonly api = environment.apiUrl;

  private static silent(): HttpContext {
    return new HttpContext().set(SILENT_HTTP_ERRORS, true);
  }

  listMilestones(projectId: number): Observable<MilestoneSummary> {
    return this.http.get<MilestoneSummary>(`${this.api}/projects/${projectId}/milestones`, { context: ForfaitTrackingService.silent() });
  }

  createMilestone(projectId: number, payload: MilestoneWrite): Observable<ProjectMilestone> {
    return this.http.post<ProjectMilestone>(`${this.api}/projects/${projectId}/milestones`, payload);
  }

  deleteMilestone(projectId: number, milestoneId: number): Observable<void> {
    return this.http.delete<void>(`${this.api}/projects/${projectId}/milestones/${milestoneId}`);
  }

  draftInvoice(projectId: number, milestoneId: number, version?: number): Observable<{ milestone: ProjectMilestone; invoice: { id: number } }> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<{ milestone: ProjectMilestone; invoice: { id: number } }>(
      `${this.api}/projects/${projectId}/milestones/${milestoneId}/invoice`, {}, options);
  }

  listTimeEntries(projectId: number): Observable<TimeTrackingSummary> {
    return this.http.get<TimeTrackingSummary>(`${this.api}/projects/${projectId}/time-entries`, { context: ForfaitTrackingService.silent() });
  }

  addTimeEntry(projectId: number, workedOn: string, days: number, note?: string): Observable<ProjectTimeEntry> {
    return this.http.post<ProjectTimeEntry>(`${this.api}/projects/${projectId}/time-entries`, { workedOn, days, note: note || null });
  }

  deleteTimeEntry(projectId: number, entryId: number): Observable<void> {
    return this.http.delete<void>(`${this.api}/projects/${projectId}/time-entries/${entryId}`);
  }
}
