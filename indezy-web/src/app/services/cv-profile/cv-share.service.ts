import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpHeaders } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { CreatedCvShare, CvShare, CvShareTarget, PublicCvShare } from '../../models';

export const CV_TOKEN_HEADER = 'X-Cv-Token';

/** The links CV profiles and CV versions are shared through, and what such a link shows without an account. */
@Injectable({ providedIn: 'root' })
export class CvShareService {
  private readonly http = inject(HttpClient);
  private readonly url = environment.apiUrl;

  /** The workspace's links; {@code silent} for a read in the background, which says nothing when it fails. */
  list(silent = false): Observable<CvShare[]> {
    return this.http.get<CvShare[]>(`${this.url}/users/cv-shares`, silent ? { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) } : {});
  }

  /** The dialog says itself what failed (the limit reached, the link not made). */
  create(cv: CvShareTarget, recipient: string, layout: 'NAMED' | 'ANONYMOUS', days: number): Observable<CreatedCvShare> {
    return this.http.post<CreatedCvShare>(`${this.url}/users/cv-shares`, { ...cv, recipient, layout, days },
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** The dialog says itself that the link could not be revoked. */
  revoke(id: number, version?: number): Observable<CvShare> {
    const options = version !== undefined
      ? { context: new HttpContext().set(SILENT_HTTP_ERRORS, true), params: { version: String(version) } }
      : { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) };
    return this.http.put<CvShare>(`${this.url}/users/cv-shares/${id}/revoke`, null, options);
  }

  /** Removes a revoked or expired link from the workspace history. */
  delete(id: number): Observable<void> {
    return this.http.delete<void>(`${this.url}/users/cv-shares/${id}`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** What the link shows; the token travels in a header, never in the address. The page tells a failure itself. */
  open(token: string): Observable<PublicCvShare> {
    return this.http.get<PublicCvShare>(`${this.url}/public/cv-shares`, { headers: new HttpHeaders({ [CV_TOKEN_HEADER]: token }),
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** The shared CV's file; {@code preview} renders inline without counting a download. */
  dossier(token: string, format: 'PDF' | 'DOCX', preview = false): Observable<Blob> {
    const params: Record<string, string> = {};
    if (format === 'DOCX') {
      params['format'] = format;
    }
    if (preview) {
      params['preview'] = 'true';
    }
    return this.http.get(`${this.url}/public/cv-shares/dossier`, { headers: new HttpHeaders({ [CV_TOKEN_HEADER]: token }),
      params, responseType: 'blob', context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }
}
