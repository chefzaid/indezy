import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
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

/** 360° Company & ESN Reputation Hub API client. */
@Injectable({
  providedIn: 'root'
})
export class CompanyReputationService {
  private readonly http = inject(HttpClient);
  private readonly API_URL = `${environment.apiUrl}/network/companies`;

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
    return this.http.get<CompanyReputationSummary[]>(this.API_URL, params.keys().length ? { params } : {});
  }

  leaderboards(): Observable<CompanyReputationLeaderboards> {
    return this.http.get<CompanyReputationLeaderboards>(`${this.API_URL}/leaderboards`);
  }

  lookup(name?: string | null, siren?: string | null): Observable<CompanyReputationSummary | null> {
    let params = new HttpParams();
    if (name?.trim()) {
      params = params.set('name', name.trim());
    }
    if (siren?.trim()) {
      params = params.set('siren', siren.trim());
    }
    return this.http.get<CompanyReputationSummary | null>(`${this.API_URL}/lookup`, { params });
  }

  profile(companyKey: string): Observable<CompanyReputationProfile> {
    return this.http.get<CompanyReputationProfile>(`${this.API_URL}/${encodeURIComponent(companyKey)}`);
  }

  addToCrm(payload: AddToCrmPayload): Observable<AddToCrmResponse> {
    return this.http.post<AddToCrmResponse>(`${this.API_URL}/add-to-crm`, payload);
  }
}
