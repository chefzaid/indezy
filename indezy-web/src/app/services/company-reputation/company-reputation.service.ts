import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable, catchError, distinctUntilChanged, map, of, shareReplay, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AuthService } from '../auth/auth.service';
import {
  CompanyReview,
  InterviewReviewAverages,
  MissionReviewAverages,
  ReviewBracketCount,
  ReviewKind,
  ReviewProcessTag,
  ReviewTrendSummary
} from '../../models';
import { ExternalLink, OpenDataProfile } from '../external-benchmarks/external-benchmarks.service';

export interface CompanyReputationSummary {
  companyKey: string;
  companyName: string;
  siren: string | null;
  kind: ReviewKind;
  reviewCount: number;
  missionCount: number;
  interviewCount: number;
  missionOverall: number | null;
  paymentAverage: number | null;
  rateAverage: number | null;
  interviewOverall: number | null;
  wouldWorkAgainPercent: number | null;
  verifiedBillingCount: number;
  paymentDays: number | null;
  marginLow: number | null;
  marginHigh: number | null;
  offerRate: number | null;
  negativeSignalCount: number;
  topRedFlags: ReviewProcessTag[];
  inMyCrm: boolean;
  myClientId: number | null;
}

export interface EsnScorecardSummary {
  company: string;
  freelancers: number;
  threshold: number;
  offerRate: number | null;
  processDays: number | null;
  marginLow: number | null;
  marginHigh: number | null;
  answerDays: number | null;
  paymentDays: number | null;
  sharing: boolean;
}

export interface CompanyReputationProfile {
  summary: CompanyReputationSummary;
  missionAverages: MissionReviewAverages;
  interviewAverages: InterviewReviewAverages;
  trend: ReviewTrendSummary | null;
  tjmBrackets: ReviewBracketCount[];
  reviews: CompanyReview[];
  esnScorecard: EsnScorecardSummary | null;
  openData: OpenDataProfile | null;
  externalLinks: ExternalLink[];
}

export interface CompanyReputationLeaderboards {
  fastestPaying: CompanyReputationSummary[];
  topRatedClients: CompanyReputationSummary[];
  mostTransparentEsns: CompanyReputationSummary[];
  redFlagWatchlist: CompanyReputationSummary[];
}

export interface CompanySearchFilters {
  q?: string;
  kind?: ReviewKind | null;
  minRating?: number | null;
  maxPaymentDays?: number | null;
  withReviewsOnly?: boolean;
}

export interface AddToCrmPayload {
  companyName: string;
  siren?: string | null;
  kind?: ReviewKind;
  city?: string | null;
  address?: string | null;
}

export interface AddToCrmResponse {
  clientId: number;
  companyName: string;
  created: boolean;
}

export interface ReputationBrief {
  eligible: boolean;
  aiGenerated: boolean;
  reviewCount: number;
  strengths: string[];
  watchOuts: string[];
  cdiVsFreelanceTakeaway: string | null;
  interviewQuestions: string[];
}

export interface WatchCompanyPayload {
  companyKey: string;
  companyName: string;
  siren?: string | null;
  kind?: ReviewKind;
}

export interface WatchedCompany {
  companyKey: string;
  companyName: string;
  siren: string | null;
  kind: ReviewKind;
  watchedAt: string;
  summary: CompanyReputationSummary | null;
}

/** 360° Company & ESN Reputation Hub API client. */
@Injectable({
  providedIn: 'root'
})
export class CompanyReputationService {
  private readonly http = inject(HttpClient, { optional: true });
  private readonly auth = inject(AuthService, { optional: true });
  private readonly API_URL = `${environment.apiUrl}/network/companies`;
  private readonly lookupCache = new Map<string, Observable<CompanyReputationSummary | null>>();

  constructor() {
    this.auth?.currentUser$
      ?.pipe(map(u => u?.id ?? null), distinctUntilChanged())
      .subscribe(() => this.clearCache());
  }

  search(filters?: CompanySearchFilters): Observable<CompanyReputationSummary[]> {
    let params = new HttpParams();
    if (filters?.q?.trim()) {
      params = params.set('q', filters.q.trim());
    }
    if (filters?.kind) {
      params = params.set('kind', filters.kind);
    }
    if (filters?.minRating !== null && filters?.minRating !== undefined) {
      params = params.set('minRating', String(filters.minRating));
    }
    if (filters?.maxPaymentDays !== null && filters?.maxPaymentDays !== undefined) {
      params = params.set('maxPaymentDays', String(filters.maxPaymentDays));
    }
    if (filters?.withReviewsOnly) {
      params = params.set('withReviewsOnly', 'true');
    }
    return this.http!.get<CompanyReputationSummary[]>(this.API_URL, params.keys().length ? { params } : {});
  }

  leaderboards(): Observable<CompanyReputationLeaderboards> {
    return this.http!.get<CompanyReputationLeaderboards>(`${this.API_URL}/leaderboards`);
  }

  lookup(name?: string | null, siren?: string | null): Observable<CompanyReputationSummary | null> {
    let params = new HttpParams();
    if (name?.trim()) {
      params = params.set('name', name.trim());
    }
    if (siren?.trim()) {
      params = params.set('siren', siren.trim());
    }
    return this.http!.get<CompanyReputationSummary | null>(`${this.API_URL}/lookup`, { params });
  }

  /**
   * Cached lookup for high-frequency UI surfaces (offer feed cards, cluster tables, opportunity headers).
   * Deduplicates concurrent requests for the same company and degrades silently to null on error.
   */
  lookupCached(name?: string | null, siren?: string | null): Observable<CompanyReputationSummary | null> {
    const cleanName = name?.trim() ?? '';
    const cleanSiren = siren?.trim() ?? '';
    if (!this.http || (!cleanName && !cleanSiren)) {
      return of(null);
    }
    const cacheKey = `${cleanSiren}|${cleanName.toLowerCase()}`;
    const existing = this.lookupCache.get(cacheKey);
    if (existing) {
      return existing;
    }
    if (this.lookupCache.size >= 250) {
      const oldest = this.lookupCache.keys().next().value;
      if (oldest !== undefined) {
        this.lookupCache.delete(oldest);
      }
    }
    const request$ = this.lookup(cleanName || null, cleanSiren || null).pipe(
      catchError(() => of(null)),
      shareReplay(1)
    );
    this.lookupCache.set(cacheKey, request$);
    return request$;
  }

  clearCache(): void {
    this.lookupCache.clear();
  }

  profile(companyKey: string): Observable<CompanyReputationProfile> {
    return this.http!.get<CompanyReputationProfile>(`${this.API_URL}/${encodeURIComponent(companyKey)}`);
  }

  addToCrm(payload: AddToCrmPayload): Observable<AddToCrmResponse> {
    return this.http!.post<AddToCrmResponse>(`${this.API_URL}/add-to-crm`, payload).pipe(
      tap(() => this.clearCache())
    );
  }

  aiSummary(companyKey: string): Observable<ReputationBrief> {
    return this.http!.post<ReputationBrief>(`${this.API_URL}/${encodeURIComponent(companyKey)}/ai-summary`, {});
  }

  watchlist(): Observable<WatchedCompany[]> {
    return this.http!.get<WatchedCompany[]>(`${this.API_URL}/watchlist`);
  }

  watch(payload: WatchCompanyPayload): Observable<WatchedCompany> {
    return this.http!.post<WatchedCompany>(`${this.API_URL}/watchlist`, payload);
  }

  unwatch(companyKey: string): Observable<void> {
    return this.http!.delete<void>(`${this.API_URL}/watchlist/${encodeURIComponent(companyKey)}`);
  }
}
