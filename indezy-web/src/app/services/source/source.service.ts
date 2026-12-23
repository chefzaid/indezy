import { Injectable } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SourceDto, SourceType } from '../../models/source.models';

@Injectable({
  providedIn: 'root'
})
export class SourceService {
  private readonly API_URL = `${environment.apiUrl}/sources`;

  constructor(private readonly http: HttpClient) {}

  getById(id: number): Observable<SourceDto> {
    return this.http.get<SourceDto>(`${this.API_URL}/${id}`);
  }

  /** The workspace's sources; silent where they only fill a picker. */
  getByFreelanceId(freelanceId: number, silent = false): Observable<SourceDto[]> {
    return this.http.get<SourceDto[]>(`${this.API_URL}/by-freelance/${freelanceId}`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  create(source: SourceDto): Observable<SourceDto> {
    return this.http.post<SourceDto>(this.API_URL, source);
  }

  update(id: number, source: SourceDto): Observable<SourceDto> {
    return this.http.put<SourceDto>(`${this.API_URL}/${id}`, source);
  }

  delete(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/${id}`);
  }

  bulkDelete(ids: number[]): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/bulk-delete`, { ids });
  }

  merge(sourceId: number, targetId: number): Observable<SourceDto> {
    return this.http.post<SourceDto>(`${this.API_URL}/${sourceId}/merge`, { targetId });
  }

  getSourceTypes(): SourceType[] {
    return ['JOB_BOARD', 'SOCIAL_MEDIA', 'EMAIL', 'CALL', 'SMS', 'REFERRAL', 'NETWORK'];
  }

}
