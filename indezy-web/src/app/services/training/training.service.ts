import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { Training, TrainingDetails } from '../../models';

/** The training record: trainings, their certification and the funding asked for them. */
@Injectable({ providedIn: 'root' })
export class TrainingService {
  private readonly http = inject(HttpClient);
  private readonly url = `${environment.apiUrl}/trainings`;

  /** The trainings; silent where they are only compared with a CV read. */
  list(silent = false): Observable<Training[]> {
    return this.http.get<Training[]>(this.url, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  create(details: TrainingDetails): Observable<Training> {
    return this.http.post<Training>(this.url, details);
  }

  update(id: number, details: TrainingDetails): Observable<Training> {
    return this.http.put<Training>(`${this.url}/${id}`, details);
  }

  delete(id: number): Observable<void> {
    return this.http.delete<void>(`${this.url}/${id}`);
  }
}
