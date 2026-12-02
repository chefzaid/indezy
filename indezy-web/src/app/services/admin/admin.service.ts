import { Injectable } from '@angular/core';
import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { HelpFeedbackTotals, AdminAccount, AdminAccountPage, AdminOverview, FeatureFlag, FeatureState, ModerationQueue, ReportOutcome, ReportsDashboard } from '../../models';

/** The admin console's calls, answered only to the administrators the deployment names. */
@Injectable({
  providedIn: 'root'
})
export class AdminService {
  private readonly API_URL = `${environment.apiUrl}/admin`;

  constructor(private readonly http: HttpClient) {}

  overview(): Observable<AdminOverview> {
    return this.http.get<AdminOverview>(`${this.API_URL}/overview`);
  }

  accounts(query: string, page: number): Observable<AdminAccountPage> {
    return this.http.get<AdminAccountPage>(`${this.API_URL}/accounts`, { params: new HttpParams().set('query', query).set('page', page) });
  }

  setDisabled(id: number, disabled: boolean): Observable<AdminAccount> {
    return this.http.post<AdminAccount>(`${this.API_URL}/accounts/${id}/${disabled ? 'disable' : 'enable'}`, null);
  }

  /** How the help articles' readers answered Was this helpful? in the last 90 days, the most answered first. */
  helpFeedback(): Observable<HelpFeedbackTotals[]> {
    // Read beside the page's own content by callers that handle a failure themselves.
    return this.http.get<HelpFeedbackTotals[]>(`${this.API_URL}/help-feedback`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  features(): Observable<FeatureState[]> {
    return this.http.get<FeatureState[]>(`${this.API_URL}/features`);
  }

  setFeature(flag: FeatureFlag, enabled: boolean): Observable<FeatureState[]> {
    return this.http.put<FeatureState[]>(`${this.API_URL}/features/${flag}`, { enabled });
  }

  /** The reports of the last days at a glance. */
  reportsDashboard(days = 90): Observable<ReportsDashboard> {
    // Read beside the page's own content by callers that handle a failure themselves.
    return this.http.get<ReportsDashboard>(`${this.API_URL}/network/reports/dashboard`, { params: new HttpParams().set('days', days), context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** The open reports of the member network, the oldest first, and the latest decisions. */
  reports(): Observable<ModerationQueue> {
    return this.http.get<ModerationQueue>(`${this.API_URL}/network/reports`);
  }

  /** Decides a report and every open report of the same target; the days for a suspension. */
  decide(id: number, outcome: ReportOutcome, note: string | null, days: number | null): Observable<ModerationQueue> {
    return this.http.put<ModerationQueue>(`${this.API_URL}/network/reports/${id}`, { outcome, note, days });
  }

  /** Publishes or rejects a post or a comment the spam score held. */
  release(id: number, publish: boolean): Observable<ModerationQueue> {
    return this.http.put<ModerationQueue>(`${this.API_URL}/network/held/${id}`, null, { params: new HttpParams().set('publish', publish) });
  }

  /** Publishes a held review, with its text edited out when given, or rejects it. */
  releaseReview(id: number, publish: boolean, text: string | null = null): Observable<ModerationQueue> {
    return this.http.put<ModerationQueue>(`${this.API_URL}/network/held-reviews/${id}`, { publish, text });
  }
}
