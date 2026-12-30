import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Observable, Subject, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { PreviewPage } from '../billing/billing.service';
import { CvAudit, CvProfile, CvProfileDetails, CvProfileRevision, CvProfileSources, CvResult, DocumentLanguage } from '../../models';

/** The workspace's CV profiles (see docs/features.md#cv-profiles). */
@Injectable({ providedIn: 'root' })
export class CvProfileService {
  private readonly http = inject(HttpClient);
  private readonly url = `${environment.apiUrl}/users/cv-profiles`;
  /** Emits once a profile was added elsewhere, e.g. saved from a CV rewrite. */
  readonly changed = new Subject<void>();

  /** The profiles; {@code silent} for a background read whose caller handles a failure. */
  list(silent = false): Observable<CvProfile[]> {
    return this.http.get<CvProfile[]>(this.url, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  /** The CV profile closest to a feed offer's skills; null without a profile, or when it cannot be read (the pack suggests none). */
  closestToOffer(offerId: number): Observable<CvProfile | null> {
    return this.http.get<CvProfile>(`${this.url}/closest`, { params: { offerId }, observe: 'response',
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true) })
      .pipe(map(response => response.status === 204 ? null : response.body));
  }

  /** The CV profile closest to a pipeline opportunity's tech stack; null without a profile. */
  closestToProject(projectId: number): Observable<CvProfile | null> {
    return this.http.get<CvProfile>(`${this.url}/closest-to-project/${projectId}`, { observe: 'response',
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true) })
      .pipe(map(response => response.status === 204 ? null : response.body));
  }

  /** Which CV works best: what came of each profile's emails over the last months, the profiles sent often enough first. */
  results(months: number): Observable<CvResult[]> {
    return this.http.get<CvResult[]>(`${this.url}/results`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true), params: { months } });
  }

  // Each caller below says itself what failed (the limit reached, the save, the download…): not reported twice. The
  // audit is not among them: its dialog shows an empty check, the error reported here.

  /** The profile's history: how it was before each edit, translation over it or restore, the latest first. */
  history(id: number): Observable<CvProfileRevision[]> {
    return this.http.get<CvProfileRevision[]>(`${this.url}/${id}/history`, { context: silent() });
  }

  /** The profile set back as a revision has it; as it is now, kept as a revision in turn. */
  restore(id: number, revisionId: number, version?: number): Observable<CvProfile> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.post<CvProfile>(`${this.url}/${id}/history/${revisionId}/restore`, null, { context: silent(), params });
  }

  sources(silent = false): Observable<CvProfileSources> {
    return this.http.get<CvProfileSources>(`${this.url}/sources`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  create(details: CvProfileDetails): Observable<CvProfile> {
    return this.http.post<CvProfile>(this.url, details, { context: silent() });
  }

  /** What a profile written so would look like, unsaved: a page of its dossier (from 1) as a PNG image, with how many it has. */
  preview(details: CvProfileDetails, layout: 'NAMED' | 'ANONYMOUS', page = 1): Observable<PreviewPage> {
    return this.http.post(`${this.url}/preview`, details, { params: { layout, page }, responseType: 'blob', observe: 'response',
      context: silent() })
      .pipe(map(response => ({ image: response.body ?? new Blob(), pages: Number(response.headers.get('X-Preview-Pages')) || 1 })));
  }

  update(id: number, details: CvProfileDetails): Observable<CvProfile> {
    return this.http.put<CvProfile>(`${this.url}/${id}`, details, { context: silent() });
  }

  /** The profile's wording reviewed against the facts as they are now: its changes are cleared. */
  reviewed(id: number, version?: number): Observable<CvProfile> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.put<CvProfile>(`${this.url}/${id}/reviewed`, null, { context: silent(), params });
  }

  /** A copy of the profile, to change on its own. */
  duplicate(id: number): Observable<CvProfile> {
    return this.http.post<CvProfile>(`${this.url}/${id}/duplicate`, null, { context: silent() });
  }

  /** Archives the profile, or brings it back. */
  archive(id: number, archived: boolean, version?: number): Observable<CvProfile> {
    const body = version !== undefined ? { archived, version } : { archived };
    return this.http.put<CvProfile>(`${this.url}/${id}/archived`, body, { context: silent() });
  }

  makeDefault(id: number, version?: number): Observable<CvProfile> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.put<CvProfile>(`${this.url}/${id}/default`, null, { context: silent(), params });
  }

  /** Saves a custom display order for the workspace's CV profiles. */
  reorder(ids: number[]): Observable<CvProfile[]> {
    return this.http.put<CvProfile[]>(`${this.url}/order`, { ids }, { context: silent() });
  }

  /** The profile's dossier checked before it goes out, named or anonymized; no AI. */
  audit(id: number, layout: 'NAMED' | 'ANONYMOUS'): Observable<CvAudit> {
    return this.http.get<CvAudit>(`${this.url}/${id}/audit`, { params: { layout } });
  }

  /** Writes (or rewrites) the profile's twin in the other language with AI. */
  translate(id: number): Observable<CvProfile> {
    return this.http.post<CvProfile>(`${this.url}/${id}/translate`, null, { context: silent() });
  }

  remove(id: number): Observable<void> {
    return this.http.delete<void>(`${this.url}/${id}`, { context: silent() });
  }

  /** The profile's dossier, a PDF or an editable Word document, in the profile's language. */
  dossier(id: number, layout: 'NAMED' | 'ANONYMOUS', format: 'PDF' | 'DOCX', language?: DocumentLanguage): Observable<Blob> {
    return this.http.get(`${this.url}/${id}/dossier`, { params: { layout, ...(format === 'DOCX' ? { format } : {}), ...(language ? { language } : {}) },
      responseType: 'blob', context: silent() });
  }
}

function silent(): HttpContext {
  return new HttpContext().set(SILENT_HTTP_ERRORS, true);
}
