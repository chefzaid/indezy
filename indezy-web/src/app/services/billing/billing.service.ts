import { Injectable } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable, map } from 'rxjs';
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

  constructor(private readonly http: HttpClient) {}

  identity(): Observable<BillingIdentity> {
    return this.http.get<BillingIdentity>(this.API_URL);
  }

  saveIdentity(identity: BillingIdentity): Observable<BillingIdentity> {
    return this.http.put<BillingIdentity>(this.API_URL, identity);
  }

  /** Sets the logo of the invoices and quotes to come (a PNG or JPEG of 2 MB at most). */
  uploadLogo(file: File, version?: number): Observable<BillingIdentity> {
    const form = new FormData();
    form.append('file', file);
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<BillingIdentity>(`${this.API_URL}/logo`, form, options);
  }

  /** Sets the terms and conditions PDF appended to the quotes to come (5 MB and 20 pages at most). */
  uploadTermsFile(file: File, version?: number): Observable<BillingIdentity> {
    const form = new FormData();
    form.append('file', file);
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<BillingIdentity>(`${this.API_URL}/quote-terms-file`, form, options);
  }

  removeTermsFile(version?: number): Observable<BillingIdentity> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.delete<BillingIdentity>(`${this.API_URL}/quote-terms-file`, options);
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
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<BillingIdentity>(`${this.API_URL}/font`, form, options);
  }

  removeFont(version?: number): Observable<BillingIdentity> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.delete<BillingIdentity>(`${this.API_URL}/font`, options);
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
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<BillingIdentity>(`${this.API_URL}/letterhead`, form, options);
  }

  removeLetterhead(version?: number): Observable<BillingIdentity> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.delete<BillingIdentity>(`${this.API_URL}/letterhead`, options);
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
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.delete<BillingIdentity>(`${this.API_URL}/logo`, options);
  }

  /** One of the workspace's logos, to show. */
  logo(id: number): Observable<Blob> {
    return this.http.get(`${this.API_URL}/logos/${id}`, { responseType: 'blob', context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }
}
