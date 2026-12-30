import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ReceivedSupportRequest, SupportAttachment, SupportKind, SupportRequest, VisitorSupportRequest } from '../../models';

/** Requests to support: a member's own, a visitor's from the Contact page, and the administrators' list and answers. */
@Injectable({ providedIn: 'root' })
export class SupportService {
  private readonly http = inject(HttpClient);
  private silent(): { context: HttpContext } {
    return { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) };
  }

  send(request: { kind: SupportKind; subject: string; description: string; context: string | null }): Observable<SupportRequest> {
    return this.http.post<SupportRequest>(`${environment.apiUrl}/support/requests`, request, this.silent());
  }

  /** A visitor's message from the Contact page, without an account; answered by email. Its page says what went wrong. */
  contact(request: VisitorSupportRequest): Observable<void> {
    return this.http.post<void>(`${environment.apiUrl}/public/support/requests`, request, this.silent());
  }

  /** Adds a screenshot or a PDF to a request just sent. */
  attach(requestId: number, file: File): Observable<SupportAttachment> {
    const form = new FormData();
    form.append('file', file);
    return this.http.post<SupportAttachment>(`${environment.apiUrl}/support/requests/${requestId}/attachments`, form, this.silent());
  }

  /** A request's file, for its author or an administrator. */
  file(attachment: SupportAttachment): Observable<Blob> {
    return this.http.get(`${environment.apiUrl}/support/requests/${attachment.requestId}/attachments/${attachment.id}`,
      { responseType: 'blob', ...this.silent() });
  }

  mine(): Observable<SupportRequest[]> {
    return this.http.get<SupportRequest[]>(`${environment.apiUrl}/support/requests`, this.silent());
  }

  reply(id: number, body: string, version?: number): Observable<SupportRequest> {
    const payload = version !== undefined ? { body, version } : { body };
    return this.http.post<SupportRequest>(`${environment.apiUrl}/support/requests/${id}/reply`, payload, this.silent());
  }

  resolve(id: number, version?: number): Observable<SupportRequest> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.post<SupportRequest>(`${environment.apiUrl}/support/requests/${id}/resolve`, {}, { ...this.silent(), params });
  }

  received(): Observable<ReceivedSupportRequest[]> {
    return this.http.get<ReceivedSupportRequest[]>(`${environment.apiUrl}/admin/support/requests`, this.silent());
  }

  answer(id: number, answer: string, close: boolean, version?: number): Observable<SupportRequest> {
    const payload = version !== undefined ? { answer, close, version } : { answer, close };
    return this.http.put<SupportRequest>(`${environment.apiUrl}/admin/support/requests/${id}`, payload, this.silent());
  }

  close(id: number, version?: number): Observable<SupportRequest> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.post<SupportRequest>(`${environment.apiUrl}/admin/support/requests/${id}/close`, {}, { ...this.silent(), params });
  }

  reopen(id: number, version?: number): Observable<SupportRequest> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.post<SupportRequest>(`${environment.apiUrl}/admin/support/requests/${id}/reopen`, {}, { ...this.silent(), params });
  }
}
