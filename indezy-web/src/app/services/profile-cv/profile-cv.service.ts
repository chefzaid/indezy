import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpResponse } from '@angular/common/http';
import { Observable, Subject, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ProfileCv } from '../../models';

/** The CV kept in the profile, ready to download and attach to applications. */
@Injectable({ providedIn: 'root' })
export class ProfileCvService {
  private readonly http = inject(HttpClient);
  private readonly url = `${environment.apiUrl}/users/cv`;
  /** Emits once a CV was kept or removed elsewhere, e.g. by the profile import. */
  readonly changed = new Subject<void>();

  /** The CV kept; null when none is. */
  info(): Observable<ProfileCv | null> {
    // Read beside other things by every caller, which shows no kept file when it fails.
    return this.http.get<ProfileCv>(`${this.url}/info`, { observe: 'response', context: new HttpContext().set(SILENT_HTTP_ERRORS, true) })
      .pipe(map((response: HttpResponse<ProfileCv>) => response.status === 204 ? null : response.body));
  }

  keep(file: File, version?: number): Observable<ProfileCv> {
    const form = new FormData();
    form.append('file', file);
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<ProfileCv>(this.url, form, options);
  }

  download(): Observable<Blob> {
    return this.http.get(this.url, { responseType: 'blob' });
  }

  remove(version?: number): Observable<void> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.delete<void>(this.url, options);
  }
}
