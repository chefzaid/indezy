import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { CompanyReputationService } from '../company-reputation/company-reputation.service';
import {
  CompanyReviewDraft,
  CompanyReviews,
  HelpfulVoteResult,
  ReviewNudge,
  ReviewSort,
  ReviewTrack
} from '../../models';

export interface CompanyReviewQuery {
  track?: ReviewTrack | null;
  verifiedOnly?: boolean;
  sort?: ReviewSort;
}

export interface PolishReviewRequest {
  text: string;
  pros?: string | null;
  cons?: string | null;
  advice?: string | null;
}

export interface PolishReviewResponse {
  aiGenerated: boolean;
  detectedReasons: string[];
  text: string;
  pros: string | null;
  cons: string | null;
  advice: string | null;
}

/** What the network's members say of the workspace's clients and ESNs, helpful votes, and contextual nudges. */
@Injectable({
  providedIn: 'root'
})
export class NetworkReviewService {
  private readonly http = inject(HttpClient);
  private readonly reputation = inject(CompanyReputationService, { optional: true });
  private readonly BASE_URL = `${environment.apiUrl}/network/reviews`;
  private readonly CLIENT_URL = `${this.BASE_URL}/client`;

  company(clientId: number, query?: CompanyReviewQuery): Observable<CompanyReviews> {
    let params = new HttpParams();
    if (query?.track) {
      params = params.set('track', query.track);
    }
    if (query?.verifiedOnly) {
      params = params.set('verifiedOnly', 'true');
    }
    if (query?.sort && query.sort !== 'NEWEST') {
      params = params.set('sort', query.sort);
    }
    const hasParams = params.keys().length > 0;
    return this.http.get<CompanyReviews>(`${this.CLIENT_URL}/${clientId}`, hasParams ? { params } : {});
  }

  write(clientId: number, draft: CompanyReviewDraft): Observable<CompanyReviews> {
    return this.http.put<CompanyReviews>(`${this.CLIENT_URL}/${clientId}`, draft).pipe(
      tap(() => this.reputation?.clearCache())
    );
  }

  delete(clientId: number, track?: ReviewTrack, version?: number): Observable<void> {
    let params = new HttpParams();
    if (track && track !== 'MISSION') {
      params = params.set('track', track);
    }
    if (version !== undefined) {
      params = params.set('version', String(version));
    }
    const req$ = params.keys().length > 0
      ? this.http.delete<void>(`${this.CLIENT_URL}/${clientId}`, { params })
      : this.http.delete<void>(`${this.CLIENT_URL}/${clientId}`);
    return req$.pipe(tap(() => this.reputation?.clearCache()));
  }

  toggleHelpful(reviewId: number): Observable<HelpfulVoteResult> {
    return this.http.post<HelpfulVoteResult>(`${this.BASE_URL}/${reviewId}/helpful`, {});
  }

  nudges(): Observable<ReviewNudge[]> {
    return this.http.get<ReviewNudge[]>(`${this.BASE_URL}/nudges`);
  }

  polish(clientId: number, request: PolishReviewRequest): Observable<PolishReviewResponse> {
    return this.http.post<PolishReviewResponse>(`${this.CLIENT_URL}/${clientId}/polish`, request);
  }
}
