import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ProspectionSequenceView, SequenceRecipientView, SequenceStepDraft } from '../../models';

@Injectable({ providedIn: 'root' })
export class ProspectionSequenceService {
  private readonly http = inject(HttpClient);
  private readonly api = `${environment.apiUrl}/prospection-sequences`;

  list(): Observable<ProspectionSequenceView[]> {
    return this.http.get<ProspectionSequenceView[]>(this.api, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  create(campaignName: string, steps: SequenceStepDraft[], contactIds: number[]): Observable<ProspectionSequenceView> {
    return this.http.post<ProspectionSequenceView>(this.api, { campaignName, steps, contactIds });
  }

  pause(campaignId: number, recipientId: number, version?: number): Observable<SequenceRecipientView> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<SequenceRecipientView>(`${this.api}/${campaignId}/recipients/${recipientId}/pause`, {}, options);
  }

  resume(campaignId: number, recipientId: number, version?: number): Observable<SequenceRecipientView> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<SequenceRecipientView>(`${this.api}/${campaignId}/recipients/${recipientId}/resume`, {}, options);
  }
}
