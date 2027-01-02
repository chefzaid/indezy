import { Injectable } from '@angular/core';
import { HttpClient, HttpContext, HttpHeaders } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import {
  ActivityReport,
  ActivityReportDecision,
  ActivityReportLink,
  ActivityReportUpdate,
  PublicActivityReport
} from '../../models/activity-report.models';

/** Header carrying a validation link's token, so the token never appears in a URL the server logs. */
export const REPORT_TOKEN_HEADER = 'X-Report-Token';

/** Activity reports of a mission, and their public validation through a link. */
@Injectable({
  providedIn: 'root'
})
export class ActivityReportService {
  private readonly API_URL = environment.apiUrl;

  constructor(private readonly http: HttpClient) {}

  /** Saved reports of the mission, latest month first; the card leaves the list empty when it cannot be read. */
  getReports(projectId: number): Observable<ActivityReport[]> {
    return this.http.get<ActivityReport[]>(this.reportsUrl(projectId), { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** The month's report, or an empty draft with its calendar when nothing was saved yet. */
  getReport(projectId: number, year: number, month: number): Observable<ActivityReport> {
    return this.http.get<ActivityReport>(this.monthUrl(projectId, year, month));
  }

  save(projectId: number, year: number, month: number, update: ActivityReportUpdate): Observable<ActivityReport> {
    return this.http.put<ActivityReport>(this.monthUrl(projectId, year, month), update);
  }

  /** Locks the report and answers its validation link token, shown once. One or two contacts given become the mission's validators. */
  submit(projectId: number, year: number, month: number, validatorContactId?: number,
         secondaryValidatorContactId?: number, version?: number): Observable<ActivityReportLink> {
    const bodyObj: Record<string, number> = {};
    if (validatorContactId) {
      bodyObj['validatorContactId'] = validatorContactId;
      if (secondaryValidatorContactId) {
        bodyObj['secondaryValidatorContactId'] = secondaryValidatorContactId;
      }
    }
    if (version !== undefined) {
      bodyObj['version'] = version;
    }
    const body = Object.keys(bodyObj).length > 0 ? bodyObj : null;
    return this.http.post<ActivityReportLink>(`${this.monthUrl(projectId, year, month)}/submit`, body);
  }

  /** Chooses or changes who validates the mission's reports (1 or 2 designated contacts); the month as it now reads. */
  setValidator(projectId: number, year: number, month: number, contactId: number | null, secondaryContactId?: number | null,
               version?: number): Observable<ActivityReport> {
    const base = secondaryContactId !== undefined ? { contactId, secondaryContactId } : { contactId };
    const body = version !== undefined ? { ...base, version } : base;
    return this.http.put<ActivityReport>(`${this.monthUrl(projectId, year, month)}/validator`, body);
  }

  /** Replaces the link of a submitted report; the previous one stops working. */
  renewLink(projectId: number, year: number, month: number, version?: number): Observable<ActivityReportLink> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<ActivityReportLink>(`${this.monthUrl(projectId, year, month)}/link`, null, options);
  }

  /** Back to draft: revokes the link and clears any approval or rejection. */
  reopen(projectId: number, year: number, month: number, version?: number): Observable<ActivityReport> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<ActivityReport>(`${this.monthUrl(projectId, year, month)}/reopen`, null, options);
  }

  downloadPdf(projectId: number, year: number, month: number, includeMissionLog = false): Observable<Blob> {
    const query = includeMissionLog ? '?includeMissionLog=true' : '';
    return this.http.get(`${this.monthUrl(projectId, year, month)}/pdf${query}`, { responseType: 'blob' });
  }

  /** The report a validation link opens; the page tells a failure itself. */
  getPublicReport(token: string): Observable<PublicActivityReport> {
    return this.http.get<PublicActivityReport>(`${this.API_URL}/public/activity-reports`,
      { headers: tokenHeaders(token), context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  downloadPublicPdf(token: string): Observable<Blob> {
    return this.http.get(`${this.API_URL}/public/activity-reports/pdf`, { headers: tokenHeaders(token), responseType: 'blob' });
  }

  decide(token: string, decision: ActivityReportDecision): Observable<PublicActivityReport> {
    return this.http.post<PublicActivityReport>(`${this.API_URL}/public/activity-reports/decision`, decision,
      { headers: tokenHeaders(token) });
  }

  private reportsUrl(projectId: number): string {
    return `${this.API_URL}/projects/${projectId}/activity-reports`;
  }

  private monthUrl(projectId: number, year: number, month: number): string {
    return `${this.reportsUrl(projectId)}/${year}/${month}`;
  }
}

function tokenHeaders(token: string): HttpHeaders {
  return new HttpHeaders({ [REPORT_TOKEN_HEADER]: token });
}
