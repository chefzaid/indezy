import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { VoiceCommitRequest, VoiceCommitResponse, VoiceParseResponse } from '../../models';

@Injectable({ providedIn: 'root' })
export class VoiceCaptureService {
  private readonly http = inject(HttpClient);
  private readonly base = environment.apiUrl;

  parseNote(transcript: string, projectId?: number | null, contactId?: number | null): Observable<VoiceParseResponse> {
    return this.http.post<VoiceParseResponse>(`${this.base}/ai/capture-note`, {
      transcript,
      projectId: projectId ?? null,
      contactId: contactId ?? null
    });
  }

  commit(request: VoiceCommitRequest, projectVersion?: number | null): Observable<VoiceCommitResponse> {
    const options = projectVersion !== undefined && projectVersion !== null
      ? { params: { projectVersion: String(projectVersion) } }
      : {};
    return this.http.post<VoiceCommitResponse>(`${this.base}/crm/capture-commit`, request, options);
  }
}
