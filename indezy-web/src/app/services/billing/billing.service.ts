import { Injectable } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable, map, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { BillingIdentity, DocumentTemplate, DocumentTemplateKind } from '../../models';
import { getSavedLanguage } from '../../shared/locale/app-locale';

/** A page of a style's preview, and how many pages the document has. */
export interface PreviewPage {
  image: Blob;
  pages: number;
}

/** A built-in layout of the documents. */
export type DocumentLayout = 'SIMPLE' | 'MODERN' | 'CLASSIC';

/** The seller's identity on the signed-in workspace's invoices and quotes, and what their documents look like. */
@Injectable({
  providedIn: 'root'
})
export class BillingService {
  private readonly API_URL = `${environment.apiUrl}/users/billing`;
  private latestBillingVersion?: number;
  private billingVersionInvalidated = false;

  constructor(private readonly http: HttpClient) {}

  /** Returns the latest observed Freelance/BillingIdentity @Version, if known. */
  currentBillingVersion(): number | undefined {
    return this.latestBillingVersion;
  }

  /** Resolves the safest BillingIdentity @Version to send, omitting stale versions after cross-surface mutations or 409s. */
  resolveBillingVersion(localFallback?: number): number | undefined {
    return this.billingVersionInvalidated ? undefined : (this.latestBillingVersion ?? localFallback);
  }

  /** Records the latest BillingIdentity @Version (passing null invalidates stale local versions until refreshed). */
  syncBillingVersion(version?: number | null): void {
    if (version === null) {
      this.latestBillingVersion = undefined;
      this.billingVersionInvalidated = true;
    } else if (typeof version === 'number') {
      this.latestBillingVersion = version;
      this.billingVersionInvalidated = false;
    }
  }

  private trackBillingVersion(): <T extends { version?: number }>(source: Observable<T>) => Observable<T> {
    return source => source.pipe(tap({
      next: saved => this.syncBillingVersion(saved?.version),
      error: (err: { status?: number }) => { if (err?.status === 409) { this.syncBillingVersion(null); } }
    }));
  }

  identity(): Observable<BillingIdentity> {
    return this.http.get<BillingIdentity>(this.API_URL).pipe(tap(saved => this.syncBillingVersion(saved?.version)));
  }

  saveIdentity(identity: BillingIdentity): Observable<BillingIdentity> {
    const resolved = this.resolveBillingVersion(identity.version);
    const { version: _stale, ...rest } = identity;
    const payload: BillingIdentity = resolved !== undefined ? { ...rest, version: resolved } : rest;
    return this.http.put<BillingIdentity>(this.API_URL, payload).pipe(this.trackBillingVersion());
  }

  /** Sets the logo of the invoices and quotes to come (a PNG or JPEG of 2 MB at most). */
  uploadLogo(file: File, version?: number): Observable<BillingIdentity> {
    const form = new FormData();
    form.append('file', file);
    const resolved = this.resolveBillingVersion(version);
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.post<BillingIdentity>(`${this.API_URL}/logo`, form, options).pipe(this.trackBillingVersion());
  }

  /** Sets the terms and conditions PDF appended to the quotes to come (5 MB and 20 pages at most). */
  uploadTermsFile(file: File, version?: number): Observable<BillingIdentity> {
    const form = new FormData();
    form.append('file', file);
    const resolved = this.resolveBillingVersion(version);
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.post<BillingIdentity>(`${this.API_URL}/quote-terms-file`, form, options).pipe(this.trackBillingVersion());
  }

  removeTermsFile(version?: number): Observable<BillingIdentity> {
    const resolved = this.resolveBillingVersion(version);
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.delete<BillingIdentity>(`${this.API_URL}/quote-terms-file`, options).pipe(this.trackBillingVersion());
  }

  termsFile(id: number): Observable<Blob> {
    return this.http.get(`${this.API_URL}/quote-terms-files/${id}`, { responseType: 'blob' });
  }

  /** Prints the documents to come in an uploaded TrueType font, with its bold face when given. */
  uploadFont(regular: File, bold: File | null, version?: number): Observable<BillingIdentity> {
    const form = new FormData();
    form.append('file', regular);
    if (bold) {
      form.append('bold', bold);
    }
    const resolved = this.resolveBillingVersion(version);
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.post<BillingIdentity>(`${this.API_URL}/font`, form, options).pipe(this.trackBillingVersion());
  }

