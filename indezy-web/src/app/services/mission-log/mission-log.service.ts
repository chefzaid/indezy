import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { MissionLogEntry, MissionLogSynthesis, MissionLogWrite } from '../../models';

@Injectable({ providedIn: 'root' })
export class MissionLogService {
  private readonly http = inject(HttpClient);
  private readonly api = environment.apiUrl;

  list(projectId: number): Observable<MissionLogEntry[]> {
    return this.http.get<MissionLogEntry[]>(`${this.api}/projects/${projectId}/mission-log`);
  }

  create(projectId: number, payload: MissionLogWrite): Observable<MissionLogEntry> {
    return this.http.post<MissionLogEntry>(`${this.api}/projects/${projectId}/mission-log`, payload);
  }

  update(projectId: number, entryId: number, payload: MissionLogWrite): Observable<MissionLogEntry> {
    return this.http.put<MissionLogEntry>(`${this.api}/projects/${projectId}/mission-log/${entryId}`, payload);
  }

  delete(projectId: number, entryId: number): Observable<void> {
    return this.http.delete<void>(`${this.api}/projects/${projectId}/mission-log/${entryId}`);
  }

  synthesize(projectId: number): Observable<MissionLogSynthesis> {
    return this.http.post<MissionLogSynthesis>(`${this.api}/projects/${projectId}/mission-log/synthesize`, {});
  }
}
