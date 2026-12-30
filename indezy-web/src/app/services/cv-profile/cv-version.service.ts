import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Observable, Subject } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { AiCvReviewed, AiCvRewrite, CvVersion, DocumentLanguage } from '../../models';

/** The CV versions kept with an opportunity: the wording of the dossier tailored to it, dated. */
@Injectable({ providedIn: 'root' })
export class CvVersionService {
  private readonly http = inject(HttpClient);
  private readonly url = `${environment.apiUrl}/projects`;
  /** Emits the opportunity whose versions changed elsewhere, e.g. one saved from the review. */
  readonly changed = new Subject<number>();

  /** The versions kept with an opportunity; its card stays hidden when they cannot be read. */
  list(projectId: number): Observable<CvVersion[]> {
    return this.http.get<CvVersion[]>(`${this.url}/${projectId}/cv-versions`, { context: silent() });
  }

  // Each caller below says itself what failed (the limit reached, the download, the rename…): not reported twice.

  create(projectId: number, wording: AiCvReviewed, language: DocumentLanguage, label: string | null): Observable<CvVersion> {
    return this.http.post<CvVersion>(`${this.url}/${projectId}/cv-versions`, { wording, language, label }, { context: silent() });
  }

  dossier(projectId: number, id: number, layout: 'NAMED' | 'ANONYMOUS', format: 'PDF' | 'DOCX'): Observable<Blob> {
    return this.http.get(`${this.url}/${projectId}/cv-versions/${id}/dossier`, { params: { layout, ...(format === 'DOCX' ? { format } : {}) },
      responseType: 'blob', context: silent() });
  }

  /** The version's wording as a review again, against the profile as it is now. */
  review(projectId: number, id: number): Observable<AiCvRewrite> {
    return this.http.get<AiCvRewrite>(`${this.url}/${projectId}/cv-versions/${id}/review`, { context: silent() });
  }

  /** The version renamed; an empty label names it by its date. */
  rename(projectId: number, id: number, label: string | null, version?: number): Observable<CvVersion> {
    return this.http.put<CvVersion>(
      `${this.url}/${projectId}/cv-versions/${id}/label`,
      version !== undefined ? { label, version } : { label },
      { context: silent() }
    );
  }

  /** The version's wording looked over against the profile's facts now: in step with them again. */
  reviewed(projectId: number, id: number, version?: number): Observable<CvVersion> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.put<CvVersion>(`${this.url}/${projectId}/cv-versions/${id}/reviewed`, null, { context: silent(), params });
  }

  remove(projectId: number, id: number): Observable<void> {
    return this.http.delete<void>(`${this.url}/${projectId}/cv-versions/${id}`, { context: silent() });
  }
}

function silent(): HttpContext {
  return new HttpContext().set(SILENT_HTTP_ERRORS, true);
}
