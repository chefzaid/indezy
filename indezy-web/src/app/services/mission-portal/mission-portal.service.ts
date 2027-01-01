import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import {
  CreateMissionPortalRequest,
  CreatedMissionPortalLink,
  MissionPortalLink,
  PatchMissionPortalRequest,
  PublicMissionPortal
} from '../../models';

@Injectable({ providedIn: 'root' })
export class MissionPortalService {
  private readonly http = inject(HttpClient);
  private readonly api = environment.apiUrl;

  list(projectId: number): Observable<MissionPortalLink[]> {
    return this.http.get<MissionPortalLink[]>(`${this.api}/projects/${projectId}/portal-links`);
  }

  create(projectId: number, request: CreateMissionPortalRequest): Observable<CreatedMissionPortalLink> {
    return this.http.post<CreatedMissionPortalLink>(`${this.api}/projects/${projectId}/portal-links`, request);
  }

  patch(projectId: number, id: number, request: PatchMissionPortalRequest): Observable<MissionPortalLink> {
    return this.http.patch<MissionPortalLink>(`${this.api}/projects/${projectId}/portal-links/${id}`, request);
  }

  rotate(projectId: number, id: number, version?: number): Observable<CreatedMissionPortalLink> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<CreatedMissionPortalLink>(`${this.api}/projects/${projectId}/portal-links/${id}/rotate`, null, options);
  }

  revoke(projectId: number, id: number, version?: number): Observable<void> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.delete<void>(`${this.api}/projects/${projectId}/portal-links/${id}`, options);
  }

  openPublic(token: string): Observable<PublicMissionPortal> {
    return this.http.get<PublicMissionPortal>(`${this.api}/public/mission-portal/${encodeURIComponent(token)}`);
  }

  downloadPublicCraPdf(token: string, reportId: number): Observable<Blob> {
    return this.http.get(`${this.api}/public/mission-portal/${encodeURIComponent(token)}/cras/${reportId}/pdf`, { responseType: 'blob' });
  }

  decidePublicCra(token: string, reportId: number, approved: boolean, validatorName: string, comment?: string): Observable<PublicMissionPortal['cras'][number]> {
    return this.http.post<PublicMissionPortal['cras'][number]>(
      `${this.api}/public/mission-portal/${encodeURIComponent(token)}/cras/${reportId}/decision`,
      { approved, validatorName, comment: comment || null }
    );
  }

  downloadPublicInvoicePdf(token: string, invoiceId: number): Observable<Blob> {
    return this.http.get(`${this.api}/public/mission-portal/${encodeURIComponent(token)}/invoices/${invoiceId}/pdf`, { responseType: 'blob' });
  }

  downloadPublicComplianceDoc(token: string, docId: number): Observable<Blob> {
    return this.http.get(`${this.api}/public/mission-portal/${encodeURIComponent(token)}/compliance/${docId}`, { responseType: 'blob' });
  }
}