  removeFont(version?: number): Observable<BillingIdentity> {
    const resolved = this.resolveBillingVersion(version);
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.delete<BillingIdentity>(`${this.API_URL}/font`, options).pipe(this.trackBillingVersion());
  }

  templates(): Observable<DocumentTemplate[]> {
    // Read beside the page's own content by callers that handle a failure themselves.
    return this.http.get<DocumentTemplate[]>(`${this.API_URL}/templates`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** The placeholders a Word template may hold, listed beside it; none shown when they cannot be read. */
  placeholders(): Observable<string[]> {
    return this.http.get<string[]>(`${this.API_URL}/templates/placeholders`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Sets the Word template of the invoices or of the quotes (a .docx of 5 MB at most, without macros). */
  uploadTemplate(kind: DocumentTemplateKind, file: File, version?: number): Observable<DocumentTemplate> {
    const form = new FormData();
    form.append('file', file);
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<DocumentTemplate>(`${this.API_URL}/templates/${kind}`, form, options);
  }

  /**
   * A Word template to start from: a built-in layout (the documents' own without one) with every placeholder in place,
   * labels in the language given.
   */
  starterTemplate(kind: DocumentTemplateKind, language: 'FR' | 'EN', theme?: DocumentLayout): Observable<Blob> {
    return this.http.get(`${environment.apiUrl}/users/billing/templates/${kind}/starter`,
      { params: theme ? { language, theme } : { language }, responseType: 'blob' });
  }

  /** The template to start from, filled with a sample document numbered and dated today. */
  starterExample(kind: DocumentTemplateKind, language: 'FR' | 'EN'): Observable<Blob> {
    return this.http.get(`${environment.apiUrl}/users/billing/templates/${kind}/example`, { params: { language }, responseType: 'blob' });
  }

  /** The template filled with the latest invoice or quote, or a sample one before the first. */
  templatePreview(kind: DocumentTemplateKind): Observable<Blob> {
    return this.http.get(`${environment.apiUrl}/${kind === 'INVOICE' ? 'invoices' : 'quotes'}/template-preview`, { responseType: 'blob' });
  }

  removeTemplate(kind: DocumentTemplateKind, version?: number): Observable<void> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.delete<void>(`${this.API_URL}/templates/${kind}`, options);
  }

  /** Draws the documents to come over a letterhead (a PDF of one or two A4 pages, its fonts embedded). */
  uploadLetterhead(file: File, version?: number): Observable<BillingIdentity> {
    const form = new FormData();
    form.append('file', file);
    const resolved = this.resolveBillingVersion(version);
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.post<BillingIdentity>(`${this.API_URL}/letterhead`, form, options).pipe(this.trackBillingVersion());
  }

  removeLetterhead(version?: number): Observable<BillingIdentity> {
    const resolved = this.resolveBillingVersion(version);
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.delete<BillingIdentity>(`${this.API_URL}/letterhead`, options).pipe(this.trackBillingVersion());
  }

  letterhead(id: number): Observable<Blob> {
    return this.http.get(`${this.API_URL}/letterheads/${id}`, { responseType: 'blob' });
  }

  /** The first page of an invoice in the style of these settings, saved or not, as an image. */
  stylePreview(identity: BillingIdentity, quote = false, page = 1,
               language: 'FR' | 'EN' = getSavedLanguage() === 'en' ? 'EN' : 'FR'): Observable<PreviewPage> {
    return this.http.post(`${environment.apiUrl}/invoices/style-preview`, identity,
      { params: { quote, page, language }, responseType: 'blob', observe: 'response' })
      .pipe(map(response => ({ image: response.body ?? new Blob(), pages: Number(response.headers.get('X-Preview-Pages')) || 1 })));
  }

  removeLogo(version?: number): Observable<BillingIdentity> {
    const resolved = this.resolveBillingVersion(version);
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.delete<BillingIdentity>(`${this.API_URL}/logo`, options).pipe(this.trackBillingVersion());
  }

  /** One of the workspace's logos, to show. */
  logo(id: number): Observable<Blob> {
    return this.http.get(`${this.API_URL}/logos/${id}`, { responseType: 'blob', context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }
}
