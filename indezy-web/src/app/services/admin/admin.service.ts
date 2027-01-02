import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Observable, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { UserManagementService } from '../user-management/user-management.service';
import {
  AdminAccount, AdminAccountPage, AdminAccountStatus, AdminOverview, AiSpendSummary, FeatureFlag, FeatureState,
  HelpFeedbackTotals, ModerationQueue, OfferSiteHealth, ReportOutcome, ReportsDashboard, SanctionedMember
} from '../../models';

/** The admin console's calls, answered only to the administrators the deployment names. */
@Injectable({
  providedIn: 'root'
})
export class AdminService {
  private readonly API_URL = `${environment.apiUrl}/admin`;
  private readonly userManagement = inject(UserManagementService, { optional: true });

  constructor(private readonly http: HttpClient) {}

  overview(): Observable<AdminOverview> {
    return this.http.get<AdminOverview>(`${this.API_URL}/overview`);
  }

  accounts(query: string, page: number, status?: AdminAccountStatus): Observable<AdminAccountPage> {
    let params = new HttpParams().set('query', query).set('page', page);
    if (status && status !== 'all') {
      params = params.set('status', status);
    }
    return this.http.get<AdminAccountPage>(`${this.API_URL}/accounts`, { params });
  }

  setDisabled(id: number, disabled: boolean, version?: number): Observable<AdminAccount> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<AdminAccount>(`${this.API_URL}/accounts/${id}/${disabled ? 'disable' : 'enable'}`, null, options);
  }

  forceSignOut(id: number, version?: number): Observable<AdminAccount> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<AdminAccount>(`${this.API_URL}/accounts/${id}/sign-out`, null, options);
  }

  resetTwoFactor(id: number, version?: number): Observable<AdminAccount> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<AdminAccount>(`${this.API_URL}/accounts/${id}/reset-2fa`, null, options)
      .pipe(tap(() => this.userManagement?.syncUserVersion(null)));
  }

  resendVerification(id: number): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/accounts/${id}/resend-verification`, null)
      .pipe(tap(() => this.userManagement?.syncUserVersion(null)));
  }

  /** How the help articles' readers answered Was this helpful? in the last 90 days, the most answered first. */
  helpFeedback(): Observable<HelpFeedbackTotals[]> {
    // Read beside the page's own content by callers that handle a failure themselves.
    return this.http.get<HelpFeedbackTotals[]>(`${this.API_URL}/help-feedback`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  aiSpend(month?: string): Observable<AiSpendSummary> {
    const params = month ? new HttpParams().set('month', month) : undefined;
    return this.http.get<AiSpendSummary>(`${this.API_URL}/ai-spend`, { params, context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  offerSites(): Observable<OfferSiteHealth> {
    return this.http.get<OfferSiteHealth>(`${this.API_URL}/offer-sites`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  features(): Observable<FeatureState[]> {
    return this.http.get<FeatureState[]>(`${this.API_URL}/features`);
  }

  setFeature(flag: FeatureFlag, enabled: boolean, version?: number): Observable<FeatureState[]> {
    const body = version !== undefined ? { enabled, version } : { enabled };
    return this.http.put<FeatureState[]>(`${this.API_URL}/features/${flag}`, body);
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
  decide(id: number, outcome: ReportOutcome, note: string | null, days: number | null, version?: number): Observable<ModerationQueue> {
    const body = version !== undefined ? { outcome, note, days, version } : { outcome, note, days };
    return this.http.put<ModerationQueue>(`${this.API_URL}/network/reports/${id}`, body);
  }

  /** Publishes or rejects a post or a comment the spam score held. */
  release(id: number, publish: boolean, version?: number): Observable<ModerationQueue> {
    let params = new HttpParams().set('publish', publish);
    if (version !== undefined) {
      params = params.set('version', version);
    }
    return this.http.put<ModerationQueue>(`${this.API_URL}/network/held/${id}`, null, { params });
  }

  /** Publishes a held review, with its text/sections edited out when given, or rejects it. */
  releaseReview(
    id: number,
    publish: boolean,
    text: string | null = null,
    sections?: { pros?: string | null; cons?: string | null; advice?: string | null },
    version?: number
  ): Observable<ModerationQueue> {
    const base = sections ? { publish, text, ...sections } : { publish, text };
    const body = version !== undefined ? { ...base, version } : base;
    return this.http.put<ModerationQueue>(`${this.API_URL}/network/held-reviews/${id}`, body);
  }

  /** Currently banned or suspended network members. */
  sanctioned(): Observable<SanctionedMember[]> {
    return this.http.get<SanctionedMember[]>(`${this.API_URL}/network/sanctioned`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Unbans or lifts suspension on a network member. */
  liftSanction(accountId: number, version?: number): Observable<SanctionedMember[]> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.delete<SanctionedMember[]>(`${this.API_URL}/network/sanctioned/${accountId}`, params ? { params } : {});
  }
}
