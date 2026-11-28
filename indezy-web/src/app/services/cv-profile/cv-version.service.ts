import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, Subject } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AiCvReviewed, AiCvRewrite, CvVersion, DocumentLanguage } from '../../models';

/** The CV versions kept with an opportunity: the wording of the dossier tailored to it, dated. */
@Injectable({ providedIn: 'root' })
export class CvVersionService {
  private readonly http = inject(HttpClient);
  private readonly url = `${environment.apiUrl}/projects`;
  /** Emits the opportunity whose versions changed elsewhere, e.g. one saved from the review. */
  readonly changed = new Subject<number>();

  list(projectId: number): Observable<CvVersion[]> {
    return this.http.get<CvVersion[]>(`${this.url}/${projectId}/cv-versions`);
  }

  create(projectId: number, wording: AiCvReviewed, language: DocumentLanguage, label: string | null): Observable<CvVersion> {
    return this.http.post<CvVersion>(`${this.url}/${projectId}/cv-versions`, { wording, language, label });
  }

  dossier(projectId: number, id: number, layout: 'NAMED' | 'ANONYMOUS', format: 'PDF' | 'DOCX'): Observable<Blob> {
    return this.http.get(`${this.url}/${projectId}/cv-versions/${id}/dossier`, { params: { layout, ...(format === 'DOCX' ? { format } : {}) },
      responseType: 'blob' });
  }

  /** The version's wording as a review again, against the profile as it is now. */
  review(projectId: number, id: number): Observable<AiCvRewrite> {
    return this.http.get<AiCvRewrite>(`${this.url}/${projectId}/cv-versions/${id}/review`);
  }

  remove(projectId: number, id: number): Observable<void> {
    return this.http.delete<void>(`${this.url}/${projectId}/cv-versions/${id}`);
  }
}
