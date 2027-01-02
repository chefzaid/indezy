import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';

export interface ExternalLink {
  code: string;
  label: string;
  url: string;
}

export interface OpenDataProfile {
  siren: string;
  companyName: string | null;
  headcountCode: string | null;
  headcountLabel: string | null;
  creationDate: string | null;
  nafCode: string | null;
  legalForm: string | null;
  idccCodes: string[];
  conventionLabel: string | null;
  ess: boolean;
  societeMission: boolean;
  egaproScore: number | null;
  egaproYear: number | null;
}

export interface ExternalCompanySnapshot {
  id: number;
  source: string;
  overallRating: number;
  cultureRating: number | null;
  workLifeRating: number | null;
  managementRating: number | null;
  compensationRating: number | null;
  recommendPercent: number | null;
  ceoApprovalPercent: number | null;
  reviewCount: number | null;
  sourceUrl: string | null;
  capturedAt: string;
  notes: string | null;
  version?: number;
}

export interface ExternalSnapshotRequest {
  source?: string;
  overallRating: number;
  cultureRating?: number | null;
  workLifeRating?: number | null;
  managementRating?: number | null;
  compensationRating?: number | null;
  recommendPercent?: number | null;
  ceoApprovalPercent?: number | null;
  reviewCount?: number | null;
  sourceUrl?: string | null;
  notes?: string | null;
  version?: number;
}

export interface RealityGap {
  direction: 'FREELANCE_HIGHER' | 'EXTERNAL_HIGHER' | 'ALIGNED';
  externalRating: number;
  indezyRating: number;
  indezyReviewCount: number;
  delta: number;
}

export interface ExternalBenchmarks {
  clientId: number;
  companyName: string;
  siren: string | null;
  openData: OpenDataProfile | null;
  links: ExternalLink[];
  snapshot: ExternalCompanySnapshot | null;
  realityGap: RealityGap | null;
}

/** External public benchmarks (French open data, smart deep links, private Glassdoor snapshots). */
@Injectable({
  providedIn: 'root'
})
export class ExternalBenchmarksService {
  private readonly http = inject(HttpClient);
  private readonly API_URL = `${environment.apiUrl}/clients`;

  get(clientId: number): Observable<ExternalBenchmarks> {
    return this.http.get<ExternalBenchmarks>(`${this.API_URL}/${clientId}/external-benchmarks`);
  }

  saveSnapshot(clientId: number, request: ExternalSnapshotRequest): Observable<ExternalBenchmarks> {
    return this.http.put<ExternalBenchmarks>(`${this.API_URL}/${clientId}/external-benchmarks/snapshot`, request);
  }

  deleteSnapshot(clientId: number, source = 'GLASSDOOR'): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/${clientId}/external-benchmarks/snapshot`, {
      params: new HttpParams().set('source', source)
    });
  }
}
